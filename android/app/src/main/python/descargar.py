"""
Motor de descarga de OpusFile (se ejecuta con Chaquopy dentro de Android).

Java llama a:
    precalentar()                                   -> versión de yt-dlp
    analizar(texto)                                 -> dict con título, duración y tamaños
    descargar(texto, tipo, calidad, desde, hasta, aviso)
        -> dict {ruta, nombre, ext}   o   {lista: [urls], titulos: [...]} si es una lista
    terminar(ruta)                                  -> borra los temporales de esa descarga
`aviso` es un objeto Java con el método progreso(int pct, String texto).
"""
import os
import re
import shutil
import subprocess
import threading
import time
import uuid
from urllib.parse import parse_qs, urlparse

import arreglos
import motor
import spotify

CALIDAD_AUDIO = {"alta": 192, "media": 128, "baja": 64}      # kbps del MP3
CALIDAD_VIDEO = {"alta": 1080, "media": 720, "baja": 480}    # altura máxima del video
_ORDEN = ("alta", "media", "baja")

_CACHE = {}               # url -> (hora, info) para no analizar dos veces
_CACHE_LOCK = threading.Lock()
_CACHE_VIDA = 30 * 60
PERMITIR_ARCHIVOS = False  # solo para pruebas en la PC


# ---------------------------------------------------------------- utilidades
def _nativo(nombre):
    return os.path.join(motor._ESTADO["native"], nombre)


def _base(logger, clientes=None):
    arreglos.aplicar()
    extra = {"youtube": {"player_client": list(clientes)}} if clientes else {}
    return {
        "extractor_args": extra,
        "noplaylist": True,
        "extract_flat": "in_playlist",
        "quiet": True,
        "no_warnings": False,  # los avisos van al logger (no se muestran), sirven para el diagnóstico
        "noprogress": True,
        "logger": logger,
        "ffmpeg_location": _nativo("libffmpeg.so"),
        "js_runtimes": {"quickjs": {"path": _nativo("libqjs.so")}},
        "cachedir": os.path.join(motor._ESTADO["files"], "cache-ytdlp"),
        "socket_timeout": 20,
        "retries": 5,
        "fragment_retries": 5,
        "extractor_retries": 2,
        "concurrent_fragment_downloads": 4,
        "overwrites": True,
        "enable_file_urls": PERMITIR_ARCHIVOS,
    }


class _Silencio:
    def __init__(self):
        self.ultimo_error = ""
        self.formato = ""
        self.avisos = []

    def debug(self, msg):
        # "[info] abc: Downloading 1 format(s): 140" -> recordar qué formato se eligió
        m = re.search(r"Downloading \d+ format\(s\): (\S+)", str(msg))
        if m and f"[{m.group(1)}]" not in self.formato:
            self.formato += f" [{m.group(1)}]"

    def info(self, msg):
        self.debug(msg)
    def warning(self, msg):
        # Guardar avisos útiles para diagnosticar (JavaScript, PO token, retos de YouTube…)
        t = str(msg)
        if "[youtube" in t.lower() or re.search(r"challenge|javascript|po token|sabr|bot", t, re.I):
            t = re.sub(r"\x1b\[[0-9;]*m", "", t).replace("WARNING: ", "")
            if t[:80] not in "".join(self.avisos) and len(self.avisos) < 4:
                self.avisos.append(t[:140])

    def error(self, msg):
        self.ultimo_error = msg


def precalentar():
    """Carga yt-dlp en memoria (y deja los .pyc guardados) para que la descarga empiece al toque."""
    import yt_dlp
    import yt_dlp.downloader.http  # noqa: F401
    import yt_dlp.extractor.youtube  # noqa: F401
    import yt_dlp.postprocessor.ffmpeg  # noqa: F401
    arreglos.aplicar()
    return yt_dlp.version.__version__


