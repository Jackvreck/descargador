"""
Spotify no permite descargar su audio (está cifrado). Lo que se hace aquí:
lee el nombre de la canción y el artista desde la página pública de Spotify
y busca esa misma canción en YouTube Music para descargarla desde ahí.
"""
import html as html_lib
import itertools
import json
import re
import urllib.request
from urllib.parse import quote_plus, urlparse

import motor

_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
       "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
_PATRON = re.compile(
    r"open\.spotify\.com/(?:intl-[\w-]+/|embed/)?(track|album|playlist|artist|episode|show)/([A-Za-z0-9]+)")


def es_spotify(url):
    host = (urlparse(url).hostname or "").lower()
    return host.endswith("spotify.com") or host.endswith("spotify.link") or host == "spotify.app.link" \
        or url.startswith("spotify:")


def _descargar_html(url):
    pedido = urllib.request.Request(url, headers={
        "User-Agent": _UA, "Accept-Language": "es-ES,es;q=0.9,en;q=0.8"})
    with urllib.request.urlopen(pedido, timeout=20, context=motor._contexto_ssl()) as r:
        return r.geturl(), r.read().decode("utf-8", "replace")


def tipo_e_id(url):
    """('track', 'ID') a partir de cualquier enlace o URI de Spotify."""
    m = re.match(r"spotify:(track|album|playlist|artist|episode|show):([A-Za-z0-9]+)", url)
    if m:
        return m.group(1), m.group(2)
    m = _PATRON.search(url)
    if m:
        return m.group(1), m.group(2)
    # Enlaces cortos (spotify.link/...): seguir la redirección
    final, pagina = _descargar_html(url)
    m = _PATRON.search(final) or _PATRON.search(pagina)
    if m:
        return m.group(1), m.group(2)
    raise RuntimeError("No se reconoció el enlace de Spotify.")


def _meta(pagina, nombre):
    m = re.search(r'<meta[^>]+(?:property|name)="%s"[^>]+content="([^"]*)"' % re.escape(nombre), pagina)
    if not m:
        m = re.search(r'<meta[^>]+content="([^"]*)"[^>]+(?:property|name)="%s"' % re.escape(nombre), pagina)
    return html_lib.unescape(m.group(1)).strip() if m else ""


def _metas(pagina, nombre):
    return [html_lib.unescape(x) for x in re.findall(
        r'<meta[^>]+(?:property|name)="%s"[^>]+content="([^"]*)"' % re.escape(nombre), pagina)]


def _datos_next(pagina):
    m = re.search(r'<script[^>]+id="__NEXT_DATA__"[^>]*>(.*?)</script>', pagina, re.S)
    if not m:
        return None
    try:
        return json.loads(m.group(1))
    except ValueError:
        return None


def _recorrer(obj):
    if isinstance(obj, dict):
        yield obj
        for v in obj.values():
            yield from _recorrer(v)
    elif isinstance(obj, list):
        for v in obj:
            yield from _recorrer(v)


def _separar_artistas(texto):
    return [a.strip() for a in re.split(r",\s*|\s+&\s+", texto or "") if a.strip()]


