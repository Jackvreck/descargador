package com.jackvreck.descargador;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import com.chaquo.python.PyObject;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Descarga en segundo plano (una detrás de otra) y muestra el progreso en una notificación. */
public class Servicio extends Service {
    static final String EXTRA_TEXTO = "texto";
    static final String EXTRA_MODO = "modo";
    private static final String CANAL_PROGRESO = "progreso";
    private static final String CANAL_LISTO = "listo";
    private static final int ID_PROGRESO = 1;
    private static final AtomicInteger siguienteId = new AtomicInteger(100);

    /** Estado que lee la pantalla principal. */
    static final class Estado {
        boolean activo;
        String titulo = "";
        String texto = "";
        int pct = -1;
        int enCola;
    }

    interface Oyente {
        void cambio();
    }

    static final Estado estado = new Estado();
    static volatile Oyente oyente;
    private static final Handler principal = new Handler(Looper.getMainLooper());

    private final ExecutorService cola = Executors.newSingleThreadExecutor();
    private final AtomicInteger pendientes = new AtomicInteger();
    private volatile int ultimoStartId;
    private NotificationManager nm;
    private PowerManager.WakeLock bloqueo;

    public static void encolar(Context c, String texto, String modo) {
        Intent i = new Intent(c, Servicio.class)
                .putExtra(EXTRA_TEXTO, texto)
                .putExtra(EXTRA_MODO, modo);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel p = new NotificationChannel(CANAL_PROGRESO, "Descargando", NotificationManager.IMPORTANCE_LOW);
            p.setShowBadge(false);
            nm.createNotificationChannel(p);
            nm.createNotificationChannel(new NotificationChannel(CANAL_LISTO, "Descargas terminadas", NotificationManager.IMPORTANCE_DEFAULT));
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        bloqueo = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Descargador:descarga");
        bloqueo.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ultimoStartId = startId;
        Notification n = notifProgreso("Preparando…", "", -1);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID_PROGRESO, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(ID_PROGRESO, n);
        }
        if (intent == null || intent.getStringExtra(EXTRA_TEXTO) == null) {
            terminarSiNoHayMas();
            return START_NOT_STICKY;
        }
        final String texto = intent.getStringExtra(EXTRA_TEXTO);
        final String modo = "mp4".equals(intent.getStringExtra(EXTRA_MODO)) ? "mp4" : "mp3";
        pendientes.incrementAndGet();
        bloqueo.acquire(60 * 60 * 1000L);
        publicar(true, estado.activo ? estado.titulo : "En cola…", estado.activo ? estado.texto : "", estado.pct);
        cola.execute(() -> trabajar(texto, modo));
        return START_NOT_STICKY;
    }

    private void trabajar(String texto, String modo) {
        String etiqueta = modo.toUpperCase();
        publicar(true, "Descargando " + etiqueta, "Preparando…", -1);
        try {
            PyObject mod = Motor.modulo(this);
            Motor.revisarActualizacion(this);
            PyObject r = mod.callAttr("descargar", texto, modo, new Aviso("Descargando " + etiqueta));
            String ruta = r.callAttr("get", "ruta").toString();
            String nombre = r.callAttr("get", "nombre").toString();
            String ext = r.callAttr("get", "ext").toString();

            publicar(true, nombre, "Guardando en Descargas…", -1);
            File archivo = new File(ruta);
            Uri uri = Guardar.enDescargas(this, archivo, nombre, ext);
            archivo.delete();

            Historial.agregar(this, nombre, uri == null ? null : uri.toString(), ext, true);
            notifFinal(true, nombre, uri, ext);
        } catch (Throwable t) {
            String msg = Motor.mensajeDe(t);
            Historial.agregar(this, "Error: " + msg, null, null, false);
            notifFinal(false, msg, null, null);
        } finally {
            int quedan = pendientes.decrementAndGet();
            if (quedan <= 0) {
                publicar(false, "", "", -1);
                principal.post(this::terminarSiNoHayMas);
            }
        }
    }

    private void terminarSiNoHayMas() {
        if (pendientes.get() > 0) return;
        if (bloqueo.isHeld()) bloqueo.release();
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        stopSelfResult(ultimoStartId);
    }

    // ------------------------------------------------------------ progreso

    /** Python llama a progreso(pct, texto) mientras descarga. */
    public class Aviso {
        private final String titulo;
        private long ultimo = 0;
        private String ultimoTexto = "";

        Aviso(String titulo) {
            this.titulo = titulo;
        }

        public void progreso(int pct, String texto) {
            long ahora = SystemClock.uptimeMillis();
            if (texto.equals(ultimoTexto) && ahora - ultimo < 700 && pct != 100) return;
            ultimo = ahora;
            ultimoTexto = texto;
            publicar(true, titulo, texto, pct);
        }
    }

    private void publicar(boolean activo, String titulo, String texto, int pct) {
        synchronized (estado) {
            estado.activo = activo;
            estado.titulo = titulo;
            estado.texto = texto;
            estado.pct = pct;
            estado.enCola = Math.max(0, pendientes.get() - 1);
        }
        if (activo) {
            String linea = texto;
            if (estado.enCola > 0) linea += "  ·  " + estado.enCola + " en cola";
            nm.notify(ID_PROGRESO, notifProgreso(titulo, linea, pct));
        }
        principal.post(() -> {
            Oyente o = oyente;
            if (o != null) o.cambio();
        });
    }

    private PendingIntent abrirApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Builder constructor(String canal) {
        return Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, canal) : new Notification.Builder(this);
    }

    private Notification notifProgreso(String titulo, String texto, int pct) {
        Notification.Builder b = constructor(CANAL_PROGRESO)
                .setSmallIcon(R.drawable.ic_noti)
                .setContentTitle(titulo)
                .setContentText(texto)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(abrirApp());
        if (pct >= 0 && pct <= 100) b.setProgress(100, pct, false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    private void notifFinal(boolean ok, String texto, Uri uri, String ext) {
        PendingIntent toque = abrirApp();
        if (ok && uri != null) {
            Intent ver = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, Guardar.tipo(ext))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            toque = PendingIntent.getActivity(this, siguienteId.get(), ver,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }
        Notification n = constructor(CANAL_LISTO)
                .setSmallIcon(R.drawable.ic_noti)
                .setContentTitle(ok ? "✅ Descargado" : "❌ No se pudo descargar")
                .setContentText(texto)
                .setStyle(new Notification.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
                .setContentIntent(toque)
                .build();
        nm.notify(siguienteId.getAndIncrement(), n);
    }

    @Override
    public void onDestroy() {
        cola.shutdown();
        if (bloqueo != null && bloqueo.isHeld()) bloqueo.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