def diagnostico():
    """Texto con el estado del motor, para revisar problemas."""
    import yt_dlp
    arreglos.aplicar()
    lineas = [f"yt-dlp {yt_dlp.version.__version__}"]
    try:
        import yt_dlp_ejs
        lineas.append(f"ejs {yt_dlp_ejs.version}")
    except Exception as e:
        lineas.append(f"ejs: falta ({e})")
    qjs = _nativo("libqjs.so")
    try:
        r = subprocess.run([qjs, "--help"], capture_output=True, text=True, timeout=30)
        lineas.append(f"qjs --help -> código {r.returncode}; stdout: {r.stdout.strip()[:80]!r}; stderr: {r.stderr.strip()[:200]!r}")
    except Exception as e:
        lineas.append(f"qjs no se pudo ejecutar: {e}")
    try:
        import tempfile
        with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False) as f:
            f.write("let s=0; for (let i=0;i<3e6;i++) s+=i%7; console.log('ok', s);")
        t = time.time()
        r = subprocess.run([qjs, "--script", f.name], capture_output=True, text=True, timeout=60)
        os.remove(f.name)
        lineas.append(f"qjs prueba -> código {r.returncode}, {time.time() - t:.1f}s; stdout: {r.stdout.strip()!r}; stderr: {r.stderr.strip()[:200]!r}")
    except Exception as e:
        lineas.append(f"qjs prueba falló: {e}")
    try:
        from yt_dlp.utils._jsruntime import QuickJsRuntime
        info = QuickJsRuntime(qjs).info
        lineas.append(f"yt-dlp detecta: {info.name} {info.version} soportado={info.supported}" if info else "yt-dlp detecta: nada")
    except Exception as e:
        lineas.append(f"detección falló: {e}")
    try:
        r = subprocess.run([_nativo("libffmpeg.so"), "-version"], capture_output=True, text=True, timeout=30)
        lineas.append((r.stdout.splitlines() or ["ffmpeg: sin salida"])[0][:80])
    except Exception as e:
        lineas.append(f"ffmpeg no se pudo ejecutar: {e}")
    lineas.append(arreglos.resumen())
    return "\n".join(lineas)


def _segundos(texto):
    """'1:30' -> 90, '1:02:03' -> 3723, '45' -> 45, '' -> None."""
    texto = str(texto or "").strip().replace(".", ":").replace(",", ":")
    if not texto:
        return None
    partes = texto.split(":")
    if not all(p.strip().isdigit() for p in partes) or len(partes) > 3:
        raise ValueError("Escribe el tiempo como 1:30 (minutos:segundos)")
    total = 0
    for p in partes:
        total = total * 60 + int(p)
    return total


def _reloj(seg):
    seg = int(seg or 0)
    h, r = divmod(seg, 3600)
    m, s = divmod(r, 60)
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


# ---------------------------------------------------------------- enlaces
def extraer_url(texto):
    """Saca el enlace de un texto compartido (las apps suelen añadir texto)."""
    texto = (texto or "").strip()
    enlaces = re.findall(r"https?://\S+", texto)
    if enlaces:
        return enlaces[0].rstrip(").,!?»\"'")
    m = re.search(r"spotify:(track|album|playlist):[A-Za-z0-9]+", texto)
    if m:
        return m.group(0)
    if PERMITIR_ARCHIVOS and texto.startswith("file://"):
        return texto
    if re.match(r"^(www\.|m\.|music\.|vm\.|vt\.)?[\w-]+\.[a-z]{2,}/", texto):
        return "https://" + texto
    return texto


def es_youtube_music(url):
    if "://" not in url:
        url = "https://" + url
    return (urlparse(url).hostname or "").lower() == "music.youtube.com"


def _es_youtube(url):
    host = (urlparse(url).hostname or "").lower()
    return host.endswith("youtube.com") or host.endswith("youtu.be")


def _url_de_lista(url):
    """Si un video viene de una lista de YouTube, devuelve el enlace de la lista completa."""
    if not _es_youtube(url):
        return ""
    q = parse_qs(urlparse(url).query)
    lista = (q.get("list") or [""])[0]
    if not lista or not q.get("v") or lista.startswith(("RD", "UL", "LL", "WL")):
        return ""  # sin lista, o es un "Mix"/radio infinito
    host = "music.youtube.com" if es_youtube_music(url) else "www.youtube.com"
    return f"https://{host}/playlist?list={lista}"


# ---------------------------------------------------------------- nombres
def _limpiar_artista(nombre):
    for basura in (" - Topic", "VEVO", "Vevo", " Official", " Oficial"):
        nombre = nombre.replace(basura, "")
    return nombre.strip()


