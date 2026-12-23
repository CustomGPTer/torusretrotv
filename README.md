<p align="center"><img src="screens/torusretrotv-icon.png" width="96" height="96" alt="Torus Retro TV icon"></p>

<h1 align="center">Torus Retro TV</h1>

<p align="center"><b>Every classic console, on your TV.</b><br>A free Android TV app. No adverts, no tracking.</p>

<p align="center"><a href="https://torusapps.com/torusretrotv/"><b>Download Torus Retro TV APK</b></a> &nbsp;·&nbsp; <a href="https://torusapps.com/apps/">All Torus apps</a> &nbsp;·&nbsp; <a href="https://torusapps.com/torusretrotv/privacy/">Privacy policy</a></p>

<p align="center"><img src="screens/torusretrotv-opening.webp" width="420" alt="The opening screen"> <img src="screens/torusretrotv-home.webp" width="420" alt="Home"></p>
<p align="center"><img src="screens/torusretrotv-game.webp" width="420" alt="A game's page"> <img src="screens/torusretrotv-pause-menu.webp" width="420" alt="The pause menu"></p>

## About Torus Retro TV

Torus Retro TV turns an Android TV or Google TV into one home for eleven classic systems: NES, Super NES, Mega Drive (and Master System and Game Gear), Game Boy, Game Boy Color, Game Boy Advance, Nintendo 64, PlayStation, PSP, ZX Spectrum and Amiga. Plug in a USB stick and your games appear with their names, years and box art, ready to play with a controller or the remote.

The game names and box art in these screens are original made-up examples.

### Playing

- **Eleven systems, nine engines:** FCEUmm, Snes9x, Genesis Plus GX, mGBA, Mupen64Plus-Next, PCSX ReARMed, PPSSPP, Fuse and PUAE, built in.
- **Instant resume:** leaving a game, pressing Home or the TV going to standby saves the moment; Play carries on from exactly there. Open the app again after Home and the game is waiting, paused.
- **Nine save slots** per game, each with a picture of the moment. A game's page can delete its saves when you want a clean start.
- **Rewind and fast-forward:** hold the left trigger to wind back (2D systems), the right trigger to speed up.
- **Picture styles:** TV scanlines, handheld screen grid, sharp pixels or smooth, remembered for each system.
- **Low-latency mode:** run-ahead cuts input delay on NES, Mega Drive and Game Boy, and on Super NES with 64-bit TV boxes.
- **Multi-disc games** become one game, with Change disc in the pause menu.

### Your library

