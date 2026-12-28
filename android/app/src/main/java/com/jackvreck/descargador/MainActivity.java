package com.jackvreck.descargador;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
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
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class MainActivity extends Activity implements Servicio.Oyente {
    private static final String[] CALIDADES = {"alta", "media", "baja"};
    private static final String[] SUB_AUDIO = {"192 kbps", "128 kbps", "64 kbps"};
    private static final String[] SUB_VIDEO = {"1080p", "720p", "480p"};

    private EditText campo, desde, hasta;
    private Ui.Segmento tipo, calidad;
    private Switch fragmento;
    private LinearLayout cajaFragmento, enCurso, recientes;
    private TextView tituloEnCurso, motorTexto;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle guardado) {
        super.onCreate(guardado);
        prefs = getSharedPreferences("app", MODE_PRIVATE);
        setContentView(construir());
        pedirPermisos();
        Motor.precalentar(this);
        cargarVersionMotor();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ------------------------------------------------------------ interfaz

    private View construir() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.FONDO);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(22), dp(18), dp(20));
        scroll.addView(col);

        // Encabezado
        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        cab.addView(logo, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView nombre = Ui.texto(this, "OpusFile", 24, Color.WHITE, true);
        nombre.setPadding(dp(10), 0, 0, 0);
        cab.addView(nombre);
        col.addView(cab);

        // Enlace + pegar
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.HORIZONTAL);
        caja.setGravity(Gravity.CENTER_VERTICAL);
        caja.setBackground(Ui.redondo(this, Ui.CAMPO, 14));
        caja.setPadding(dp(4), 0, dp(4), 0);
        campo = new EditText(this);
        campo.setHint("Pega un enlace (YouTube, Spotify, TikTok…)");
        campo.setHintTextColor(Ui.TENUE);
        campo.setTextColor(Color.WHITE);
        campo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        campo.setSingleLine(true);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campo.setImeOptions(EditorInfo.IME_ACTION_DONE);
        campo.setBackground(null);
        campo.setPadding(dp(10), dp(14), dp(6), dp(14));
        caja.addView(campo, new LinearLayout.LayoutParams(0, -2, 1));
        TextView pegar = Ui.texto(this, "Pegar", 14, Color.WHITE, true);
        pegar.setPadding(dp(14), dp(9), dp(14), dp(9));
        pegar.setBackground(Ui.redondo(this, Ui.LINEA, 10));
        pegar.setOnClickListener(v -> {
            if (campo.getText().length() > 0) campo.setText("");
            else pegarDelPortapapeles(true);
        });
        caja.addView(pegar);
        LinearLayout.LayoutParams lc = new LinearLayout.LayoutParams(-1, -2);
        lc.setMargins(0, dp(18), 0, 0);
        col.addView(caja, lc);
        campo.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                pegar.setText(s.length() > 0 ? "Borrar" : "Pegar");
            }
        });

        // Tipo y calidad
        int tipoGuardado = prefs.getInt("tipo", 0);
        col.addView(Ui.etiqueta(this, "Formato"));
        tipo = new Ui.Segmento(this, new String[]{"🎵  Audio", "🎬  Video"}, null, tipoGuardado, i -> {
            calidad.subtitulos(i == 1 ? SUB_VIDEO : SUB_AUDIO);
            prefs.edit().putInt("tipo", i).apply();
        });
        col.addView(tipo.vista);
        col.addView(Ui.etiqueta(this, "Calidad"));
        calidad = new Ui.Segmento(this, new String[]{"Alta", "Media", "Baja"},
                tipoGuardado == 1 ? SUB_VIDEO : SUB_AUDIO, prefs.getInt("calidad", 0),
                i -> prefs.edit().putInt("calidad", i).apply());
        col.addView(calidad.vista);

        // Fragmento
        fragmento = new Switch(this);
        fragmento.setText("✂️  Solo una parte");
        fragmento.setTextColor(Color.WHITE);
        fragmento.setTextSize(15);
        fragmento.setPadding(dp(2), dp(14), 0, dp(6));
        col.addView(fragmento);
        cajaFragmento = new LinearLayout(this);
        cajaFragmento.setOrientation(LinearLayout.HORIZONTAL);
        desde = Ui.campoTiempo(this, "Desde 0:00");
        hasta = Ui.campoTiempo(this, "Hasta 1:30");
        cajaFragmento.addView(desde, Ui.peso(this, -2, 0, 5));
        cajaFragmento.addView(hasta, Ui.peso(this, -2, 5, 0));
        cajaFragmento.setVisibility(View.GONE);
        col.addView(cajaFragmento);
        fragmento.setOnCheckedChangeListener((CompoundButton b, boolean si) ->
                cajaFragmento.setVisibility(si ? View.VISIBLE : View.GONE));

        // Botón principal
        TextView descargar = Ui.texto(this, "Descargar", 17, Color.WHITE, true);
        descargar.setGravity(Gravity.CENTER);
        descargar.setBackground(Ui.degradado(this, 16));
        descargar.setOnClickListener(v -> descargar());
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-1, dp(56));
        lb.setMargins(0, dp(16), 0, 0);
        col.addView(descargar, lb);

        // En curso
        tituloEnCurso = Ui.etiqueta(this, "En curso");
        col.addView(tituloEnCurso);
        enCurso = new LinearLayout(this);
        enCurso.setOrientation(LinearLayout.VERTICAL);
        col.addView(enCurso);

        // Recientes
        LinearLayout cabR = new LinearLayout(this);
        cabR.setOrientation(LinearLayout.HORIZONTAL);
        cabR.setGravity(Gravity.BOTTOM);
        cabR.addView(Ui.etiqueta(this, "Recientes"), new LinearLayout.LayoutParams(0, -2, 1));
        TextView limpiar = Ui.texto(this, "Limpiar", 12, Ui.TENUE, false);
        limpiar.setPadding(dp(10), dp(8), dp(2), dp(6));
        limpiar.setOnClickListener(v -> {
            Historial.borrar(this);
            refrescarRecientes();
        });
        cabR.addView(limpiar);
        col.addView(cabR);
        recientes = new LinearLayout(this);
        recientes.setOrientation(LinearLayout.VERTICAL);
        col.addView(recientes);

        TextView truco = Ui.texto(this, "Tip: desde YouTube, Spotify, SoundCloud, TikTok o Instagram toca Compartir → OpusFile "
                + "para elegir calidad sin abrir la app.", 12, Ui.TENUE, false);
        truco.setPadding(dp(2), dp(18), dp(2), 0);
        col.addView(truco);

        motorTexto = Ui.texto(this, "", 11, Ui.TENUE, false);
        motorTexto.setGravity(Gravity.CENTER);
        motorTexto.setPadding(0, dp(14), 0, 0);
        motorTexto.setOnClickListener(v -> new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setItems(new String[]{"Buscar actualización del motor", "Diagnóstico"}, (d, i) -> {
                    if (i == 0) buscarActualizacion();
                    else diagnostico();
                })
                .show());
        col.addView(motorTexto);
        return scroll;
    }

    private void refrescarEnCurso() {
        List<Trabajo> lista = Servicio.copia();
        enCurso.removeAllViews();
        tituloEnCurso.setVisibility(lista.isEmpty() ? View.GONE : View.VISIBLE);
        int mostrados = 0;
        for (Trabajo t : lista) {
            if (mostrados++ >= 6) break;
            LinearLayout f = new LinearLayout(this);
            f.setOrientation(LinearLayout.VERTICAL);
            f.setPadding(dp(14), dp(10), dp(14), dp(10));
            f.setBackground(Ui.redondo(this, Ui.TARJETA, 12));
            TextView n = Ui.texto(this, ("video".equals(t.tipo) ? "🎬  " : "🎵  ") + t.titulo, 14, Color.WHITE, false);
            n.setSingleLine(true);
            n.setEllipsize(TextUtils.TruncateAt.END);
            f.addView(n);
            ProgressBar b = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            b.setMax(100);
            b.setProgressTintList(ColorStateList.valueOf(Ui.ROSA));
            b.setIndeterminateTintList(ColorStateList.valueOf(Ui.ROSA));
            b.setIndeterminate(!t.activo || t.pct < 0);
            if (t.pct >= 0) b.setProgress(t.pct);
            if (!t.activo) b.setVisibility(View.INVISIBLE);
            LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-1, dp(6));
            lb.setMargins(0, dp(6), 0, dp(4));
            f.addView(b, lb);
            String txt = t.texto + (t.activo && t.pct >= 0 && t.pct < 100 ? "  " + t.pct + "%" : "");
            f.addView(Ui.texto(this, txt, 12, Ui.GRIS, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(6));
            enCurso.addView(f, lp);
        }
        if (lista.size() > 6) {
            enCurso.addView(Ui.texto(this, "+ " + (lista.size() - 6) + " más en cola", 12, Ui.GRIS, false));
        }
    }

    private void refrescarRecientes() {
        recientes.removeAllViews();
        List<Historial.Item> items = Historial.leer(this);
        if (items.isEmpty()) {
            recientes.addView(Ui.texto(this, "Aún no hay descargas.", 13, Ui.TENUE, false));
            return;
        }
        for (Historial.Item it : items) {
            String icono = !it.ok ? "⚠️  " : "mp4".equals(it.ext) ? "🎬  " : "🎵  ";
            TextView fila = Ui.texto(this, icono + it.nombre, 14, it.ok ? Color.WHITE : Ui.GRIS, false);
            fila.setSingleLine(true);
            fila.setEllipsize(TextUtils.TruncateAt.END);
            fila.setPadding(dp(14), dp(12), dp(14), dp(12));
            fila.setBackground(Ui.redondo(this, Ui.TARJETA, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(6));
            if (it.ok && !it.uri.isEmpty()) fila.setOnClickListener(v -> abrir(it));
            else if (!it.ok) fila.setOnClickListener(v -> verDetalle(it));
            recientes.addView(fila, lp);
        }
    }

    @Override
    public void cambio() {
        int antes = enCurso.getChildCount();
        refrescarEnCurso();
        if (enCurso.getChildCount() < antes || Servicio.copia().isEmpty()) refrescarRecientes();
    }

    // ------------------------------------------------------------ acciones

    private void descargar() {
        String texto = campo.getText().toString().trim();
        if (texto.isEmpty()) {
            pegarDelPortapapeles(false);
            texto = campo.getText().toString().trim();
        }
        if (!texto.contains("http") && !texto.contains(".")) {
            Toast.makeText(this, "Primero pega un enlace", Toast.LENGTH_SHORT).show();
            return;
        }
        String d = "", h = "";
        if (fragmento.isChecked()) {
            d = desde.getText().toString().trim();
            h = hasta.getText().toString().trim();
            if (d.isEmpty() && h.isEmpty()) {
                Toast.makeText(this, "Escribe desde y hasta qué minuto (ej. 1:30)", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        String t = tipo.elegido() == 1 ? "video" : "audio";
        Servicio.encolar(this, texto, t, CALIDADES[calidad.elegido()], d, h, null);
        prefs.edit().putString("ultimo", texto).apply();
        campo.setText("");
        desde.setText("");
        hasta.setText("");
        fragmento.setChecked(false);
        ocultarTeclado();
        Toast.makeText(this, t.equals("video") ? "🎬 Descargando video…" : "🎵 Descargando audio…",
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
        // Si copiaste un enlace, aparece solo en el campo
        if (foco && campo.getText().length() == 0) {
            String clip = leerPortapapeles();
            if (clip != null && clip.contains("http") && !clip.equals(prefs.getString("ultimo", ""))) {
                campo.setText(clip);
                campo.setSelection(campo.getText().length());
            }
        }
    }

    private void abrir(Historial.Item it) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(it.uri), Guardar.tipo(it.ext))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir (¿lo borraste?)", Toast.LENGTH_SHORT).show();
        }
    }

    /** Muestra el error técnico de una descarga fallida, con opción de copiarlo. */
    private void verDetalle(Historial.Item it) {
        String detalle = it.detalle == null || it.detalle.isEmpty() ? "(sin detalle)" : it.detalle;
        String texto = it.nombre + "\n\n" + detalle + "\n\nMotor " + Motor.version(this)
                + " · OpusFile " + versionApp();
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Detalle del error")
                .setMessage(texto)
                .setPositiveButton("Copiar", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Error OpusFile", texto));
                    Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private String versionApp() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void cargarVersionMotor() {
        new Thread(() -> {
            String v = Motor.version(getApplicationContext());
            runOnUiThread(() -> motorTexto.setText("Motor " + v + "  ·  actualizar / diagnóstico"));
        }).start();
    }

    private void diagnostico() {
        Toast.makeText(this, "Revisando…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String r;
            try {
                r = Motor.modulo(getApplicationContext()).callAttr("diagnostico").toString();
            } catch (Throwable t) {
                r = "Falló el diagnóstico: " + t.getMessage();
            }
            final String texto = r + "\nOpusFile " + versionApp() + " · Android " + Build.VERSION.RELEASE
                    + " · " + Build.MANUFACTURER + " " + Build.MODEL;
            runOnUiThread(() -> new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Diagnóstico")
                    .setMessage(texto)
                    .setPositiveButton("Copiar", (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Diagnóstico OpusFile", texto));
                        Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("Cerrar", null)
                    .show());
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
        refrescarEnCurso();
        refrescarRecientes();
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
}