def _solo_letras(texto):
    return "".join(c for c in texto.casefold() if c.isalnum())


def _titulo_limpio(info):
    """Títulos de TikTok/Instagram/Facebook suelen ser descripciones largas con #hashtags."""
    t = (info.get("title") or "").strip()
    if not _es_youtube(info.get("webpage_url") or ""):
        t = re.sub(r"#[\w\u00C0-\u024F]+", "", t)
        t = re.sub(r"\s+", " ", t).strip(" -|·.")
        if len(t) > 80:
            t = t[:80].rsplit(" ", 1)[0] + "…"
    if not t or re.match(r"^(video|post|reel) (by|de) ", t, re.I):
        autor = info.get("uploader") or info.get("channel") or info.get("extractor_key") or "Video"
        t = f"{autor} - {info.get('id', '')}".strip(" -")
    return t


def _es_musica(info):
    return (info.get("extractor_key") or "").lower().startswith(("soundcloud", "bandcamp"))


def _tiene_video(info):
    formatos = info.get("formats") or [info]
    return any(f.get("vcodec") not in ("none",) for f in formatos) and not _es_musica(info)


def _artista(info):
    artistas = (info.get("artists") or info.get("creators")
                or [info.get("artist") or info.get("creator") or ""])
    artistas = [a.strip() for a in artistas if a and a.strip()]
    if artistas:
        return ", ".join(artistas), artistas[0]
    a = _limpiar_artista(info.get("uploader") or info.get("channel") or "")
    return a, a


def nombre_y_etiquetas(info, url):
    """YouTube Music: 'Artista - Canción'. Lo demás: el título del video."""
    import yt_dlp
    artista, principal = _artista(info)
    if es_youtube_music(url) or _es_musica(info):
        titulo = (info.get("track") or info.get("title") or "Canción").strip()
        if artista and not (_solo_letras(principal) and _solo_letras(principal) in _solo_letras(titulo)):
            nombre = f"{artista} - {titulo}"
        else:
            nombre = titulo
    else:
        titulo = _titulo_limpio(info)
        nombre = titulo
    nombre = yt_dlp.utils.sanitize_filename(nombre)[:150].strip() or "Descarga"
    return nombre, {"title": titulo, "artist": artista}


# ---------------------------------------------------------------- errores
def _detalle(texto):
    """Última línea técnica del error, sin códigos de color, para poder revisarla después."""
    texto = re.sub(r"\x1b\[[0-9;]*m", "", str(texto or "")).strip()
    lineas = [l.strip() for l in texto.splitlines() if l.strip()]
    errores = [l for l in lineas if "ERROR" in l or "Error" in l]
    linea = (errores or lineas or [""])[-1]
    return linea[:400]


def _error(e, logger=None):
    """RuntimeError con el mensaje para el usuario y, en otra línea, el detalle técnico."""
    extra = logger.ultimo_error if logger and logger.ultimo_error not in str(e) else ""
    crudo = f"{e} {extra}"
    return RuntimeError(f"{mensaje_de_error(crudo)}\n[detalle] {_detalle(crudo)}")


def mensaje_de_error(error):
    t = str(error).lower()
    if "not a bot" in t or "confirm you" in t and "bot" in t:
        return "YouTube frenó la descarga porque cree que eres un bot. Prueba con datos móviles o en unos minutos."
    if "escribe el tiempo" in t or "fragmento" in t or "spotify" in t or "youtube music" in t:
        return str(error)
    if "unsupported url" in t or "is not a valid url" in t or "no se encontró un enlace" in t:
        return "Ese enlace no es compatible. Copia el enlace de la publicación o video."
    if "instagram" in t and ("login" in t or "sign in" in t or "rate-limit" in t or "cookies" in t):
        return "Instagram pide iniciar sesión para esa publicación."
    if "there is no video" in t or "no video formats" in t:
        return "Esa publicación no tiene video ni audio para descargar."
    if "private" in t:
        return "Ese contenido es privado."
    if "confirm your age" in t or ("age" in t and "restrict" in t):
        return "Ese video tiene restricción de edad y pide iniciar sesión."
    if "sign in" in t or "login" in t or "log in" in t:
        return "Ese sitio pide iniciar sesión para ese contenido."
    if "requested format is not available" in t or "format is not available" in t:
        return "No está disponible esa calidad. Prueba con otra."
    if "unavailable" in t or "not available" in t or "removed" in t:
        return "Ese contenido no está disponible."
    if ("network" in t or "connection" in t or "timed out" in t
            or "getaddrinfo" in t or "unreachable" in t):
        return "No hay conexión a internet o es muy lenta."
    if "no space" in t:
        return "No queda espacio en el celular."
    if "http error 400" in t or "bad request" in t:
        return "YouTube rechazó la descarga (error 400)."
    if "403" in t or "forbidden" in t:
        return "YouTube rechazó la descarga (error 403). Prueba otra vez en unos minutos."
    if "429" in t or "too many requests" in t:
        return "Demasiadas descargas seguidas; el sitio pidió esperar unos minutos."
    if "ffmpeg" in t:
        return "Falló la conversión del archivo."
    return "No se pudo descargar. Prueba otra vez o con otro enlace."


