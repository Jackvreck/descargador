#!/usr/bin/env bash
# Compila para Android (arm64) los programas que usa la app:
#   libqjs.so     -> QuickJS-ng (motor JavaScript que yt-dlp necesita para YouTube)
#   libffmpeg.so  -> FFmpeg con LAME (convertir a MP3 y unir video+audio)
#   libffprobe.so -> FFprobe
# Se nombran "lib*.so" para que Android los instale en una carpeta ejecutable.
set -euo pipefail

RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
[ -d "$NDK" ] || { echo "No se encontró el NDK de Android"; exit 1; }
echo "NDK: $NDK"

API=24
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
export CC="$TC/bin/aarch64-linux-android$API-clang"
export CXX="$TC/bin/aarch64-linux-android$API-clang++"
export AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" NM="$TC/bin/llvm-nm" STRIP="$TC/bin/llvm-strip"
LDF="-Wl,-z,max-page-size=16384"

SALIDA="$RAIZ/native/out"
TRABAJO="/tmp/nativos"
PREFIJO="$TRABAJO/prefijo"
JOBS="$(nproc)"
rm -rf "$SALIDA" "$TRABAJO"
mkdir -p "$SALIDA" "$TRABAJO" "$PREFIJO"

# ------------------------------------------------------------ QuickJS-ng
echo "::group::QuickJS-ng"
git clone -q --depth 1 -b v0.18.0 https://github.com/quickjs-ng/quickjs "$TRABAJO/qjs"
cmake -S "$TRABAJO/qjs" -B "$TRABAJO/qjs/b" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$API \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_EXE_LINKER_FLAGS="$LDF"
cmake --build "$TRABAJO/qjs/b" --target qjs_exe -j"$JOBS"
cp "$TRABAJO/qjs/b/qjs" "$SALIDA/libqjs.so"
echo "::endgroup::"

# ------------------------------------------------------------ LAME
echo "::group::LAME"
cd "$TRABAJO"
curl -fsSL --retry 3 -o lame.tgz https://deb.debian.org/debian/pool/main/l/lame/lame_3.100.orig.tar.gz \
  || curl -fsSL --retry 3 -o lame.tgz https://downloads.sourceforge.net/project/lame/lame/3.100/lame-3.100.tar.gz
tar xzf lame.tgz
cd lame-3.100
CFLAGS="-O2 -fPIC" ./configure --host=aarch64-linux-android --prefix="$PREFIJO" \
  --enable-static --disable-shared --disable-frontend --disable-gtktest --disable-decoder
make -j"$JOBS"
make install
echo "::endgroup::"

# ------------------------------------------------------------ FFmpeg
echo "::group::FFmpeg"
git clone -q --depth 1 -b n7.1.1 https://github.com/FFmpeg/FFmpeg "$TRABAJO/ffmpeg"
cd "$TRABAJO/ffmpeg"
source "$RAIZ/native/ffmpeg_flags.sh"
./configure --prefix="$PREFIJO" \
  --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile \
  --cc="$CC" --cxx="$CXX" --ar="$AR" --nm="$NM" --ranlib="$RANLIB" --strip="$STRIP" \
  --pkg-config=false \
  --extra-cflags="-I$PREFIJO/include -O2 -fPIC" \
  --extra-ldflags="-L$PREFIJO/lib $LDF" \
  --enable-static --disable-shared --enable-pic \
  "${FFMPEG_COMPONENTS[@]}" || { tail -40 ffbuild/config.log; exit 1; }
make -j"$JOBS"
cp ffmpeg "$SALIDA/libffmpeg.so"
cp ffprobe "$SALIDA/libffprobe.so"
echo "::endgroup::"

"$STRIP" "$SALIDA"/*.so
ls -la "$SALIDA"
file "$SALIDA"/* || true
