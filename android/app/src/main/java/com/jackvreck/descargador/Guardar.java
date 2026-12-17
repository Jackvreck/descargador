package com.jackvreck.descargador;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Copia el archivo terminado a la carpeta "Descargas" del celular. */
final class Guardar {
    private Guardar() {}

    static String tipo(String ext) {
        if ("mp3".equals(ext)) return "audio/mpeg";
        if ("mp4".equals(ext)) return "video/mp4";
        if ("m4a".equals(ext)) return "audio/mp4";
        if ("webm".equals(ext)) return "video/webm";
        return "application/octet-stream";
    }

    static Uri enDescargas(Context c, File archivo, String nombre, String ext) throws IOException {
        String mime = tipo(ext);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = c.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("No se pudo crear el archivo en Descargas");
            try (InputStream in = new FileInputStream(archivo);
                 OutputStream out = cr.openOutputStream(uri)) {
                if (out == null) throw new IOException("No se pudo escribir en Descargas");
                copiar(in, out);
            } catch (IOException e) {
                cr.delete(uri, null, null);
                throw e;
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            return uri;
        }

        // Android 9 o anterior
        File carpeta = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        carpeta.mkdirs();
        File destino = new File(carpeta, nombre);
        String base = nombre.contains(".") ? nombre.substring(0, nombre.lastIndexOf('.')) : nombre;
        for (int i = 1; destino.exists(); i++) destino = new File(carpeta, base + " (" + i + ")." + ext);
        try (InputStream in = new FileInputStream(archivo);
             OutputStream out = new FileOutputStream(destino)) {
            copiar(in, out);
        }
        final Uri[] resultado = {null};
        final CountDownLatch listo = new CountDownLatch(1);
        MediaScannerConnection.scanFile(c, new String[]{destino.getAbsolutePath()},
                new String[]{mime}, (ruta, uri) -> {
                    resultado[0] = uri;
                    listo.countDown();
                });
        try {
            listo.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignorado) {
        }
        return resultado[0];
    }

    private static void copiar(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[256 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
