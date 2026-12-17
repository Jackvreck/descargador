"""
Motor de descarga de la app (se ejecuta con Chaquopy dentro de Android).

Java llama a:
    iniciar(files_dir, cache_dir, native_dir, zip_incluido)
    actualizar_motor()                      -> str (mensaje)
    descargar(texto_o_url, modo, aviso)     -> dict {ruta, nombre, ext}
donde `aviso` es un objeto Java con el método progreso(int pct, String texto).
"""
import os
import re
import shutil
import ssl
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile

_ESTADO = {}
_URL_YTDLP = "https://github.com/yt-dlp/yt-dlp/releases/download/{}/yt-dlp"
_URL_ULTIMA = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
_URL_API = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"


# ---------------------------------------------------------------- utilidades
def _version_tupla(v):
    return tuple(int(x) for x in re.findall(r"\d+", v or "0"))


def _version_en_zip(ruta_zip):
    with zipfile.ZipFile(ruta_zip) as z:
        texto = z.read("yt_dlp/version.py").decode("utf-8", "replace")
    m = re.search(r"__version__\s*=\s*['\"]([^'\"]+)", texto)
    return m.group(1) if m else "0"


def _abrir(url, timeout):
    pedido = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (Android) Descargador"})
    return urllib.request.urlopen(pedido, timeout=timeout, context=_contexto_ssl())


def _contexto_ssl():
    try:
        import certifi
        return ssl.create_default_context(cafile=certifi.where())
    except Exception:
        return ssl.create_default_context()


def _carpeta_motor():
    return os.path.join(_ESTADO["files"], "ytdlp")


def _leer_actual():
    try:
        with open(os.path.join(_carpeta_motor(), "actual.txt")) as f:
            return f.read().strip()
    except OSError:
        return ""


def _instalar_zip(ruta_zip):
    """Extrae un yt-dlp (zipapp) a ytdlp/<versión>/ y lo marca como actual."""
    version = _version_en_zip(ruta_zip)
    base = _carpeta_motor()
    destino = os.path.join(base, version)
    if not os.path.isfile(os.path.join(destino, "yt_dlp", "__init__.py")):
        temporal = destino + ".tmp"
        shutil.rmtree(temporal, ignore_errors=True)
        with zipfile.ZipFile(ruta_zip) as z:
            miembros = [n for n in z.namelist()
                        if n.startswith(("yt_dlp/", "yt_dlp_ejs/"))]
            z.extractall(temporal, miembros)
        shutil.rmtree(destino, ignore_errors=True)
        os.rename(temporal, destino)
    with open(os.path.join(base, "actual.txt"), "w") as f:
        f.write(version)
    return version


def _limpiar_versiones_viejas(conservar):
    base = _carpeta_motor()
    for nombre in os.listdir(base):
        ruta = os.path.join(base, nombre)
        if os.path.isdir(ruta) and nombre not in conservar:
            shutil.rmtree(ruta, ignore_errors=True)


# ---------------------------------------------------------------- arranque
def iniciar(files_dir, cache_dir, native_dir, zip_incluido):
    """Prepara rutas y deja yt-dlp listo para importarse."""
    _ESTADO.update(files=files_dir, cache=cache_dir, native=native_dir)
    os.makedirs(_carpeta_motor(), exist_ok=True)

    # Carpetas temporales y de caché dentro de la app
    tmp = os.path.join(cache_dir, "tmp")
    os.makedirs(tmp, exist_ok=True)
    os.environ["TMPDIR"] = tmp
    tempfile.tempdir = tmp
    os.environ.setdefault("HOME", files_dir)

    # Usar el yt-dlp incluido en la app si no hay uno más nuevo instalado
    actual = _leer_actual()
    carpeta_actual = os.path.join(_carpeta_motor(), actual)
    incluido = _version_en_zip(zip_incluido)
    if (not actual or not os.path.isdir(carpeta_actual)
            or _version_tupla(incluido) > _version_tupla(actual)):
        actual = _instalar_zip(zip_incluido)

    ruta = os.path.join(_carpeta_motor(), actual)
    if "yt_dlp" not in sys.modules and ruta not in sys.path:
        sys.path.insert(0, ruta)
        _ESTADO["en_uso"] = actual
    return actual


