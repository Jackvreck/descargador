package com.jackvreck.descargador;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colores y piezas de diseño compartidas por las pantallas. */
final class Ui {
    static final int FONDO = Color.parseColor("#0B0B10");
    static final int TARJETA = Color.parseColor("#17171F");
    static final int CAMPO = Color.parseColor("#23232D");
    static final int LINEA = Color.parseColor("#2E2E3A");
    static final int GRIS = Color.parseColor("#9A9AAB");
    static final int TENUE = Color.parseColor("#6C6C7C");
    static final int ROSA = Color.parseColor("#FF3D7A");
    static final int VIOLETA = Color.parseColor("#7B2FFF");
    static final int ERROR = Color.parseColor("#FF6B6B");

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable redondo(Context c, int color, float radio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radio));
        return g;
    }

    static GradientDrawable degradado(Context c, float radio) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{ROSA, VIOLETA});
        g.setCornerRadius(dp(c, radio));
        return g;
    }

    static TextView texto(Context c, String s, float sp, int color, boolean negrita) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (negrita) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    static TextView etiqueta(Context c, String s) {
        TextView t = texto(c, s.toUpperCase(), 11, TENUE, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(c, 2), dp(c, 14), 0, dp(c, 6));
        return t;
    }

    static EditText campoTiempo(Context c, String pista) {
        EditText e = new EditText(c);
        e.setHint(pista);
        e.setHintTextColor(TENUE);
        e.setTextColor(Color.WHITE);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        e.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        e.setBackground(redondo(c, CAMPO, 12));
        return e;
    }

    static LinearLayout.LayoutParams peso(Context c, int alto, float izq, float der) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, alto, 1);
        lp.setMargins(dp(c, izq), 0, dp(c, der), 0);
        return lp;
    }

    static String tamano(long bytes) {
        if (bytes <= 0) return "";
        double mb = bytes / 1048576.0;
        if (mb < 1) return "≈ " + Math.max(1, Math.round(bytes / 1024.0)) + " KB";
        if (mb < 10) return String.format(java.util.Locale.US, "≈ %.1f MB", mb);
        return "≈ " + Math.round(mb) + " MB";
    }

    /** Fila de opciones donde solo una queda marcada (ej. Audio | Video). */
    static final class Segmento {
        interface Al {
            void elegir(int i);
        }

        final LinearLayout vista;
        private final TextView[] titulos;
        private final TextView[] subs;
        private int elegido;

        Segmento(Context c, String[] nombres, String[] subtitulos, int inicial, Al al) {
            vista = new LinearLayout(c);
            vista.setOrientation(LinearLayout.HORIZONTAL);
            vista.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
            vista.setBackground(redondo(c, CAMPO, 14));
            titulos = new TextView[nombres.length];
            subs = new TextView[nombres.length];
            for (int i = 0; i < nombres.length; i++) {
                final int n = i;
                LinearLayout op = new LinearLayout(c);
                op.setOrientation(LinearLayout.VERTICAL);
                op.setGravity(Gravity.CENTER);
                op.setPadding(dp(c, 4), dp(c, 9), dp(c, 4), dp(c, 9));
                titulos[i] = texto(c, nombres[i], 15, Color.WHITE, true);
                titulos[i].setGravity(Gravity.CENTER);
                op.addView(titulos[i]);
                if (subtitulos != null) {
                    subs[i] = texto(c, subtitulos[i], 11, GRIS, false);
                    subs[i].setGravity(Gravity.CENTER);
                    op.addView(subs[i]);
                }
                op.setOnClickListener(v -> {
                    elegir(n);
                    if (al != null) al.elegir(n);
                });
                vista.addView(op, new LinearLayout.LayoutParams(0, -2, 1));
            }
            elegir(inicial);
        }

        void elegir(int i) {
            elegido = i;
            Context c = vista.getContext();
            for (int k = 0; k < titulos.length; k++) {
                View op = (View) titulos[k].getParent();
                boolean si = k == i;
                op.setBackground(si ? degradado(c, 11) : null);
                titulos[k].setTextColor(si ? Color.WHITE : GRIS);
                if (subs[k] != null) subs[k].setTextColor(si ? Color.parseColor("#F2E9FF") : TENUE);
            }
        }

        int elegido() {
            return elegido;
        }

        void subtitulos(String[] s) {
            for (int k = 0; k < subs.length && k < s.length; k++) if (subs[k] != null) subs[k].setText(s[k]);
        }
    }
}