- **Reads games where they are:** USB drives, network folders (SMB 2 and 3 on a NAS or computer) and games sent from a phone. .zip and .7z archives are fine. The first USB drive asks for Android's normal file access once; nothing on it is ever changed. A network folder's address can be changed without losing its games or saves.
- **Knows every game:** a built-in catalogue of more than 47,000 entries (over 39,000 different titles) fills in names, years, publishers and genres with no internet needed.
- **Box art** comes in once per game from the free libretro thumbnail library (only the game's name is sent), and can be switched off.
- **Profiles and Kids:** up to four profiles with their own favourites, history and saves, plus Kids profiles.
- **Collections and search** made for the remote, with voice search where the TV has it.

### Controllers and phones

- **Any controller:** Bluetooth and USB pads work straight away, up to four players, with a button tester and an A/B swap for Nintendo-style pads. Super NES, Mega Drive and PlayStation games for three or four use a built-in multitap: on by itself for games known to need it, with a switch in the pause menu.
- **Your phone as a controller:** scan the code on the TV; no app needed. The layout matches the game's system.
- **From the phone:** a remote, the whole library to start games, searches typed on the phone, and sending game files to the TV.
- **Attract-mode screensaver** that shows your games when nothing is happening.

<p align="center"><img src="screens/torusretrotv-systems.webp" width="420" alt="Systems"> <img src="screens/torusretrotv-phone.webp" width="420" alt="Your phone"></p>
<p align="center"><img src="screens/torusretrotv-phone-controller.webp" width="560" alt="A phone as the controller"></p>

## Download the Torus Retro TV APK

- **Official download:** [torusapps.com/torusretrotv](https://torusapps.com/torusretrotv/), with the app's screens, release notes and privacy X-ray. On the TV, go to **torusapps.com/tv**.
- **From GitHub:** the APK is attached to each release on the [Releases page](https://github.com/CustomGPTer/torusretrotv/releases).
- **Needs:** Android TV or Google TV, Android 9 or later, 64-bit or 32-bit ARM.
- **Update box:** When a new version is out on torusapps.com, a box offers Update now or Later. Update now downloads it, checks it is genuine and installs it; Later asks again the next time the app is opened.
- **Updates:** Torus Retro TV updates itself from torusapps.com, and the free [Torus Apps](https://torusapps.com/torusapps/) app keeps every Torus app up to date.

## Use it within the law

Torus Retro TV is for game files you have the right to use, such as games you made, free homebrew games shared by their makers, or copies you are allowed to make of games you own. It comes with no commercial games and no console firmware. See the [terms of use](https://torusapps.com/torusretrotv/terms/#law).

## Privacy

| Adverts | Trackers | Internet access |
| :---: | :---: | :---: |
| None | None | Yes (covers, updates, phone link, network folders) |

Full details: [privacy policy](https://torusapps.com/torusretrotv/privacy/) and [terms of use](https://torusapps.com/torusretrotv/terms/).

## Source code and licences

- Package: `uk.jj.torusretrotv`
- Kotlin and Jetpack Compose, with its own game host in C++ (`app/src/main/cpp/host.cpp`) that runs libretro engines.
- Build: JDK 17 or 21, Android SDK 36, NDK 30.0.16248370 and CMake 3.22.1, then `./gradlew assembleRelease`. Release signing reads `keys/keystore.properties` (not in this repository).
- Engines: prebuilt in `app/src/main/jniLibs`, rebuilt with `tools/build_engines.sh`, which fetches each engine at the exact revision used.
- Licence: GNU General Public License v3 or later (see `LICENSE`).

Engines and data, each under its own licence:

- [FCEUmm](https://github.com/libretro/libretro-fceumm) (NES) – GPL v2 or later
- [Snes9x](https://github.com/libretro/snes9x) (Super NES) – Snes9x licence, non-commercial
- [Genesis Plus GX](https://github.com/libretro/Genesis-Plus-GX) (Mega Drive) – non-commercial licence
- [mGBA](https://github.com/libretro/mgba) (Game Boy, GBC, GBA) – MPL 2.0
- [Mupen64Plus-Next](https://github.com/libretro/mupen64plus-libretro-nx) with GLideN64 (Nintendo 64) – GPL v2
- [PCSX ReARMed](https://github.com/libretro/pcsx_rearmed) (PlayStation) – GPL v2
- [PPSSPP](https://github.com/hrydgard/ppsspp) (PSP) – GPL v2 or later
- [Fuse](https://github.com/libretro/fuse-libretro) (ZX Spectrum) – GPL v3
- [PUAE](https://github.com/libretro/libretro-uae) (Amiga) – GPL v2
- [libretro-database](https://github.com/libretro/libretro-database) (game catalogue) – CC BY-SA 4.0
- [Outfit](https://github.com/Outfitio/Outfit-Fonts) typeface – SIL Open Font License 1.1
- [SMBJ](https://github.com/hierynomus/smbj) – Apache 2.0; Bouncy Castle – MIT-style; Apache Commons Compress – Apache 2.0; XZ for Java – 0BSD; ZXing, Coil, AndroidX, Kotlin – Apache 2.0

Because Snes9x and Genesis Plus GX may not be used commercially, Torus Retro TV is free, with nothing to buy. Names of games and systems are trademarks of their owners and are used only to describe them; Torus Retro TV is not connected with any of them.

Developed by Jonathan Jackson · [torusapps.com](https://torusapps.com) · hello@torusapps.com
