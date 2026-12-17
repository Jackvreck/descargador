package com.jackvreck.descargador;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Guarda las últimas descargas para mostrarlas en la pantalla principal. */
final class Historial {
    static final int MAXIMO = 15;

    static final class Item {
        final String nombre, uri, ext;
        final boolean ok;

        Item(String nombre, String uri, String ext, boolean ok) {
            this.nombre = nombre;
            this.uri = uri;
            this.ext = ext;
            this.ok = ok;
        }
    }

    private Historial() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("historial", Context.MODE_PRIVATE);
    }

    static synchronized void agregar(Context c, String nombre, String uri, String ext, boolean ok) {
        try {
            JSONArray viejo = new JSONArray(prefs(c).getString("items", "[]"));
            JSONArray nuevo = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("n", nombre);
            o.put("u", uri == null ? "" : uri);
            o.put("e", ext == null ? "" : ext);
            o.put("ok", ok);
            nuevo.put(o);
            for (int i = 0; i < viejo.length() && nuevo.length() < MAXIMO; i++) nuevo.put(viejo.get(i));
            prefs(c).edit().putString("items", nuevo.toString()).apply();
        } catch (Exception ignorado) {
        }
    }

    static synchronized List<Item> leer(Context c) {
        List<Item> lista = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("items", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                lista.add(new Item(o.optString("n"), o.optString("u"), o.optString("e"), o.optBoolean("ok", true)));
            }
        } catch (Exception ignorado) {
        }
        return lista;
    }

    static synchronized void borrar(Context c) {
        prefs(c).edit().remove("items").apply();
    }
}
