package com.jackvreck.descargador;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class MainActivity extends Activity implements Servicio.Oyente {
    private static final int FONDO = Color.parseColor("#0E0F14");
    private static final int TARJETA = Color.parseColor("#1A1C24");
    private static final int CAMPO = Color.parseColor("#262833");
    private static final int GRIS = Color.parseColor("#9AA0B0");
    private static final int VERDE = Color.parseColor("#1DB954");
    private static final int ROJO = Color.parseColor("#F0353F");
    private static final int ROSA = Color.parseColor("#FF3D7A");

    private EditText campo;
    private LinearLayout tarjetaEstado, lista;
    private TextView estadoTitulo, estadoTexto, motorTexto;
    private ProgressBar barra;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle guardado) {
        super.onCreate(guardado);
        prefs = getSharedPreferences("app", MODE_PRIVATE);
        setContentView(construir());
        pedirPermisos();
        cargarVersionMotor();
    }

    // ------------------------------------------------------------ interfaz

    private View construir() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(FONDO);
        scroll.setFillViewport(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(24));
        scroll.addView(col);

        TextView titulo = texto("Descargador", 30, Color.WHITE, true);
        col.addView(titulo);
        TextView sub = texto("Música y videos de YouTube", 15, GRIS, false);
        sub.setPadding(0, dp(2), 0, dp(20));
        col.addView(sub);

        // Campo del enlace
        LinearLayout tarjeta = tarjeta();
        campo = new EditText(this);
        campo.setHint("Pega aquí el enlace de YouTube");
        campo.setHintTextColor(GRIS);
        campo.setTextColor(Color.WHITE);
        campo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        campo.setSingleLine(true);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campo.setImeOptions(EditorInfo.IME_ACTION_DONE);
        campo.setPadding(dp(14), dp(14), dp(14), dp(14));
        campo.setBackground(redondo(CAMPO, 12));
        tarjeta.addView(campo, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout filaPegar = new LinearLayout(this);
        filaPegar.setOrientation(LinearLayout.HORIZONTAL);
        filaPegar.setPadding(0, dp(10), 0, 0);
        Button pegar = boton("📋  Pegar", CAMPO, 15);
        pegar.setOnClickListener(v -> pegarDelPortapapeles(true));
        Button limpiar = boton("✕  Borrar", CAMPO, 15);
        limpiar.setOnClickListener(v -> campo.setText(""));
        filaPegar.addView(pegar, pesoUno(dp(46), 0, dp(5)));
        filaPegar.addView(limpiar, pesoUno(dp(46), dp(5), 0));
        tarjeta.addView(filaPegar);
        col.addView(tarjeta);

        // Botones MP3 / MP4
        LinearLayout filaBotones = new LinearLayout(this);
        filaBotones.setOrientation(LinearLayout.HORIZONTAL);
        filaBotones.setPadding(0, dp(14), 0, dp(4));
        Button mp3 = boton("🎵\nMP3\nmúsica", VERDE, 20);
        mp3.setOnClickListener(v -> descargar("mp3"));
        Button mp4 = boton("🎬\nMP4\nvideo", ROJO, 20);
        mp4.setOnClickListener(v -> descargar("mp4"));
        filaBotones.addView(mp3, pesoUno(dp(130), 0, dp(6)));
        filaBotones.addView(mp4, pesoUno(dp(130), dp(6), 0));
        col.addView(filaBotones);

        // Estado de la descarga actual
        tarjetaEstado = tarjeta();
        estadoTitulo = texto("", 16, Color.WHITE, true);
        estadoTitulo.setMaxLines(2);
        estadoTitulo.setEllipsize(TextUtils.TruncateAt.END);
        tarjetaEstado.addView(estadoTitulo);
        barra = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barra.setMax(100);
        barra.setProgressTintList(android.content.res.ColorStateList.valueOf(ROSA));
        barra.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ROSA));
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(-1, dp(10));
        pb.setMargins(0, dp(10), 0, dp(6));
        tarjetaEstado.addView(barra, pb);
        estadoTexto = texto("", 14, GRIS, false);
        tarjetaEstado.addView(estadoTexto);
        LinearLayout.LayoutParams le = new LinearLayout.LayoutParams(-1, -2);
        le.setMargins(0, dp(12), 0, 0);
        col.addView(tarjetaEstado, le);
        tarjetaEstado.setVisibility(View.GONE);

        // Truco de compartir
        LinearLayout truco = tarjeta();
        truco.addView(texto("💡 Más rápido", 15, Color.WHITE, true));
        TextView t = texto("En YouTube o YouTube Music toca Compartir y elige "
                + "\"Descargar MP3\" o \"Descargar MP4\". Se descarga solo, sin abrir esta app.", 14, GRIS, false);
        t.setPadding(0, dp(4), 0, 0);
        truco.addView(t);
        LinearLayout.LayoutParams lt = new LinearLayout.LayoutParams(-1, -2);
        lt.setMargins(0, dp(12), 0, 0);
        col.addView(truco, lt);

        // Últimas descargas
        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        cab.setPadding(0, dp(22), 0, dp(6));
        TextView h = texto("Últimas descargas", 17, Color.WHITE, true);
        cab.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        TextView borrar = texto("Limpiar", 14, GRIS, false);
        borrar.setPadding(dp(10), dp(6), 0, dp(6));
        borrar.setOnClickListener(v -> {
            Historial.borrar(this);
            refrescarLista();
        });
        cab.addView(borrar);
        col.addView(cab);
        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        col.addView(lista);

        // Pie: versión del motor
        motorTexto = texto("Motor: cargando…", 12, GRIS, false);
        motorTexto.setGravity(Gravity.CENTER);
        motorTexto.setPadding(0, dp(24), 0, 0);
        motorTexto.setOnClickListener(v -> buscarActualizacion());
        col.addView(motorTexto);

        return scroll;
    }

    private void refrescarLista() {
        lista.removeAllViews();
        List<Historial.Item> items = Historial.leer(this);
        if (items.isEmpty()) {
            lista.addView(texto("Todavía no hay descargas.", 14, GRIS, false));
            return;
        }
        for (Historial.Item it : items) {
            String icono = !it.ok ? "⚠️" : "mp4".equals(it.ext) ? "🎬" : "🎵";
            TextView fila = texto(icono + "   " + it.nombre, 15, it.ok ? Color.WHITE : GRIS, false);
            fila.setMaxLines(2);
            fila.setEllipsize(TextUtils.TruncateAt.END);
            fila.setPadding(dp(14), dp(12), dp(14), dp(12));
            fila.setBackground(redondo(TARJETA, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(6));
            if (it.ok && !it.uri.isEmpty()) fila.setOnClickListener(v -> abrir(it));
            lista.addView(fila, lp);
        }
    }

    private void refrescarEstado() {
        boolean activo;
        String tit, txt;
        int pct, cola;
        synchronized (Servicio.estado) {
            activo = Servicio.estado.activo;
            tit = Servicio.estado.titulo;
            txt = Servicio.estado.texto;
            pct = Servicio.estado.pct;
            cola = Servicio.estado.enCola;
        }
        tarjetaEstado.setVisibility(activo ? View.VISIBLE : View.GONE);
        if (!activo) return;
        estadoTitulo.setText(tit);
        String linea = txt;
        if (pct >= 0 && pct <= 100) linea += "  " + pct + "%";
        if (cola > 0) linea += "   ·   " + cola + " en cola";
        estadoTexto.setText(linea);
        barra.setIndeterminate(pct < 0 || pct > 100);
        if (pct >= 0 && pct <= 100) barra.setProgress(pct);
    }

    @Override
    public void cambio() {
        refrescarEstado();
        if (!Servicio.estado.activo) refrescarLista();
    }

    // ------------------------------------------------------------ acciones

    private void descargar(String modo) {
        String texto = campo.getText().toString().trim();
        if (texto.isEmpty()) {
            pegarDelPortapapeles(false);
            texto = campo.getText().toString().trim();
        }
        if (!texto.contains("http") && !texto.contains("youtu")) {
            Toast.makeText(this, "Primero pega un enlace de YouTube", Toast.LENGTH_SHORT).show();
            return;
        }
        Servicio.encolar(this, texto, modo);
        prefs.edit().putString("ultimo", texto).apply();
        campo.setText("");
        ocultarTeclado();
        Toast.makeText(this, modo.equals("mp4") ? "🎬 Descargando MP4…" : "🎵 Descargando MP3…",
                Toast.LENGTH_SHORT).show();
    }

    private void pegarDelPortapapeles(boolean avisar) {
        String clip = leerPortapapeles();
        if (clip == null || clip.isEmpty()) {
            if (avisar) Toast.makeText(this, "No hay nada copiado", Toast.LENGTH_SHORT).show();
            return;
        }
        campo.setText(clip);
        campo.setSelection(campo.getText().length());
    }

    private String leerPortapapeles() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData d = cm.getPrimaryClip();
            if (d == null || d.getItemCount() == 0) return null;
            CharSequence s = d.getItemAt(0).coerceToText(this);
            return s == null ? null : s.toString().trim();
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        // Si copiaste un enlace de YouTube, aparece solo en el campo
        if (foco && campo.getText().length() == 0) {
            String clip = leerPortapapeles();
            if (clip != null && clip.contains("youtu") && !clip.equals(prefs.getString("ultimo", ""))) {
                campo.setText(clip);
                campo.setSelection(campo.getText().length());
            }
        }
    }

    private void abrir(Historial.Item it) {
        try {
            Intent ver = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(it.uri), Guardar.tipo(it.ext))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(ver);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir (¿lo borraste?)", Toast.LENGTH_SHORT).show();
        }
    }

    private void cargarVersionMotor() {
        new Thread(() -> {
            String v = Motor.version(getApplicationContext());
            runOnUiThread(() -> motorTexto.setText("Motor yt-dlp " + v + "  ·  toca para buscar actualización"));
        }).start();
    }

    private void buscarActualizacion() {
        motorTexto.setText("Buscando actualización…");
        new Thread(() -> {
            String r = Motor.actualizarAhora(getApplicationContext());
            runOnUiThread(() -> {
                Toast.makeText(this, "Motor: " + r, Toast.LENGTH_LONG).show();
                cargarVersionMotor();
            });
        }).start();
    }

    private void pedirPermisos() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Servicio.oyente = this;
        refrescarEstado();
        refrescarLista();
    }

    @Override
    protected void onPause() {
        if (Servicio.oyente == this) Servicio.oyente = null;
        super.onPause();
    }

    private void ocultarTeclado() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(campo.getWindowToken(), 0);
        campo.clearFocus();
    }

    // ------------------------------------------------------------ ayudas de diseño

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable redondo(int color, int radioDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radioDp));
        return g;
    }

    private LinearLayout tarjeta() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(16), dp(16), dp(16));
        l.setBackground(redondo(TARJETA, 18));
        return l;
    }

    private TextView texto(String s, int sp, int color, boolean negrita) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (negrita) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button boton(String s, int color, int sp) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(redondo(color, 18));
        b.setStateListAnimator(null);
        return b;
    }

    private LinearLayout.LayoutParams pesoUno(int alto, int izq, int der) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, alto, 1);
        lp.setMargins(izq, 0, der, 0);
        return lp;
    }
}