def cancion(url):
    """{'titulo', 'artistas', 'duracion'} de una canción de Spotify."""
    tipo, ident = tipo_e_id(url)
    if tipo != "track":
        raise RuntimeError("Ese enlace de Spotify no es una canción.")
    titulo, artistas, duracion = "", [], 0

    # 1) Página pública de la canción
    try:
        _, pagina = _descargar_html(f"https://open.spotify.com/track/{ident}")
        t = re.search(r"<title>(.*?)</title>", pagina, re.S)
        t = html_lib.unescape(t.group(1)).strip() if t else ""
        m = re.match(r"^(.*) - (?:song|canción|cancion)(?: and lyrics| y letra| y letras)?"
                     r" (?:by|de|por) (.*?) \| Spotify$", t)
        if m:
            titulo, artistas = m.group(1).strip(), _separar_artistas(m.group(2))
        titulo = titulo or _meta(pagina, "og:title")
        if not artistas:
            musico = _meta(pagina, "music:musician_description")
            desc = _meta(pagina, "og:description")
            if musico:
                artistas = _separar_artistas(musico)
            elif " · " in desc:
                artistas = _separar_artistas(desc.split(" · ")[0])
        d = _meta(pagina, "music:duration")
        duracion = int(d) if d.isdigit() else 0
    except Exception:
        pass

    # 2) Reproductor incrustado (trae los datos en JSON)
    if not titulo or not artistas:
        try:
            _, pagina = _descargar_html(f"https://open.spotify.com/embed/track/{ident}")
            datos = _datos_next(pagina)
            for d in _recorrer(datos):
                if d.get("type") == "track" and (d.get("name") or d.get("title")):
                    titulo = titulo or d.get("name") or d.get("title")
                    if not artistas:
                        artistas = [a.get("name") for a in d.get("artists") or [] if a.get("name")]
                        if not artistas and d.get("subtitle"):
                            artistas = _separar_artistas(d["subtitle"])
                    duracion = duracion or int((d.get("duration") or 0) / 1000)
                    break
        except Exception:
            pass

    # 3) oEmbed (solo trae el título)
    if not titulo:
        try:
            _, texto = _descargar_html("https://open.spotify.com/oembed?url=" +
                                       quote_plus(f"https://open.spotify.com/track/{ident}"))
            titulo = json.loads(texto).get("title", "")
        except Exception:
            pass

    if not titulo:
        raise RuntimeError("No se pudo leer la canción de Spotify.")
    return {"titulo": titulo, "artistas": artistas, "duracion": duracion}


def lista(url):
    """(nombre, [(url_cancion, 'Artista - Canción'), ...]) de un álbum o playlist."""
    tipo, ident = tipo_e_id(url)
    if tipo == "track":
        raise RuntimeError("Es una canción, no una lista.")
    if tipo not in ("album", "playlist"):
        raise RuntimeError("Comparte una canción, álbum o playlist de Spotify (los podcasts no se pueden).")

    nombre, canciones = "", []
    # 1) Reproductor incrustado: lista con título y artistas de cada canción
    try:
        _, pagina = _descargar_html(f"https://open.spotify.com/embed/{tipo}/{ident}")
        datos = _datos_next(pagina)
        for d in _recorrer(datos):
            if isinstance(d.get("trackList"), list) and d["trackList"]:
                nombre = d.get("name") or d.get("title") or ""
                for t in d["trackList"]:
                    m = re.match(r"spotify:track:([A-Za-z0-9]+)", t.get("uri") or "")
                    if m:
                        artista = t.get("subtitle") or ""
                        tit = t.get("title") or ""
                        canciones.append((f"https://open.spotify.com/track/{m.group(1)}",
                                          f"{artista} - {tit}".strip(" -")))
                break
    except Exception:
        pass

    # 2) Página pública: enlaces a cada canción en las etiquetas meta
    if not canciones:
        _, pagina = _descargar_html(f"https://open.spotify.com/{tipo}/{ident}")
        nombre = nombre or _meta(pagina, "og:title")
        vistos = set()
        for u in _metas(pagina, "music:song"):
            m = _PATRON.search(u)
            if m and m.group(1) == "track" and m.group(2) not in vistos:
                vistos.add(m.group(2))
                canciones.append((f"https://open.spotify.com/track/{m.group(2)}", ""))

    if not canciones:
        raise RuntimeError("No se pudo leer la lista de Spotify (¿es privada?).")
    return nombre or "Lista de Spotify", canciones


def buscar_en_youtube_music(ydl, titulo, artistas, duracion):
    """Enlace de YouTube Music de la canción que mejor coincide."""
    consulta = " ".join([artistas[0] if artistas else "", titulo]).strip()
    candidatos = []
    for busqueda in (f"https://music.youtube.com/search?q={quote_plus(consulta)}#songs",
                     f"ytsearch5:{consulta} audio"):
        try:
            info = ydl.extract_info(busqueda, download=False, process=False)
            candidatos = [e for e in itertools.islice(info.get("entries") or [], 8) if e and e.get("id")]
        except Exception:
            candidatos = []
        if candidatos:
            break
    if not candidatos:
        raise RuntimeError("No se encontró esa canción en YouTube Music.")

    elegido = candidatos[0]
    if duracion:
        cerca = [e for e in candidatos if e.get("duration") and abs(e["duration"] - duracion) <= 8]
        if cerca:
            elegido = cerca[0]
    return f"https://music.youtube.com/watch?v={elegido['id']}"