# ---------------------------------------------------------------- caché de análisis
def _cache_poner(url, datos):
    with _CACHE_LOCK:
        ahora = time.time()
        for k in [k for k, (t, _) in _CACHE.items() if ahora - t > _CACHE_VIDA]:
            del _CACHE[k]
        _CACHE[url] = (ahora, datos)


def _cache_sacar(url):
    with _CACHE_LOCK:
        par = _CACHE.get(url)
    if par and time.time() - par[0] < _CACHE_VIDA:
        return par[1]
    return None


# ---------------------------------------------------------------- formatos y tamaños
# Preferir H.264 (se reproduce en todos los celulares), luego VP9, y AV1 solo si no hay otra cosa
_AVC = "[vcodec~='^(avc|h264)']"
_VP9 = "[vcodec~='^vp0?9']"
_NO_AV1 = "[vcodec!~=?'^av0?1']"
_FORMATO_VIDEO = (f"bv*{_AVC}+ba[ext=m4a]/bv*{_AVC}+ba/b{_AVC}/"
                  f"bv*{_VP9}+ba[ext=m4a]/bv*{_VP9}+ba/b{_VP9}/"
                  f"bv*{_NO_AV1}+ba[ext=m4a]/bv*{_NO_AV1}+ba/b{_NO_AV1}/"
                  "bv*+ba/b")


def _orden_video(altura):
    # "res" es el lado más corto: 1080 sirve igual para videos verticales (TikTok, Reels)
    return [f"res:{altura}"]


_FORMATO_AUDIO = "ba[ext=m4a]/ba/b"


def _tamano_video(info, altura):
    import yt_dlp
    dur = info.get("duration") or 0
    try:
        y = yt_dlp.YoutubeDL({"quiet": True, "no_warnings": True, "logger": _Silencio(),
                              "format_sort": _orden_video(altura)})
        copia = {"id": info.get("id"), "formats": [dict(f) for f in info.get("formats") or []]}
        y.sort_formats(copia)
        elegidos = y._select_formats(copia["formats"], y.build_format_selector(_FORMATO_VIDEO))
    except Exception:
        return 0
    if not elegidos:
        return 0
    total = 0
    for f in elegidos[0].get("requested_formats") or [elegidos[0]]:
        s = f.get("filesize") or f.get("filesize_approx")
        if not s and f.get("tbr") and dur:
            s = f["tbr"] * 125 * dur
        total += s or 0
    return int(total)


def _es_lista(info):
    return info.get("_type") in ("playlist", "multi_video")


def _entradas(info, url_original):
    urls, titulos = [], []
    musica = es_youtube_music(url_original)
    for e in info.get("entries") or []:
        if not e:
            continue
        u = e.get("url") or e.get("webpage_url") or ""
        if u and not u.startswith("http") and e.get("ie_key", "").startswith("Youtube"):
            u = "https://www.youtube.com/watch?v=" + u
        if musica and "youtube.com/watch" in u:
            u = u.replace("://www.youtube.com/", "://music.youtube.com/")
        if u:
            urls.append(u)
            titulos.append(e.get("title") or "")
    return urls, titulos


