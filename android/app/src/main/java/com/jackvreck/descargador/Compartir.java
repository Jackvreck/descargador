package com.jackvreck.descargador;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Se abre al elegir "Descargar MP3" o "Descargar MP4" en el menú Compartir de YouTube.
 * No muestra ninguna pantalla: manda la descarga al servicio y se cierra.
 */
public class Compartir extends Activity {
    @Override
    protected void onCreate(Bundle guardado) {
        super.onCreate(guardado);
        Intent i = getIntent();
        String texto = i == null ? null : i.getStringExtra(Intent.EXTRA_TEXT);
        if (texto == null && i != null && i.getData() != null) texto = i.getData().toString();

        String clase = i != null && i.getComponent() != null ? i.getComponent().getClassName() : "";
        String modo = clase.endsWith("Mp4") ? "mp4" : "mp3";

        if (texto == null || texto.trim().isEmpty()) {
            Toast.makeText(this, "No llegó ningún enlace", Toast.LENGTH_SHORT).show();
        } else {
            Servicio.encolar(this, texto, modo);
            Toast.makeText(this, modo.equals("mp4") ? "🎬 Descargando MP4…" : "🎵 Descargando MP3…",
                    Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
