"""
Prepara y actualiza yt-dlp dentro de la app (Chaquopy).

Java llama a:
    iniciar(files_dir, cache_dir, native_dir, zip_incluido)
    actualizar_motor(forzar=False) -> str
    version_motor() -> str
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
_URL_YTDLP = "https://github.com/yt-dlp/yt-dlp-nightly-builds/releases/download/{}/yt-dlp"
_URL_ULTIMA = "https://github.com/yt-dlp/yt-dlp-nightly-builds/releases/latest/download/yt-dlp"
_URL_API = "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest"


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
    sys.dont_write_bytecode = False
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