def _resolver(url, ydl, aviso=None):
    """
    Averigua qué hay detrás de un enlace. Devuelve:
      {"lista": True, "titulo", "urls", "titulos"}                       si es una lista
      {"lista": False, "info", "nombre", "etiquetas", "fuente"}          si es un solo archivo
    Se guarda en caché para no repetir el trabajo entre el menú y la descarga.
    """
    guardado = _cache_sacar(url)
    if guardado is not None:
        return guardado

    if spotify.es_spotify(url):
        tipo, _ = spotify.tipo_e_id(url)
        if tipo != "track":
            nombre, canciones = spotify.lista(url)
            datos = {"lista": True, "titulo": nombre,
                     "urls": [u for u, _ in canciones], "titulos": [t for _, t in canciones]}
            _cache_poner(url, datos)
            return datos
        if aviso:
            aviso.progreso(-1, "Buscando en YouTube Music…")
        c = spotify.cancion(url)
        yurl = spotify.buscar_en_youtube_music(ydl, c["titulo"], c["artistas"], c["duracion"])
        info = ydl.extract_info(yurl, download=False)
        artista = ", ".join(c["artistas"])
        nombre = f"{artista} - {c['titulo']}" if artista else c["titulo"]
        import yt_dlp
        nombre = yt_dlp.utils.sanitize_filename(nombre)[:150].strip() or "Canción"
        datos = {"lista": False, "info": info, "nombre": nombre, "fuente": "Spotify",
                 "etiquetas": {"title": c["titulo"], "artist": artista}}
        _cache_poner(url, datos)
        return datos

    info = ydl.extract_info(url, download=False)
    if _es_lista(info):
        urls, titulos = _entradas(info, url)
        datos = {"lista": True, "titulo": info.get("title") or "Lista", "urls": urls, "titulos": titulos}
    else:
        nombre, etiquetas = nombre_y_etiquetas(info, url)
        fuente = (info.get("extractor_key") or "").replace("Youtube", "YouTube").replace("Tab", "")
        if es_youtube_music(url):
            fuente = "YouTube Music"
        datos = {"lista": False, "info": info, "nombre": nombre, "etiquetas": etiquetas, "fuente": fuente}
    _cache_poner(url, datos)
    return datos


def analizar(texto):
    """Información para el menú de compartir: título, duración y peso de cada calidad."""
    import yt_dlp
    url = extraer_url(texto)
    if "://" not in url and not url.startswith("spotify:"):
        raise RuntimeError(mensaje_de_error("no se encontró un enlace"))
    logger = _Silencio()
    try:
        with yt_dlp.YoutubeDL(_base(logger)) as ydl:
            datos = _resolver(url, ydl)
        if datos["lista"]:
            return {"tipo": "lista", "url": url, "titulo": datos["titulo"],
                    "cantidad": len(datos["urls"]), "urls": datos["urls"], "titulos": datos["titulos"]}
        info = datos["info"]
        dur = int(info.get("duration") or 0)
        tam_audio = [int(dur * CALIDAD_AUDIO[c] * 125) for c in _ORDEN]
        hay_video = _tiene_video(info) and datos["fuente"] != "Spotify"
        tam_video = [_tamano_video(info, CALIDAD_VIDEO[c]) for c in _ORDEN] if hay_video else [0, 0, 0]
    except Exception as e:
        raise _error(e, logger) from None

    return {"tipo": "video", "url": url, "titulo": datos["nombre"], "sitio": datos["fuente"],
            "duracion": dur, "duracion_texto": _reloj(dur) if dur else "",
            "tam_audio": tam_audio, "tam_video": tam_video, "tiene_video": hay_video,
            "lista_url": _url_de_lista(url)}


def _codec_video(ruta):
    try:
        r = subprocess.run([_nativo("libffprobe.so"), "-v", "error", "-select_streams", "v:0",
                            "-show_entries", "stream=codec_name", "-of", "csv=p=0", ruta],
                           capture_output=True, text=True, timeout=30)
        return r.stdout.strip().lower()
    except Exception:
        return ""


