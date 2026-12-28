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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Descarga en segundo plano, hasta 3 a la vez, con el progreso en una notificación. */
public class Servicio extends Service {
    private static final int PARALELAS = 3;
    private static final String CANAL_PROGRESO = "progreso";
    private static final String CANAL_LISTO = "listo";
    private static final int ID_PROGRESO = 1;
    private static final AtomicInteger siguienteId = new AtomicInteger(100);

    interface Oyente {
        void cambio();
    }

    /** Descargas pendientes o en curso (la pantalla principal las muestra). */
    static final List<Trabajo> trabajos = new ArrayList<>();
    static volatile Oyente oyente;
    private static final Handler principal = new Handler(Looper.getMainLooper());

    private ExecutorService pool;
    private volatile int ultimoStartId;
    private NotificationManager nm;
    private PowerManager.WakeLock bloqueo;
    private long ultimaNotif = 0;

    // ------------------------------------------------------------ para encolar desde las pantallas

    static void encolar(Context c, String url, String tipo, String calidad, String desde, String hasta, String titulo) {
        Intent i = new Intent(c, Servicio.class)
                .putExtra("urls", new String[]{url})
                .putExtra("titulos", new String[]{titulo == null ? "" : titulo})
                .putExtra("tipo", tipo).putExtra("calidad", calidad)
                .putExtra("desde", desde).putExtra("hasta", hasta);
        arrancar(c, i);
    }

    static void encolarLista(Context c, String[] urls, String[] titulos, String tipo, String calidad) {
        Intent i = new Intent(c, Servicio.class)
                .putExtra("urls", urls).putExtra("titulos", titulos)
                .putExtra("tipo", tipo).putExtra("calidad", calidad);
        arrancar(c, i);
    }

