# Engine check (desktop)

Runs the game host (`app/src/main/cpp/host.cpp`) on a Linux PC with a desktop build of an engine, so
loading, frame timing, sound, saved states, rewind, run-ahead, fast-forward and the picture styles can
be checked without a TV.

    # GL headers: copy EGL, GLES2, GLES3 and KHR from the NDK sysroot (usr/include) into ./glinc
    g++ -O1 -std=c++17 -Iglinc check.cpp -o check -lEGL -lGLESv2 -ldl -lz
    REWIND=1 AHEAD=1 LOOK=2 ./check engine_libretro.so game.sfc out/snes 600

Settings: `LOOK` 0 sharp, 1 smooth, 2 TV scanlines, 3 handheld; `REWIND=1`; `AHEAD=1` (low latency);
`SLOW=1` runs in real time (the PSP engine starts games on a background thread);
`SYSDIR=` folder holding engine data (for PSP: a `PPSSPP` folder unpacked from `assets/engines/ppsspp.dat`);
`STATEOUT=file` writes a saved state, `RESUME=file` starts from one. Extra `key=value` arguments are engine options.

It writes `<out>_a.ppm` (the game's own picture) and `<out>_tv.ppm` (what the TV shows at 1280 x 720).
Desktop engines are built from the same sources as `tools/build_engines.sh`, with each engine's own Linux makefile.
