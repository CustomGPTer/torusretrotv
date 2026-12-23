# Game host fault tests

`run.sh` builds the game host (`app/src/main/cpp/host.cpp`) for a Linux PC together with a tiny fake engine
(`fakecore.cpp`) and runs one check per fault: loads that are refused or arrive late, rewind memory, run-ahead
and rewind with refused restores, disc changes (both disc interfaces), frame pacing after a stall, fast-forward
at 30/50/60/120 Hz, picture filters after the frame shrinks, rotation, queued sound after a restart, keyboard
input, vibration, cartridge clock memory, in-game saves that are smaller than the
engine's first size, engine messages, full speed on a TV left at 24 or 25 Hz, a sound output that won't open or
keeps breaking, sound given up in the background, and opening a second game over a first. Every line should start
with PASS.

    ANDROID_NDK_HOME=/path/to/ndk tools/hostcheck/run.sh
