package uk.jj.torusretrotv.emu

import android.content.Context
import android.os.Process
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.BiosFiles
import uk.jj.torusretrotv.library.GameSystem
import uk.jj.torusretrotv.library.Look
import java.io.File
import java.util.zip.ZipInputStream

/** How each system's engine is set up: its library, its options and what extras suit it. */
object Engines {
    /** Hardware-drawn engines (N64, PSP) don't support run-ahead or rewind. */
    fun usesGpu(sys: GameSystem) = sys.id == "n64" || sys.id == "psp"

    fun library(c: Context, sys: GameSystem) = File(c.applicationInfo.nativeLibraryDir, "libcore_${sys.engine}.so").absolutePath

    fun canRewind(sys: GameSystem) = sys.id in setOf("nes", "snes", "md", "gb", "gbc", "gba", "zx")
    fun canRunAhead(sys: GameSystem) = sys.id in setOf("nes", "md", "gb", "gbc") || (sys.id == "snes" && Process.is64Bit())

    /** Buttons the game itself needs on L2/R2; elsewhere they rewind and fast-forward. */
    fun triggersFree(sys: GameSystem) = sys.id !in setOf("ps1", "n64", "psp")

    /** The controller type each port gets, by part of the engine's own name for it. PlayStation: a DualShock, so analogue games get their sticks. */
    fun deviceHint(sys: GameSystem): String? = when (sys.id) { "ps1" -> "dualshock"; else -> null }

    fun look(sys: GameSystem): Look = Store.settings.value.looks[sys.id]?.let { runCatching { Look.valueOf(it) }.getOrNull() } ?: sys.look
    fun lookCode(l: Look) = when (l) { Look.SHARP -> 0; Look.SMOOTH -> 1; Look.CRT -> 2; Look.LCD -> 3 }

    /** Option keys and values exactly as the packaged engines define them (checked against the shipped libraries). */
    fun options(sys: GameSystem, @Suppress("UNUSED_PARAMETER") game: uk.jj.torusretrotv.library.Game? = null): Map<String, String> = when (sys.id) {
        "n64" -> mapOf(
            "mupen64plus-rdp-plugin" to "gliden64", "mupen64plus-rsp-plugin" to "hle", "mupen64plus-cpucore" to "dynamic_recompiler",
            "mupen64plus-43screensize" to if (Process.is64Bit()) "960x720" else "640x480", "mupen64plus-aspect" to "4:3",
            "mupen64plus-pak1" to "memory", "mupen64plus-pak2" to "memory", "mupen64plus-pak3" to "memory", "mupen64plus-pak4" to "memory",
            "mupen64plus-EnableFBEmulation" to "True", "mupen64plus-BilinearMode" to "standard",
        )
        "psp" -> mapOf(
            "ppsspp_internal_resolution" to if (Process.is64Bit()) "960x544" else "480x272", "ppsspp_cpu_core" to "JIT",
            "ppsspp_language" to "English", "ppsspp_button_preference" to "Cross", "ppsspp_fast_memory" to "enabled",
            "ppsspp_frameskip" to "0", "ppsspp_auto_frameskip" to "disabled", "ppsspp_texture_filtering" to "Auto",
        )
        "ps1" -> mapOf("pcsx_rearmed_drc" to "enabled", "pcsx_rearmed_bios" to "auto", "pcsx_rearmed_region" to "auto",
            "pcsx_rearmed_memcard2" to "disabled", "pcsx_rearmed_show_bios_bootlogo" to "disabled", "pcsx_rearmed_frameskip_type" to "disabled")
        "zx" -> mapOf("fuse_machine" to "Spectrum 128K", "fuse_size_border" to "small", "fuse_auto_load" to "enabled", "fuse_fast_load" to "enabled")
        "amiga" -> mapOf("puae_model" to "auto", "puae_kickstart" to "auto", "puae_video_standard" to "PAL auto", "puae_cpu_compatibility" to "normal",
            "puae_floppy_speed" to "100", "puae_crop" to "auto", "puae_vkbd_theme" to "dark")
        "gb", "gbc", "gba" -> mapOf("mgba_skip_bios" to "ON", "mgba_solar_sensor_level" to "0", "mgba_idle_optimization" to "Remove Known")
        "md" -> mapOf("genesis_plus_gx_system_bram" to "per game", "genesis_plus_gx_cart_bram" to "per game", "genesis_plus_gx_add_on" to "auto", "genesis_plus_gx_system_hw" to "auto")
        "snes" -> mapOf("snes9x_overclock_superfx" to "100%")
        else -> emptyMap()
    }

    /** The folder engines look in for firmware and their own data (PSP fonts and tables are unpacked on first use). */
    fun prepare(c: Context, sys: GameSystem): File {
        val sysDir = BiosFiles.systemDir()
        if (sys.id == "psp") {
            val target = File(sysDir, "PPSSPP")
            val marker = File(target, ".version")
            val want = "1.20.4"
            if (marker.takeIf { it.exists() }?.readText() != want) {
                target.mkdirs()
                ZipInputStream(c.assets.open("engines/ppsspp.dat")).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        val f = File(target, e.name)
                        if (!f.canonicalPath.startsWith(target.canonicalPath)) continue
                        if (e.isDirectory) { f.mkdirs(); continue }
                        f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) }
                    }
                }
                marker.writeText(want)
            }
        }
        return sysDir
    }
}
