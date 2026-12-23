#!/bin/sh
# Fault tests for the game host (app/src/main/cpp/host.cpp) on a Linux PC, using a small fake engine.
# Needs g++, zlib and Mesa (libEGL/libGLESv2, surfaceless). ANDROID_NDK_HOME supplies the EGL/GLES headers.
set -e
cd "$(dirname "$0")"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK folder}"
INC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include"
W=$(mktemp -d); mkdir -p "$W/inc"; cp -r "$INC/EGL" "$INC/GLES2" "$INC/GLES3" "$INC/KHR" "$W/inc/"
EGL=$(ls /usr/lib/*/libEGL.so.1 | head -1); GLES=$(ls /usr/lib/*/libGLESv2.so.2 | head -1)
g++ -O1 -std=c++17 -shared -fPIC -I../../app/src/main/cpp -o "$W/fakecore.so" fakecore.cpp
g++ -O1 -std=c++17 -I"$W/inc" -I../../app/src/main/cpp -o "$W/hosttest" hosttest.cpp "$EGL" "$GLES" -lz -ldl -lpthread
cd "$W"
t() { env "$@"; }
t ./hosttest memory; t FAKE_TRIM=1 ./hosttest shortsave; t ./hosttest stall; t ./hosttest ff; t ./hosttest audio; t ./hosttest rumble
t FAKE_REJECT=1 FAKE_NOVIDEO=100000 ./hosttest reject; t FAKE_REJECT_FIRST=900 FAKE_NOVIDEO=100000 ./hosttest late
t ./hosttest slowtv; t ./hosttest noaudio; t ./hosttest again
t FAKE_REJECT_FIRST=1 FAKE_NOVIDEO=100000 ./hosttest older
t ./hosttest rewindmem; t FAKE_STATE=1036288 ./hosttest rewindmem
t FAKE_REJECT_FIRST=1 ./hosttest runahead; t FAKE_REJECT=1 ./hosttest rewindbad; t ./hosttest rewindreset
t FAKE_DISC=ext ./hosttest disc; t FAKE_DISC=legacy ./hosttest disc
t FAKE_SHRINK=3 ./hosttest shrink
for r in 0 1 2 3; do t FAKE_ROT=$r FAKE_CORNERS=1 ./hosttest rotate; done
t FAKE_KEYPOLL=1 ./hosttest keys; t FAKE_MSG=1 ./hosttest msg
rm -rf "$W"
