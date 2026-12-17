package com.jackvreck.descargador;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.chaquo.python.PyObject;

import java.util.List;

/**
 * Menú que aparece al compartir un enlace con OpusFile:
 * elige Audio o Video en 3 calidades, y opcionalmente solo un fragmento o la lista entera.
 */
public class Compartir extends Activity {
    private static final String[] CALIDADES = {"alta", "media", "baja"};
    private static final String[] NOMBRES = {"Alta", "Media", "Baja"};
    private static final String[] SUB_AUDIO = {"192 kbps", "128 kbps", "64 kbps"};
    private static final String[] SUB_VIDEO = {"1080p", "720p", "480p"};

    private String enlace;
    private TextView titulo, detalle;
    private LinearLayout filaAudio, filaVideo, cajaFragmento, cajaLista;
    private TextView etiquetaVideo;
    private TextView[] subA = new TextView[3], subV = new TextView[3];
    private Switch interruptorFragmento, interruptorLista;
    private EditText desde, hasta;

    // Datos del análisis
    private volatile String tituloVideo = "";
    private volatile String listaUrl = "";
    private volatile String[] listaUrls, listaTitulos;
    private volatile boolean esLista = false;

    @Override
    protected void onCreate(Bundle guardado) {
        super.onCreate(guardado);
        Intent i = getIntent();
        enlace = i == null ? null : i.getStringExtra(Intent.EXTRA_TEXT);
        if (enlace == null && i != null && i.getData() != null) enlace = i.getData().toString();
        if (enlace == null || enlace.trim().isEmpty()) {
            Toast.makeText(this, "No llegó ningún enlace", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        setContentView(construir());
        analizar();
    }

    // ------------------------------------------------------------ interfaz

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private View construir() {
        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.parseColor("#99000000"));
        raiz.setOnClickListener(v -> finish());

        ScrollView scroll = new ScrollView(this);
        LinearLayout hoja = new LinearLayout(this);
        hoja.setOrientation(LinearLayout.VERTICAL);
        hoja.setPadding(dp(20), dp(10), dp(20), dp(22));
        GradientDrawable fondo = new GradientDrawable();
        fondo.setColor(Ui.TARJETA);
        float r = dp(24);
        fondo.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        scroll.setBackground(fondo);
        hoja.setClickable(true);
        scroll.setClickable(true);
        scroll.addView(hoja);

        View asa = new View(this);
        asa.setBackground(Ui.redondo(this, Ui.LINEA, 3));
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(dp(40), dp(5));
        la.gravity = Gravity.CENTER_HORIZONTAL;
        la.setMargins(0, 0, 0, dp(14));
        hoja.addView(asa, la);

        titulo = Ui.texto(this, "Analizando enlace…", 17, Color.WHITE, true);
        titulo.setMaxLines(2);
        titulo.setEllipsize(TextUtils.TruncateAt.END);
        hoja.addView(titulo);
        detalle = Ui.texto(this, acortar(enlace), 13, Ui.GRIS, false);
        detalle.setSingleLine(true);
        detalle.setEllipsize(TextUtils.TruncateAt.END);
        detalle.setPadding(0, dp(2), 0, 0);
        hoja.addView(detalle);

        hoja.addView(Ui.etiqueta(this, "🎵  Audio · MP3"));
        filaAudio = fila("audio", SUB_AUDIO, subA);
        hoja.addView(filaAudio);

        etiquetaVideo = Ui.etiqueta(this, "🎬  Video · MP4");
        hoja.addView(etiquetaVideo);
        filaVideo = fila("video", SUB_VIDEO, subV);
        hoja.addView(filaVideo);
        if (enlace.contains("spotify")) ocultarVideo();

        // Fragmento
        interruptorFragmento = interruptor("✂️  Solo una parte");
        hoja.addView(interruptorFragmento);
        cajaFragmento = new LinearLayout(this);
        cajaFragmento.setOrientation(LinearLayout.HORIZONTAL);
        cajaFragmento.setGravity(Gravity.CENTER_VERTICAL);
        desde = Ui.campoTiempo(this, "Desde 0:00");
        hasta = Ui.campoTiempo(this, "Hasta");
        cajaFragmento.addView(desde, Ui.peso(this, -2, 0, 5));
        cajaFragmento.addView(hasta, Ui.peso(this, -2, 5, 0));
        cajaFragmento.setVisibility(View.GONE);
        hoja.addView(cajaFragmento);
        interruptorFragmento.setOnCheckedChangeListener((CompoundButton b, boolean si) -> {
            cajaFragmento.setVisibility(si ? View.VISIBLE : View.GONE);
            if (si && interruptorLista != null) interruptorLista.setChecked(false);
            if (si) desde.requestFocus();
        });

        // Lista completa (aparece si el video viene de una lista)
        cajaLista = new LinearLayout(this);
        cajaLista.setOrientation(LinearLayout.VERTICAL);
        cajaLista.setVisibility(View.GONE);
        interruptorLista = interruptor("📃  Descargar toda la lista");
        cajaLista.addView(interruptorLista);
        interruptorLista.setOnCheckedChangeListener((CompoundButton b, boolean si) -> {
            if (si) {
                interruptorFragmento.setChecked(false);
                if (listaUrls == null) cargarLista();
            }
        });
        hoja.addView(cajaLista);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        raiz.addView(scroll, lp);
        return raiz;
    }

    private Switch interruptor(String texto) {
        Switch s = new Switch(this);
        s.setText(texto);
        s.setTextColor(Color.WHITE);
        s.setTextSize(15);
        s.setPadding(dp(2), dp(16), 0, dp(8));
        return s;
    }

    private LinearLayout fila(String tipo, String[] subs, TextView[] guardar) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 0; k < 3; k++) {
            final int n = k;
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(4), dp(12), dp(4), dp(12));
            b.setBackground(k == 0 ? Ui.degradado(this, 14) : Ui.redondo(this, Ui.CAMPO, 14));
            TextView t = Ui.texto(this, NOMBRES[k], 16, Color.WHITE, true);
            t.setGravity(Gravity.CENTER);
            b.addView(t);
            guardar[k] = Ui.texto(this, subs[k], 12, k == 0 ? Color.parseColor("#F2E9FF") : Ui.GRIS, false);
            guardar[k].setGravity(Gravity.CENTER);
            b.addView(guardar[k]);
            b.setOnClickListener(v -> elegir(tipo, CALIDADES[n]));
            f.addView(b, Ui.peso(this, -2, k == 0 ? 0 : 4, k == 2 ? 0 : 4));
        }
        return f;
    }

    /** Spotify, SoundCloud…: solo tienen audio. */
    private void ocultarVideo() {
        etiquetaVideo.setVisibility(View.GONE);
        filaVideo.setVisibility(View.GONE);
    }

    private static String acortar(String s) {
        s = s.trim().replace("https://", "").replace("http://", "");
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    // ------------------------------------------------------------ acciones

    private void elegir(String tipo, String calidad) {
        String etiqueta = "video".equals(tipo) ? "🎬 Video" : "🎵 Audio";
        if (esLista || (interruptorLista.isChecked() && listaUrls != null)) {
            Servicio.encolarLista(this, listaUrls, listaTitulos, tipo, calidad);
            Toast.makeText(this, etiqueta + ": descargando " + listaUrls.length + " archivos…", Toast.LENGTH_SHORT).show();
        } else if (interruptorLista.isChecked()) {
            Toast.makeText(this, "Espera, todavía se está cargando la lista…", Toast.LENGTH_SHORT).show();
            return;
        } else {
            String d = "", h = "";
            if (interruptorFragmento.isChecked()) {
                d = desde.getText().toString().trim();
                h = hasta.getText().toString().trim();
                if (d.isEmpty() && h.isEmpty()) {
                    Toast.makeText(this, "Escribe desde y hasta qué minuto (ej. 1:30)", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Servicio.encolar(this, enlace, tipo, calidad, d, h, tituloVideo);
            Toast.makeText(this, etiqueta + " " + calidad + ": descargando…", Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    private void analizar() {
        new Thread(() -> {
            try {
                PyObject r = Motor.modulo(this).callAttr("analizar", enlace);
                String tipo = r.callAttr("get", "tipo").toString();
                if ("lista".equals(tipo)) {
                    guardarLista(r);
                    String t = r.callAttr("get", "titulo").toString();
                    runOnUiThread(() -> mostrarLista(t));
                    return;
                }
                tituloVideo = r.callAttr("get", "titulo").toString();
                String sitio = r.callAttr("get", "sitio").toString();
                String dur = r.callAttr("get", "duracion_texto").toString();
                long[] ta = largos(r.callAttr("get", "tam_audio"));
                long[] tv = largos(r.callAttr("get", "tam_video"));
                listaUrl = r.callAttr("get", "lista_url").toString();
                boolean hayVideo = r.callAttr("get", "tiene_video").toBoolean();
                runOnUiThread(() -> {
                    titulo.setText(tituloVideo);
                    String d = sitio + (dur.isEmpty() ? "" : "  ·  " + dur);
                    detalle.setText(d.trim().isEmpty() ? acortar(enlace) : d);
                    if (!dur.isEmpty()) hasta.setHint("Hasta " + dur);
                    for (int k = 0; k < 3; k++) {
                        if (ta[k] > 0) subA[k].setText(SUB_AUDIO[k] + "\n" + Ui.tamano(ta[k]));
                        if (tv[k] > 0) subV[k].setText(SUB_VIDEO[k] + "\n" + Ui.tamano(tv[k]));
                    }
                    if (!listaUrl.isEmpty()) cajaLista.setVisibility(View.VISIBLE);
                    if (!hayVideo) ocultarVideo();
                });
            } catch (Throwable e) {
                String msg = Motor.mensajeDe(e);
                runOnUiThread(() -> {
                    titulo.setText("No se pudo analizar");
                    detalle.setText(msg);
                    detalle.setSingleLine(false);
                    detalle.setTextColor(Ui.ERROR);
                });
            }
        }, "analizar").start();
    }

    private void cargarLista() {
        interruptorLista.setText("📃  Cargando lista…");
        new Thread(() -> {
            try {
                PyObject r = Motor.modulo(this).callAttr("analizar", listaUrl);
                guardarLista(r);
                runOnUiThread(() -> interruptorLista.setText("📃  Descargar toda la lista (" + listaUrls.length + ")"));
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    interruptorLista.setChecked(false);
                    interruptorLista.setText("📃  No se pudo cargar la lista");
                });
            }
        }, "lista").start();
    }

    private void guardarLista(PyObject r) {
        List<PyObject> us = r.callAttr("get", "urls").asList();
        List<PyObject> ts = r.callAttr("get", "titulos").asList();
        String[] u = new String[us.size()], t = new String[us.size()];
        for (int k = 0; k < u.length; k++) {
            u[k] = us.get(k).toString();
            t[k] = k < ts.size() ? ts.get(k).toString() : "";
        }
        listaTitulos = t;
        listaUrls = u;
    }

    private void mostrarLista(String nombre) {
        esLista = true;
        titulo.setText("📃 " + nombre);
        detalle.setText(listaUrls.length + " elementos  ·  se descargan 3 a la vez");
        interruptorFragmento.setVisibility(View.GONE);
    }

    private static long[] largos(PyObject lista) {
        long[] r = new long[3];
        if (lista == null) return r;
        List<PyObject> l = lista.asList();
        for (int k = 0; k < 3 && k < l.size(); k++) r[k] = l.get(k).toLong();
        return r;
    }
}
