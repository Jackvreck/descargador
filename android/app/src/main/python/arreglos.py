"""
Ajustes a yt-dlp para que QuickJS funcione bien dentro de Android.

yt-dlp (2026.12) es muy estricto con QuickJS:
  1. Para detectarlo exige que "QuickJS-ng version X" sea lo PRIMERO que imprime `qjs --help`.
  2. Al resolver los retos de YouTube, cualquier texto en stderr cuenta como error.
En Android el sistema a veces añade avisos (por ejemplo del "linker") y entonces yt-dlp
cree que no hay JavaScript: YouTube solo ofrece clientes sin JS, que ahora devuelven 403/400.
Aquí se hacen ambas comprobaciones tolerantes, y se guarda lo que pase para el diagnóstico.
"""
import re
import subprocess
import threading

_HECHO = False
_LOCK = threading.Lock()
ESTADO = {"deteccion": "", "ultimo_reto": "", "avisos_stderr": ""}


def _sin_avisos_linker(texto):
    return "\n".join(l for l in (texto or "").splitlines()
                     if not re.match(r"^\s*(WARNING|warning)?:?\s*linker", l)).strip()


def aplicar():
    global _HECHO
    with _LOCK:
        if _HECHO:
            return
        _HECHO = True

    from yt_dlp.utils import _jsruntime as jr
    from yt_dlp.utils._utils import version_tuple

    def _info(self):
        path = jr._determine_runtime_path(self._path, "qjs")
        try:
            r = subprocess.run([path, "--help"], stdin=subprocess.DEVNULL,
                               capture_output=True, text=True, timeout=30)
        except Exception as e:
            ESTADO["deteccion"] = f"no se pudo ejecutar: {e}"
            return None
        salida = f"{r.stdout}\n{r.stderr}"
        m = re.search(r"QuickJS(-ng)?\s+version\s+(\S+)", salida)
        if not m:
            ESTADO["deteccion"] = f"sin versión (código {r.returncode}): {salida.strip()[:200]}"
            return None
        version = m.group(2)
        vt = version_tuple(version, lenient=True)
        nombre = "quickjs-ng" if m.group(1) else "quickjs"
        ESTADO["deteccion"] = f"{nombre} {version}"
        return jr.JsRuntimeInfo(name=nombre, path=path, version=version, version_tuple=vt,
                                supported=vt > (0,))

    jr.QuickJsRuntime._info = _info

    try:
        import pathlib
        import tempfile
        from yt_dlp.extractor.youtube.jsc._builtin import quickjs as q
        from yt_dlp.extractor.youtube.jsc.provider import JsChallengeProviderError
    except Exception as e:
        ESTADO["ultimo_reto"] = f"no se pudo cargar el proveedor QuickJS: {e}"
        return

    def _run_js_runtime(self, stdin, /):
        archivo = tempfile.NamedTemporaryFile(mode="w", suffix=".js", delete=False, encoding="utf-8")
        try:
            archivo.write(stdin)
            archivo.close()
            r = subprocess.run([self.runtime_info.path, "--script", archivo.name],
                               stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=180)
        except subprocess.TimeoutExpired:
            ESTADO["ultimo_reto"] = "QuickJS tardó más de 3 minutos"
            raise JsChallengeProviderError("QuickJS tardó demasiado")
        finally:
            pathlib.Path(archivo.name).unlink(missing_ok=True)

        errores = _sin_avisos_linker(r.stderr)
        if r.stderr.strip():
            ESTADO["avisos_stderr"] = r.stderr.strip()[:200]
        if r.returncode or (errores and not r.stdout.strip()):
            ESTADO["ultimo_reto"] = f"falló (código {r.returncode}): {errores[:200]}"
            raise JsChallengeProviderError(
                f"Error running QuickJS process (returncode: {r.returncode}): {errores[:300]}")
        ESTADO["ultimo_reto"] = "resuelto"
        return r.stdout

    q.QuickJSJCP._run_js_runtime = _run_js_runtime


def resumen():
    partes = [f"JS: {ESTADO['deteccion'] or 'sin revisar'}"]
    if ESTADO["ultimo_reto"]:
        partes.append(f"reto: {ESTADO['ultimo_reto']}")
    if ESTADO["avisos_stderr"]:
        partes.append(f"stderr: {ESTADO['avisos_stderr']}")
    return " · ".join(partes)
