#!/bin/bash
# Builds the nine game engines (libretro cores) for arm64-v8a and armeabi-v7a and puts them in
# app/src/main/jniLibs/<abi>/libcore_<name>.so.
#
#   ANDROID_NDK_HOME=/path/to/ndk/30.0.16248370 tools/build_engines.sh
#
# Needs git, cmake and ninja. Sources are cloned into engines-src/ at the exact revisions below.
set -u
cd "$(dirname "$0")/.."
ROOT=$PWD
NDK=${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the NDK folder (30.0.16248370)}
SRC=$ROOT/engines-src
OUT=$ROOT/app/src/main/jniLibs
LOG=$SRC/logs
J=${JOBS:-4}
STRIP=$NDK/toolchains/llvm/prebuilt/$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)/bin/llvm-strip
mkdir -p "$SRC" "$LOG" "$OUT/arm64-v8a" "$OUT/armeabi-v7a"

get() { # dir url revision
  [ -d "$SRC/$1/.git" ] && return
  git clone --recursive "$2" "$SRC/$1" && git -C "$SRC/$1" checkout -q "$3" && git -C "$SRC/$1" submodule update --init --recursive
}
get libretro-fceumm         https://github.com/libretro/libretro-fceumm             fb919fb6fa881aaa6279b765d480220579e5c606
get snes9x                  https://github.com/libretro/snes9x                      af870e0e46e02c64818d02db221040cc06d4aafc
get Genesis-Plus-GX         https://github.com/libretro/Genesis-Plus-GX             51348f65738b0c75f4b8b4488fbc67645e3769af
get mgba                    https://github.com/libretro/mgba                        0756cfb071bf1031b60777cfa02efa360a015c32
get pcsx_rearmed            https://github.com/libretro/pcsx_rearmed                e18c57469424764a191275868fa292da5899cb42
get fuse-libretro           https://github.com/libretro/fuse-libretro               17dc5532aa29448a764a922a1b99f57d5e308dde
get libretro-uae            https://github.com/libretro/libretro-uae                cf9ae8b26fdb9a8c81f49cb4cc2345df9e758c53
get mupen64plus-libretro-nx https://github.com/libretro/mupen64plus-libretro-nx     8623e490a8773fcb6c10f424cebbdb0ac44e88ea
get ppsspp                  https://github.com/hrydgard/ppsspp                      fa50bb1976065c4f8b1b47af227d367fe9771555

# Our own fixes to an engine: tools/patches/<folder>-<what>.patch, put in once.
for f in tools/patches/*.patch; do
  d=; for x in "$SRC"/*/; do x=$(basename "$x"); case "$(basename "$f")" in "$x"-*) d=$SRC/$x;; esac; done; [ -n "$d" ] || continue
  git -C "$d" apply --reverse --check "$ROOT/$f" 2>/dev/null || git -C "$d" apply "$ROOT/$f" || { echo "$f doesn't fit"; exit 1; }
done

# Source file names that engines keep for their error messages carry the build folder: swap it for a
# neutral one of the same length, so the libraries don't name the machine they were built on.
scrub() { python3 - "$1" "$SRC" <<'PY'
import sys
f, src = sys.argv[1], sys.argv[2].rstrip('/') + '/'
neutral = ('/src/' + 'x' * len(src))[:len(src) - 1] + '/'
d = open(f, 'rb').read(); open(f, 'wb').write(d.replace(src.encode(), neutral.encode()))
PY
}

put() { cp "$1" "$OUT/$2/libcore_$3.so" && "$STRIP" "$OUT/$2/libcore_$3.so" && scrub "$OUT/$2/libcore_$3.so" && echo "   ok"; }

ndk() { # name dir(parent of jni) extra-args...
  local name=$1 dir=$2; shift 2
  for abi in arm64-v8a armeabi-v7a; do
    echo "[$(date +%T)] $name $abi"
    ( cd "$SRC/$dir/jni" && rm -rf ../obj ../libs && "$NDK/ndk-build" -j$J APP_ABI=$abi APP_PLATFORM=android-28 "$@" ) > "$LOG/$name-$abi.log" 2>&1
    local so=$(find "$SRC/$dir/libs/$abi" "$SRC/$dir/../libs/$abi" -name '*.so' 2>/dev/null | head -1)
    if [ -n "$so" ]; then put "$so" $abi $name; else echo "   FAILED (see $LOG/$name-$abi.log)"; fi
  done
}

ndk fceumm libretro-fceumm
ndk snes9x snes9x/libretro
ndk gpgx   Genesis-Plus-GX/libretro
ndk pcsx   pcsx_rearmed
ndk fuse   fuse-libretro/build
ndk puae   libretro-uae

for abi in arm64-v8a armeabi-v7a; do
  echo "[$(date +%T)] mgba $abi"
  B=$SRC/mgba/build-$abi; rm -rf "$B"
  ( cmake -S "$SRC/mgba" -B "$B" -G Ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
      -DANDROID_ABI=$abi -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release \
      -DBUILD_LIBRETRO=ON -DBUILD_SHARED=OFF -DBUILD_STATIC=OFF -DBUILD_QT=OFF -DBUILD_SDL=OFF -DBUILD_GL=OFF -DBUILD_GLES2=OFF -DBUILD_GLES3=OFF \
      -DUSE_FFMPEG=OFF -DUSE_ZLIB=ON -DUSE_PNG=OFF -DUSE_LIBZIP=OFF -DUSE_MINIZIP=OFF -DUSE_SQLITE3=OFF -DUSE_ELF=OFF -DUSE_LUA=OFF -DUSE_EDITLINE=OFF \
      -DUSE_DISCORD_RPC=OFF -DUSE_EPOXY=OFF -DENABLE_SCRIPTING=OFF -DSKIP_LIBRARY=ON \
    && cmake --build "$B" -j$J --target mgba_libretro ) > "$LOG/mgba-$abi.log" 2>&1
  so=$(find "$B" -name 'mgba_libretro*.so' | head -1)
  if [ -n "$so" ]; then put "$so" $abi mgba; else echo "   FAILED (see $LOG/mgba-$abi.log)"; fi
done

ndk mupen  mupen64plus-libretro-nx/libretro GLES3=1 HAVE_PARALLEL_RDP=0 HAVE_PARALLEL_RSP=0 HAVE_THR_AL=0
ndk ppsspp ppsspp/libretro "APP_CPPFLAGS=-frtti -fexceptions" "APP_CFLAGS=-DPNG_ARM_NEON_OPT=0"

# The PSP engine's own data files (fonts, firmware stand-ins, compatibility lists), unpacked on first PSP game.
echo "[$(date +%T)] PSP engine data"
( cd "$SRC/ppsspp/assets" && rm -f "$ROOT/app/src/main/assets/engines/ppsspp.dat" && mkdir -p "$ROOT/app/src/main/assets/engines" && \
  zip -qr -9 "$ROOT/app/src/main/assets/engines/ppsspp.dat" flash0 compat.ini compatvr.ini knownfuncs.ini langregion.ini vfpu \
    ppge_atlas.zim ppge_atlas.meta font_atlas.zim font_atlas.meta asciifont_atlas.zim asciifont_atlas.meta lang/en_US.ini ) && echo "   ok"
echo "[$(date +%T)] done"
