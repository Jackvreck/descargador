package com.jackvreck.descargador;

import java.util.concurrent.atomic.AtomicInteger;

/** Una descarga en la cola. */
final class Trabajo {
    private static final AtomicInteger contador = new AtomicInteger(1);

    final int id = contador.getAndIncrement();
    final String url, tipo, calidad, desde, hasta;
    volatile String titulo;
    volatile String texto = "En cola";
    volatile int pct = -1;
    volatile boolean activo = false;

    Trabajo(String url, String tipo, String calidad, String desde, String hasta, String titulo) {
        this.url = url;
        this.tipo = "video".equals(tipo) ? "video" : "audio";
        this.calidad = calidad == null ? "alta" : calidad;
        this.desde = desde == null ? "" : desde;
        this.hasta = hasta == null ? "" : hasta;
        this.titulo = titulo == null || titulo.isEmpty() ? url : titulo;
    }
}