    private static void arrancar(Context c, Intent i) {
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    static List<Trabajo> copia() {
        synchronized (trabajos) {
            return new ArrayList<>(trabajos);
        }
    }

    // ------------------------------------------------------------ servicio

    @Override
    public void onCreate() {
        super.onCreate();
        pool = Executors.newFixedThreadPool(PARALELAS);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel p = new NotificationChannel(CANAL_PROGRESO, "Descargando", NotificationManager.IMPORTANCE_LOW);
            p.setShowBadge(false);
            nm.createNotificationChannel(p);
            nm.createNotificationChannel(new NotificationChannel(CANAL_LISTO, "Descargas terminadas", NotificationManager.IMPORTANCE_DEFAULT));
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        bloqueo = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpusFile:descarga");
        bloqueo.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ultimoStartId = startId;
        Notification n = notifProgreso("Preparando…", "", -1);
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESO, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(ID_PROGRESO, n);

        String[] urls = intent == null ? null : intent.getStringArrayExtra("urls");
        if (urls == null || urls.length == 0) {
            terminarSiNoHayMas();
            return START_NOT_STICKY;
        }
        String[] titulos = intent.getStringArrayExtra("titulos");
        for (int k = 0; k < urls.length; k++) {
            String t = titulos != null && k < titulos.length ? titulos[k] : "";
            agregar(new Trabajo(urls[k], intent.getStringExtra("tipo"), intent.getStringExtra("calidad"),
                    intent.getStringExtra("desde"), intent.getStringExtra("hasta"), t));
        }
        return START_NOT_STICKY;
    }

    private void agregar(Trabajo t) {
        synchronized (trabajos) {
            trabajos.add(t);
        }
        bloqueo.acquire(3 * 60 * 60 * 1000L);
        avisar(true);
        pool.execute(() -> trabajar(t));
    }

    private void trabajar(Trabajo t) {
        t.activo = true;
        t.texto = "Preparando…";
        avisar(true);
        try {
            PyObject mod = Motor.modulo(this);
            PyObject r = mod.callAttr("descargar", t.url, t.tipo, t.calidad, t.desde, t.hasta, new Aviso(t));

            PyObject lista = r.callAttr("get", "lista");
            if (lista != null) {
                // Era una lista: se descarga cada elemento por separado
                PyObject titulos = r.callAttr("get", "titulos");
                List<PyObject> us = lista.asList();
                List<PyObject> ts = titulos == null ? null : titulos.asList();
                for (int k = 0; k < us.size(); k++) {
                    String tit = ts != null && k < ts.size() ? ts.get(k).toString() : "";
                    agregar(new Trabajo(us.get(k).toString(), t.tipo, t.calidad, "", "", tit));
                }
                return;
            }

            String ruta = r.callAttr("get", "ruta").toString();
            String nombre = r.callAttr("get", "nombre").toString();
            String ext = r.callAttr("get", "ext").toString();
            PyObject notaPy = r.callAttr("get", "nota");
            String nota = notaPy == null ? "" : notaPy.toString();
            t.titulo = nombre;
            t.texto = "Guardando…";
            avisar(true);
            Uri uri = Guardar.enDescargas(this, new File(ruta), nombre, ext);
            try {
                mod.callAttr("terminar", ruta);
            } catch (Throwable ignorado) {
            }
            Historial.agregar(this, nombre, uri == null ? null : uri.toString(), ext, true);
            notifFinal(true, nota.isEmpty() ? nombre : nombre + "\n⚠️ " + nota, uri, ext);
        } catch (Throwable e) {
            String msg = Motor.mensajeDe(e);
            String detalle = t.url + "\n" + Motor.detalleDe(e);
            Historial.agregar(this, msg, null, null, false, detalle);
            notifFinal(false, msg + "\n" + t.titulo + "\nToca para ver el detalle.", null, null);
        } finally {
            synchronized (trabajos) {
                trabajos.remove(t);
            }
            avisar(true);
            principal.post(this::terminarSiNoHayMas);
        }
    }

    private void terminarSiNoHayMas() {
        synchronized (trabajos) {
            if (!trabajos.isEmpty()) return;
        }
        if (bloqueo.isHeld()) bloqueo.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelfResult(ultimoStartId);
    }

    // ------------------------------------------------------------ progreso

    /** Python llama a progreso(pct, texto) mientras descarga. */
    public class Aviso {
        private final Trabajo t;

        Aviso(Trabajo t) {
            this.t = t;
        }

        public void progreso(int pct, String texto) {
            boolean cambioTexto = !texto.equals(t.texto);
            t.pct = pct;
            t.texto = texto;
            avisar(cambioTexto);
        }
    }

    /** Actualiza la notificación y la pantalla (como mucho ~2 veces por segundo). */
    private void avisar(boolean forzar) {
        long ahora = SystemClock.uptimeMillis();
        synchronized (this) {
            if (!forzar && ahora - ultimaNotif < 500) return;
            ultimaNotif = ahora;
        }
        List<Trabajo> lista = copia();
        int activos = 0, suma = 0, conPct = 0;
        Trabajo primero = null;
        for (Trabajo t : lista) {
            if (!t.activo) continue;
            activos++;
            if (primero == null) primero = t;
            if (t.pct >= 0) {
                suma += t.pct;
                conPct++;
            }
        }
        int enCola = lista.size() - activos;
        if (!lista.isEmpty()) {
            String titulo, linea;
            int pct;
            if (activos <= 1 && primero != null) {
                titulo = primero.titulo;
                linea = primero.texto + (primero.pct >= 0 ? "  " + primero.pct + "%" : "");
                pct = primero.pct;
            } else {
                titulo = "Descargando " + activos + " archivos";
                linea = "";
                pct = conPct > 0 ? suma / conPct : -1;
            }
            if (enCola > 0) linea += (linea.isEmpty() ? "" : "  ·  ") + enCola + " en cola";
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
        int id = siguienteId.getAndIncrement();
        PendingIntent toque = abrirApp();
        if (ok && uri != null) {
            Intent ver = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, Guardar.tipo(ext))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            toque = PendingIntent.getActivity(this, id, ver,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }
        Notification n = constructor(CANAL_LISTO)
                .setSmallIcon(R.drawable.ic_noti)
                .setContentTitle(ok ? ("mp4".equals(ext) ? "🎬 Video listo" : "🎵 Audio listo") : "No se pudo descargar")
                .setContentText(texto)
                .setStyle(new Notification.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
                .setGroup("terminadas")
                .setContentIntent(toque)
                .build();
        nm.notify(id, n);
    }

    @Override
    public void onDestroy() {
        if (pool != null) pool.shutdown();
        if (bloqueo != null && bloqueo.isHeld()) bloqueo.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
