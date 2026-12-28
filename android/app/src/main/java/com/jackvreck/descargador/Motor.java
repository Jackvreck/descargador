package com.jackvreck.descargador;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Arranca Python y deja listo el motor de descarga (yt-dlp). */
final class Motor {
    private static boolean listo = false;
    private static boolean revisado = false;

    private Motor() {}

    /** Módulo Python "descargar" (analizar, descargar, terminar). */
    static synchronized PyObject modulo(Context c) throws Exception {
        Context app = c.getApplicationContext();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(app));
        if (!listo) {
            File zip = copiarMotorIncluido(app);
            Python.getInstance().getModule("motor").callAttr("iniciar",
                    app.getFilesDir().getAbsolutePath(),
                    app.getCacheDir().getAbsolutePath(),
                    app.getApplicationInfo().nativeLibraryDir,
                    zip.getAbsolutePath());
            listo = true;
        }
        return Python.getInstance().getModule("descargar");
    }

    private static PyObject moduloMotor(Context c) throws Exception {
        modulo(c);
        return Python.getInstance().getModule("motor");
    }

    private static boolean calentando = false;

    /** Arranca Python y carga yt-dlp en segundo plano para que la primera descarga no espere. */
    static void precalentar(Context c) {
        synchronized (Motor.class) {
            if (calentando) return;
            calentando = true;
        }
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                modulo(app).callAttr("precalentar");
            } catch (Throwable ignorado) {
            }
            revisarActualizacion(app);
        }, "precalentar").start();
    }

    /** Busca una versión nueva de yt-dlp una vez por arranque (y como mucho 1 vez al día). */
    static void revisarActualizacion(Context c) {
        synchronized (Motor.class) {
            if (revisado) return;
            revisado = true;
        }
        try {
            moduloMotor(c).callAttr("actualizar_motor");
        } catch (Throwable ignorado) {
            // Sin internet o GitHub no responde: se sigue con la versión actual
        }
    }

    static String actualizarAhora(Context c) {
        try {
            return moduloMotor(c).callAttr("actualizar_motor", true).toString();
        } catch (Throwable t) {
            return "No se pudo revisar (¿hay internet?)";
        }
    }

    static String version(Context c) {
        try {
            return moduloMotor(c).callAttr("version_motor").toString();
        } catch (Throwable t) {
            return "?";
        }
    }

    /** Copia el yt-dlp que viene dentro del APK (solo cuando se instala o actualiza la app). */
    private static File copiarMotorIncluido(Context c) throws Exception {
        File destino = new File(c.getFilesDir(), "yt-dlp-incluido.zip");
        SharedPreferences prefs = c.getSharedPreferences("motor", Context.MODE_PRIVATE);
        PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        long marca = pi.lastUpdateTime;
        if (destino.exists() && prefs.getLong("copiado", 0) == marca) return destino;

        File temporal = new File(c.getFilesDir(), "yt-dlp-incluido.tmp");
        try (InputStream in = c.getAssets().open("yt-dlp.zip");
             OutputStream out = new FileOutputStream(temporal)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        if (!temporal.renameTo(destino)) throw new Exception("No se pudo preparar el motor");
        prefs.edit().putLong("copiado", marca).apply();
        return destino;
    }

    /** Detalle técnico del error (lo que va después de "[detalle] "). */
    static String detalleDe(Throwable t) {
        String m = t.getMessage();
        if (m == null) return t.getClass().getSimpleName();
        int i = m.indexOf("[detalle] ");
        if (i >= 0) {
            String d = m.substring(i + 10).trim();
            int fin = d.indexOf("\n  File ");  // cortar el traceback de Python si viene
            return fin > 0 ? d.substring(0, fin).trim() : d;
        }
        return m.length() > 400 ? m.substring(0, 400) : m;
    }

    /** Quita el "RuntimeError: " que Python pone delante del mensaje. */
    static String mensajeDe(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.trim().isEmpty()) return "No se pudo descargar. Prueba otra vez.";
        m = m.trim();
        int salto = m.indexOf('\n');
        if (salto > 0) m = m.substring(0, salto);
        java.util.regex.Matcher mt = java.util.regex.Pattern
                .compile("^[A-Za-z_.]*(Error|Exception): ").matcher(m);
        if (mt.find()) m = m.substring(mt.end());
        return m;
    }
}