# ---------------------------------------------------------------- ffmpeg
def _ejecutar_ffmpeg(args, duracion, aviso, texto):
    cmd = [_nativo("libffmpeg.so"), "-y", "-hide_banner", "-nostdin", "-loglevel", "error",
           *args[:-1], "-progress", "pipe:1", "-nostats", args[-1]]
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    ultimo = -1
    for linea in proc.stdout:
        if linea.startswith("out_time_us=") and duracion:
            try:
                pct = min(99, int(int(linea.split("=", 1)[1]) / 1e6 * 100 / duracion))
            except ValueError:
                continue
            if pct != ultimo:
                ultimo = pct
                aviso.progreso(pct, texto)
    error = proc.stderr.read()
    if proc.wait() != 0:
        raise RuntimeError(f"ffmpeg: {error.strip()[-300:]}")


def _metadatos(etiquetas):
    args = []
    for k, v in etiquetas.items():
        if v:
            args += ["-metadata", f"{k}={v}"]
    return args


def _a_mp3(origen, destino, kbps, ini, fin, etiquetas, duracion, aviso):
    args = []
    if ini:
        args += ["-ss", str(ini)]
    if fin:
        args += ["-to", str(fin)]
    args += ["-i", origen, "-vn", "-map", "0:a:0", "-map_metadata", "-1",
             "-c:a", "libmp3lame", "-b:a", f"{kbps}k", "-compression_level", "7",
             "-id3v2_version", "3", *_metadatos(etiquetas), destino]
    largo = (fin or duracion or 0) - (ini or 0)
    _ejecutar_ffmpeg(args, largo, aviso, "Convirtiendo a audio…")


def _a_mp4(origen, destino, ini, fin, etiquetas, duracion, aviso):
    args = []
    if ini:
        args += ["-ss", str(ini)]
    if fin:
        args += ["-to", str(fin)]
    args += ["-i", origen, "-map", "0:v:0?", "-map", "0:a:0?", "-c", "copy",
             "-avoid_negative_ts", "make_zero", "-movflags", "+faststart",
             "-map_metadata", "-1", *_metadatos(etiquetas), "-f", "mp4", destino]
    largo = (fin or duracion or 0) - (ini or 0)
    _ejecutar_ffmpeg(args, largo, aviso, "Recortando…" if (ini or fin) else "Preparando video…")


def _etiquetar_mp4(ruta, etiquetas):
    try:
        from mutagen.mp4 import MP4
        m = MP4(ruta)
        if etiquetas.get("title"):
            m["\xa9nam"] = [etiquetas["title"]]
        if etiquetas.get("artist"):
            m["\xa9ART"] = [etiquetas["artist"]]
        m.save()
    except Exception:
        pass


# ---------------------------------------------------------------- descarga
def _carpeta_trabajos():
    return os.path.join(motor._ESTADO["cache"], "trabajos")


def _limpiar_trabajos_viejos():
    base = _carpeta_trabajos()
    try:
        for n in os.listdir(base):
            ruta = os.path.join(base, n)
            if time.time() - os.path.getmtime(ruta) > 3 * 3600:
                shutil.rmtree(ruta, ignore_errors=True)
    except OSError:
        pass


def terminar(ruta):
    """Borra la carpeta temporal de una descarga ya guardada."""
    carpeta = os.path.dirname(str(ruta))
    if os.path.dirname(carpeta) == _carpeta_trabajos():
        shutil.rmtree(carpeta, ignore_errors=True)


# Si YouTube falla con sus clientes por defecto, se reintenta con otros
# (clientes de YouTube, ruta). Ruta None = archivo directo (lo normal),
# "hls" = por segmentos (otro sistema de YouTube), "18" = formato clásico 360p con audio.
_INTENTOS_YOUTUBE = (
    (("default", "-visionos"), None),   # recomendado por yt-dlp (visionos da 403 desde dic 2026)
    (("android", "web"), None),         # igual que el programa de la PC
    (None, "18"),                       # formato 18: 360p con audio, el último en caer con SABR
)
# Para AUDIO: YouTube rechaza a veces el pedido de "solo audio" (400/403) pero deja pasar
# el mismo audio cuando se pide junto con video. Así que primero se baja el video más
# liviano (144p) + el audio, igual que el modo Video, y de ahí se saca el MP3.
_INTENTOS_YOUTUBE_AUDIO = (
    (("default", "-visionos"), "via_video"),
    (("default", "-visionos"), None),   # solo audio, por si el anterior falla
    (None, "18"),
)
# Pausa entre intentos: muchos pedidos seguidos hacen que YouTube bloquee la conexión
_PAUSA_ENTRE_INTENTOS = 4
_NO_REINTENTAR = ("private", "unavailable", "not available in your country", "removed", "copyright",
                  "fragmento", "escribe el tiempo", "no space", "confirm your age", "members only",
                  "join this channel", "premiere", "live event will begin")


