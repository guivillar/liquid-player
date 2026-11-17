#!/bin/bash
# Compila o FFmpeg (release/6.0, recomendado pelo Media3 1.11.1) apenas com os decodificadores
# ALAC e AAC, como bibliotecas estáticas para:
#   - armeabi-v7a  (central multimídia, ARM32)
#   - x86_64       (somente para testes no emulador do Mac)
# Baseado em androidx/media libraries/decoder_ffmpeg/src/main/jni/build_ffmpeg.sh (Apache 2.0).
#
# Uso: tools/compilar-ffmpeg.sh            (usa ~/Library/Android/sdk/ndk/27.3.13750724)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${NDK_PATH:-$HOME/Library/Android/sdk/ndk/27.3.13750724}"
HOST="darwin-x86_64"
API=21
SRC="$ROOT/third_party/ffmpeg"
JNI="$ROOT/decoder-ffmpeg/src/main/jni"
TC="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
JOBS="$(sysctl -n hw.ncpu)"

if [ ! -d "$SRC" ]; then
  git clone --depth 1 --branch release/6.0 https://git.ffmpeg.org/ffmpeg.git "$SRC"
fi
[ -x "$TC/armv7a-linux-androideabi${API}-clang" ] || { echo "NDK não encontrado em $NDK"; exit 1; }

COMMON="--target-os=android --enable-static --disable-shared --disable-doc --disable-programs
  --disable-everything --disable-avdevice --disable-avformat --disable-swscale --disable-postproc
  --disable-avfilter --disable-symver --enable-swresample --extra-ldexeflags=-pie
  --disable-v4l2-m2m --disable-vulkan --disable-network --disable-autodetect
  --enable-decoder=alac --enable-decoder=aac"

cd "$SRC"
build() { # $1=abi  restantes=opções do configure
  local abi="$1"; shift
  echo "== FFmpeg $abi"
  ./configure --libdir="android-libs/$abi" \
    --nm="$TC/llvm-nm" --ar="$TC/llvm-ar" --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip" \
    "$@" $COMMON > "android-configure-$abi.log"
  make -j"$JOBS" > "android-make-$abi.log" 2>&1
  make install-libs > /dev/null
  make clean > /dev/null
}
build armeabi-v7a --arch=arm --cpu=armv7-a \
  --cross-prefix="$TC/armv7a-linux-androideabi${API}-" \
  --extra-cflags="-march=armv7-a -mfloat-abi=softfp" --extra-ldflags="-Wl,--fix-cortex-a8"
build x86_64 --arch=x86_64 --cpu=x86-64 \
  --cross-prefix="$TC/x86_64-linux-android${API}-" --disable-asm

# O CMakeLists do módulo procura o código e as bibliotecas em jni/ffmpeg.
ln -sfn "$SRC" "$JNI/ffmpeg"
ls -la "$SRC"/android-libs/*/
echo "FFmpeg pronto: $(git -C "$SRC" describe --tags --always)"