class _SinRedireccion(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def _ultima_version():
    """Número de la última versión de yt-dlp publicada en GitHub."""
    cabeceras = {"User-Agent": "Mozilla/5.0 (Android) Descargador"}
    # 1) El enlace "latest/download" redirige a ".../download/<versión>/yt-dlp"
    try:
        abridor = urllib.request.build_opener(
            _SinRedireccion, urllib.request.HTTPSHandler(context=_contexto_ssl()))
        pedido = urllib.request.Request(_URL_ULTIMA, headers=cabeceras, method="HEAD")
        try:
            abridor.open(pedido, timeout=20)
        except urllib.error.HTTPError as e:
            destino = e.headers.get("Location", "")
            m = re.search(r"/download/([0-9][0-9.]+)/", destino)
            if m:
                return m.group(1)
    except Exception:
        pass
    # 2) Si falla, la API de GitHub
    import json
    with _abrir(_URL_API, 20) as r:
        etiqueta = json.load(r).get("tag_name", "")
    if not re.fullmatch(r"[0-9][0-9.]+", etiqueta):
        raise RuntimeError("No se pudo saber la última versión")
    return etiqueta


def version_motor():
    try:
        import yt_dlp.version
        return yt_dlp.version.__version__
    except Exception:
        return _leer_actual() or "?"


def actualizar_motor(forzar=False):
    """Busca una versión nueva de yt-dlp (como mucho una vez al día)."""
    marca = os.path.join(_carpeta_motor(), "ultima_revision.txt")
    ahora = time.time()
    if not forzar:
        try:
            if ahora - os.path.getmtime(marca) < 24 * 3600:
                return "revisado hoy"
        except OSError:
            pass

    ultima = _ultima_version()
    with open(marca, "w") as f:
        f.write(ultima)

    actual = _leer_actual()
    if _version_tupla(ultima) <= _version_tupla(actual):
        return f"ya tienes la última ({actual})"

    temporal = os.path.join(_ESTADO["cache"], "yt-dlp-nuevo.zip")
    with _abrir(_URL_YTDLP.format(ultima), 120) as r, open(temporal, "wb") as f:
        shutil.copyfileobj(r, f)
    try:
        nueva = _instalar_zip(temporal)
    finally:
        os.remove(temporal)

    # Si yt-dlp aún no se cargó, usar la versión nueva desde ya
    if "yt_dlp" not in sys.modules:
        vieja = os.path.join(_carpeta_motor(), _ESTADO.get("en_uso", ""))
        if vieja in sys.path:
            sys.path.remove(vieja)
        sys.path.insert(0, os.path.join(_carpeta_motor(), nueva))
        _ESTADO["en_uso"] = nueva
    # No borrar la versión que ya está cargada en memoria
    _limpiar_versiones_viejas({nueva, _ESTADO.get("en_uso", "")})
    return f"actualizado a {nueva}"


# ---------------------------------------------------------------- nombres
def extraer_url(texto):
    """Saca el enlace de un texto compartido (YouTube a veces añade texto)."""
    texto = (texto or "").strip()
    enlaces = re.findall(r"https?://\S+", texto)
    for e in enlaces:
        if "youtu" in e:
            return e
    if enlaces:
        return enlaces[0]
    if re.match(r"^(www\.|m\.|music\.)?youtu", texto):
        return "https://" + texto
    return texto


def es_youtube_music(url):
    from urllib.parse import urlparse
    if "://" not in url:
        url = "https://" + url
    return (urlparse(url).hostname or "").lower() == "music.youtube.com"


def _limpiar_artista(nombre):
    for basura in (" - Topic", "VEVO", "Vevo", " Official", " Oficial"):
        nombre = nombre.replace(basura, "")
    return nombre.strip()


def _solo_letras(texto):
    return "".join(c for c in texto.casefold() if c.isalnum())


def nombre_del_archivo(info, con_artista):
    """YouTube normal: el título. YouTube Music: 'Artista - Canción'."""
    import yt_dlp
    if not con_artista:
        nombre = (info.get("title") or "Descarga").strip()
    else:
        titulo = (info.get("track") or info.get("title") or "Canción").strip()
        artistas = (info.get("artists") or info.get("creators")
                    or [info.get("artist") or info.get("creator") or ""])
        artistas = [a.strip() for a in artistas if a and a.strip()]
        if artistas:
            artista = ", ".join(artistas)
        else:
            artista = _limpiar_artista(info.get("uploader") or info.get("channel") or "")
        principal = artistas[0] if artistas else artista
        if artista and not (_solo_letras(principal)
                            and _solo_letras(principal) in _solo_letras(titulo)):
            nombre = f"{artista} - {titulo}"
        else:
            nombre = titulo
    nombre = yt_dlp.utils.sanitize_filename(nombre) or "Descarga"
    return nombre[:150]


# ---------------------------------------------------------------- errores
def mensaje_de_error(error):
    t = str(error).lower()
    if "unsupported url" in t or "is not a valid url" in t or "no se encontró un enlace" in t:
        return "Ese enlace no es válido. Copia el enlace de un video de YouTube."
    if "private" in t:
        return "Ese video es privado."
    if "sign in" in t or "age" in t and "restrict" in t or "confirm your age" in t:
        return "YouTube pide iniciar sesión para ese video (restricción de edad)."
    if "unavailable" in t or "not available" in t:
        return "Ese video no está disponible."
    if ("network" in t or "connection" in t or "timed out" in t
            or "getaddrinfo" in t or "unreachable" in t):
        return "No hay conexión a internet o es muy lenta."
    if "ffmpeg" in t or "ffprobe" in t:
        return "Falló la conversión del archivo."
    if "no space" in t:
        return "No queda espacio en el celular."
    return "No se pudo descargar. Prueba otra vez o con otro enlace."


class _Silencio:
    def __init__(self):
        self.ultimo_error = ""

    def debug(self, msg): pass
    def info(self, msg): pass
    def warning(self, msg): pass

    def error(self, msg):
        self.ultimo_error = msg


# ---------------------------------------------------------------- descarga
_FORMATO_MP4 = (
    "bv*[vcodec^=avc1][height<=1080]+ba[ext=m4a]/"
    "bv*[ext=mp4][height<=1080]+ba[ext=m4a]/"
    "b[ext=mp4][height<=1080]/"
    "bv*[height<=1080]+ba/b"
)

_PASOS = {
    "ExtractAudio": "Convirtiendo a MP3…",
    "Merger": "Uniendo video y audio…",
    "Metadata": "Guardando datos…",
    "FFmpegMetadata": "Guardando datos…",
}


def _opciones(modo, aviso, logger):
    nat = _ESTADO["native"]

    def al_descargar(d):
        if d.get("status") == "downloading":
            total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
            hecho = d.get("downloaded_bytes") or 0
            pct = int(hecho * 100 / total) if total else -1
            parte = ""
            if modo == "mp4":
                es_video = (d.get("info_dict") or {}).get("vcodec") not in (None, "none")
                parte = " video" if es_video else " audio"
            aviso.progreso(pct, f"Descargando{parte}…")
        elif d.get("status") == "finished":
            aviso.progreso(100, "Descarga terminada")

    def al_procesar(d):
        if d.get("status") == "started":
            texto = _PASOS.get(d.get("postprocessor"), "Procesando…")
            aviso.progreso(-1, texto)

    opciones = {
        "noplaylist": True,
        "quiet": True,
        "no_warnings": True,
        "noprogress": True,
        "logger": logger,
        "progress_hooks": [al_descargar],
        "postprocessor_hooks": [al_procesar],
        "ffmpeg_location": os.path.join(nat, "libffmpeg.so"),
        "js_runtimes": {"quickjs": {"path": os.path.join(nat, "libqjs.so")}},
        "cachedir": os.path.join(_ESTADO["files"], "cache-ytdlp"),
        "socket_timeout": 30,
        "retries": 5,
        "fragment_retries": 5,
        "overwrites": True,
    }
    if modo == "mp3":
        opciones["format"] = "bestaudio/best"
        opciones["postprocessors"] = [
            {"key": "FFmpegExtractAudio", "preferredcodec": "mp3", "preferredquality": "192"},
            {"key": "FFmpegMetadata", "add_metadata": True},
        ]
    else:
        opciones["format"] = _FORMATO_MP4
        opciones["merge_output_format"] = "mp4"
        opciones["postprocessors"] = [
            {"key": "FFmpegMetadata", "add_metadata": True},
        ]
    return opciones


def descargar(texto, modo, aviso):
    """Descarga y devuelve {'ruta': archivo temporal, 'nombre': ..., 'ext': ...}."""
    import yt_dlp

    modo = "mp4" if str(modo).lower() == "mp4" else "mp3"
    url = extraer_url(texto)
    if not url.startswith("http"):
        raise ValueError(mensaje_de_error("no se encontró un enlace"))

    salida = os.path.join(_ESTADO["cache"], "descargas")
    shutil.rmtree(salida, ignore_errors=True)
    os.makedirs(salida, exist_ok=True)

    logger = _Silencio()
    opciones = _opciones(modo, aviso, logger)
    try:
        aviso.progreso(-1, "Buscando…")
        with yt_dlp.YoutubeDL(opciones) as ydl:
            info = ydl.extract_info(url, download=False)
            if info.get("_type") == "playlist" and info.get("entries"):
                info = next(e for e in info["entries"] if e)
        nombre = nombre_del_archivo(info, es_youtube_music(url))

        opciones["outtmpl"] = os.path.join(salida, nombre.replace("%", "%%") + ".%(ext)s")
        opciones["paths"] = {"temp": salida}
        aviso.progreso(0, "Descargando…")
        with yt_dlp.YoutubeDL(opciones) as ydl:
            ydl.process_ie_result(info, download=True)
    except Exception as e:
        raise RuntimeError(mensaje_de_error(f"{e} {logger.ultimo_error}")) from None

    # Buscar el archivo final
    candidatos = [os.path.join(salida, f) for f in os.listdir(salida)
                  if f.lower().endswith("." + modo)]
    if not candidatos:
        candidatos = [os.path.join(salida, f) for f in os.listdir(salida)
                      if not f.endswith((".part", ".ytdl", ".tmp"))]
    if not candidatos:
        raise RuntimeError("No se pudo descargar. Prueba otra vez o con otro enlace.")
    ruta = max(candidatos, key=os.path.getsize)
    ext = ruta.rsplit(".", 1)[-1].lower()
    return {"ruta": ruta, "nombre": os.path.basename(ruta), "ext": ext,
            "titulo": info.get("title") or nombre}