def _usa_youtube(url):
    return _es_youtube(url) or spotify.es_spotify(url)


def descargar(texto, tipo, calidad, desde, hasta, aviso):
    tipo = "video" if str(tipo).lower() == "video" else "audio"
    calidad = str(calidad).lower() if str(calidad).lower() in _ORDEN else "alta"
    url = extraer_url(texto)
    if "://" not in url and not url.startswith("spotify:"):
        raise RuntimeError(mensaje_de_error("no se encontró un enlace"))
    try:
        ini, fin = _segundos(desde), _segundos(hasta)
    except ValueError as e:
        raise RuntimeError(str(e)) from None
    if ini is not None and fin is not None and fin <= ini:
        raise RuntimeError("El final del fragmento tiene que ser después del inicio.")

    _limpiar_trabajos_viejos()
    if not _usa_youtube(url):
        intentos = ((None, None),)
    elif tipo == "audio":
        intentos = _INTENTOS_YOUTUBE_AUDIO
    else:
        intentos = _INTENTOS_YOUTUBE
    ultimo = None
    historial = []
    for n, (clientes, ruta) in enumerate(intentos):
        trabajo = os.path.join(_carpeta_trabajos(), uuid.uuid4().hex[:12])
        os.makedirs(trabajo, exist_ok=True)
        logger = _Silencio()
        try:
            return _intento(url, tipo, calidad, ini, fin, aviso, trabajo, logger, clientes, ruta)
        except Exception as e:
            shutil.rmtree(trabajo, ignore_errors=True)
            ultimo = _error(e, logger)
            texto_error = str(ultimo).lower()
            nombre_intento = ("+".join(clientes) if clientes else "defecto") + (f" ({ruta})" if ruta else "")
            linea = f"{n + 1}) {nombre_intento}{logger.formato}: {_detalle(str(ultimo).split('[detalle] ', 1)[-1])[:160]}"
            if logger.avisos:
                linea += "\n   ⚠ " + "\n   ⚠ ".join(logger.avisos)
            historial.append(linea)
            if n + 1 >= len(intentos) or any(x in texto_error for x in _NO_REINTENTAR):
                break
            # Antes de reintentar: olvidar el análisis guardado y la caché del reproductor de YouTube
            with _CACHE_LOCK:
                _CACHE.pop(url, None)
            if n == 0:
                shutil.rmtree(os.path.join(motor._ESTADO["files"], "cache-ytdlp"), ignore_errors=True)
            aviso.progreso(-1, f"Reintentando ({n + 2}/{len(intentos)})…")
            time.sleep(_PAUSA_ENTRE_INTENTOS)
    if _usa_youtube(url):
        historial.append(arreglos.resumen())
    if len(historial) > 1:
        amigable = str(ultimo).split("\n[detalle] ", 1)[0]
        if all(("403" in h or "400" in h or "missing a url" in h.lower() or "not available" in h)
               for h in historial if h[:1].isdigit()):
            amigable = ("YouTube está bloqueando las descargas desde esta conexión. "
                        "Prueba con datos móviles o espera unas horas.")
        raise RuntimeError(f"{amigable}\n[detalle] " + "\n".join(historial))
    raise ultimo


def _intento(url, tipo, calidad, ini, fin, aviso, trabajo, logger, clientes, ruta=None):
    import yt_dlp

    opciones = _base(logger, clientes)
    aviso.progreso(-1, "Buscando…")
    with yt_dlp.YoutubeDL(opciones) as ydl:
        datos = _resolver(url, ydl, aviso)
    if datos["lista"]:
        shutil.rmtree(trabajo, ignore_errors=True)
        return {"lista": datos["urls"], "titulos": datos["titulos"], "titulo": datos["titulo"]}

    info, nombre, etiquetas = datos["info"], datos["nombre"], dict(datos["etiquetas"])
    if tipo == "video" and (not _tiene_video(info) or datos["fuente"] == "Spotify"):
        tipo = "audio"  # SoundCloud, Spotify…: solo hay audio
    dur = info.get("duration") or 0
    if ini and dur and ini >= dur:
        raise RuntimeError("El inicio del fragmento es mayor que la duración.")
    if ini is not None or fin is not None:
        nombre += f" ({_reloj(ini or 0)}-{_reloj(fin or dur)})".replace(":", ".")

    def al_descargar(d):
        fi = d.get("info_dict") or {}
        if fi.get("format_id") and f"[{fi['format_id']}]" not in logger.formato:
            logger.formato += f" [{fi['format_id']}]"
        if d.get("status") == "downloading":
            total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
            hecho = d.get("downloaded_bytes") or 0
            pct = int(hecho * 100 / total) if total else -1
            parte = ""
            if tipo == "video":
                fi = d.get("info_dict") or {}
                if fi.get("vcodec") == "none":
                    parte = " audio"
                elif fi.get("acodec") == "none":
                    parte = " video"
            aviso.progreso(pct, f"Descargando{parte}…")

    def al_procesar(d):
        if d.get("status") == "started" and d.get("postprocessor") == "Merger":
            aviso.progreso(-1, "Uniendo video y audio…")

    opciones.update({
        "outtmpl": os.path.join(trabajo, "descarga.%(ext)s"),
        "paths": {"temp": trabajo},
        "progress_hooks": [al_descargar],
        "postprocessor_hooks": [al_procesar],
    })
    if ruta == "via_video" and tipo == "audio":
        # Igual que el modo Video pero con el video más liviano: el MP3 sale del audio
        opciones["format"] = _FORMATO_VIDEO
        opciones["format_sort"] = _orden_video(144)
        opciones["merge_output_format"] = "mp4"
    elif ruta == "18":
        opciones["format"] = "18/b[protocol=https]/b"
    elif ruta == "hls":
        opciones["format"] = ("ba[protocol^=m3u8]/b[protocol^=m3u8]" if tipo == "audio"
                              else "b[protocol^=m3u8]/bv*[protocol^=m3u8]+ba[protocol^=m3u8]")
        opciones["hls_prefer_native"] = True
        if tipo == "video":
            opciones["format_sort"] = _orden_video(CALIDAD_VIDEO[calidad])
    elif tipo == "audio":
        opciones["format"] = _FORMATO_AUDIO
    else:
        opciones["format"] = _FORMATO_VIDEO
        opciones["format_sort"] = _orden_video(CALIDAD_VIDEO[calidad])
    if tipo == "video":
        opciones["merge_output_format"] = "mp4"

    aviso.progreso(0, "Descargando…")
    with yt_dlp.YoutubeDL(opciones) as ydl:
        ydl.process_ie_result(dict(info), download=True)

    bajados = [os.path.join(trabajo, f) for f in os.listdir(trabajo)
               if f.startswith("descarga.") and not f.endswith((".part", ".ytdl", ".tmp", ".temp"))]
    if not bajados:
        raise RuntimeError("no se descargó ningún archivo")
    origen = max(bajados, key=os.path.getsize)

    if tipo == "audio":
        destino = os.path.join(trabajo, nombre + ".mp3")
        _a_mp3(origen, destino, CALIDAD_AUDIO[calidad], ini, fin, etiquetas, dur, aviso)
        os.remove(origen)
    else:
        destino = os.path.join(trabajo, nombre + ".mp4")
        if ini is not None or fin is not None or not origen.endswith(".mp4"):
            _a_mp4(origen, destino, ini, fin, etiquetas, dur, aviso)
            os.remove(origen)
        else:
            os.rename(origen, destino)
            _etiquetar_mp4(destino, etiquetas)

    nota = ""
    if tipo == "video" and _codec_video(destino) in ("av1", "libdav1d"):
        nota = "Este video solo existe en formato AV1; algunos celulares no lo reproducen."

    aviso.progreso(100, "Listo")
    return {"ruta": destino, "nombre": os.path.basename(destino),
            "ext": destino.rsplit(".", 1)[-1], "nota": nota}
