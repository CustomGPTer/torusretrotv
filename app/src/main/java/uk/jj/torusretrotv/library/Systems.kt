package uk.jj.torusretrotv.library

import androidx.compose.ui.graphics.Color

/** How a system's games physically came: decides the original artwork drawn for it. */
enum class Media { CARTRIDGE, DISC, HANDHELD, COMPUTER }

/** A firmware file a system can use. [md5] lists the known good dumps. */
data class Bios(val file: String, val label: String, val md5: Set<String>, val required: Boolean, val size: Long = 0, val folder: String = "") {
    /** Where the engine looks for it, inside the system folder. */
    val path: String get() = if (folder.isEmpty()) file else "$folder/$file"
}

/** How the picture is shown by default: TV consoles get scanlines, handhelds an LCD grid. */
enum class Look { CRT, LCD, SHARP, SMOOTH }

/**
 * One games machine. Everything the app needs to know about it lives here: the files it plays,
 * which engine runs it, its colours, and where its game catalogue and cover pictures are found.
 */
data class GameSystem(
    val id: String,
    val name: String,
    val short: String,
    val maker: String,
    val year: Int,
    val media: Media,
    val extensions: Set<String>,
    val engine: String,
    val engineName: String,
    val catalogue: String,
    val c1: Color,
    val c2: Color,
    val c3: Color,
    val maxPlayers: Int,
    val look: Look,
    val bios: List<Bios> = emptyList(),
    val aspect: Float = 4f / 3f,
    val blurb: String,
    val handheld: Boolean = false,
    val rewind: Boolean = true,
)

object Systems {
    val NES = GameSystem(
        "nes", "NES", "NES", "Nintendo", 1985, Media.CARTRIDGE, setOf("nes", "fds", "unf", "unif"),
        "fceumm", "FCEUmm", "Nintendo - Nintendo Entertainment System",
        Color(0xFFE4343C), Color(0xFF8E96A6), Color(0xFF2B2E36), 4, Look.CRT,
        // Famicom Disk System games (.fds) need the disk system's own firmware.
        bios = listOf(Bios("disksys.rom", "Famicom Disk System (for .fds games)", setOf("ca30b50f880eb660a320674ed365ef7a"), false, size = 8192)),
        blurb = "The 8-bit grey box that brought home gaming back to life.",
    )
    val SNES = GameSystem(
        "snes", "Super NES", "SNES", "Nintendo", 1991, Media.CARTRIDGE, setOf("sfc", "smc", "swc", "fig", "bs", "st"),
        "snes9x", "Snes9x", "Nintendo - Super Nintendo Entertainment System",
        Color(0xFF7B5CFF), Color(0xFFC7C2E8), Color(0xFF3B2F7A), 5, Look.CRT,
        blurb = "Sixteen bits, Mode 7 and some of the finest games ever made.",
    )
    val MD = GameSystem(
        "md", "Mega Drive", "MD", "Sega", 1990, Media.CARTRIDGE, setOf("md", "gen", "smd", "bin", "sms", "gg", "sg", "68k"),
        "gpgx", "Genesis Plus GX", "Sega - Mega Drive - Genesis",
        Color(0xFF1F6BFF), Color(0xFFE8343F), Color(0xFF0B1020), 4, Look.CRT,
        blurb = "Blast processing, arcade speed and a pad with six buttons.",
    )
    val GB = GameSystem(
        "gb", "Game Boy", "GB", "Nintendo", 1990, Media.HANDHELD, setOf("gb", "dmg"),
        "mgba", "mGBA", "Nintendo - Game Boy",
        Color(0xFF8BAC0F), Color(0xFF306230), Color(0xFF0F380F), 1, Look.LCD, aspect = 10f / 9f,
        blurb = "Four shades of green that went everywhere in a coat pocket.", handheld = true,
    )
    val GBC = GameSystem(
        "gbc", "Game Boy Color", "GBC", "Nintendo", 1998, Media.HANDHELD, setOf("gbc", "cgb", "sgb"),
        "mgba", "mGBA", "Nintendo - Game Boy Color",
        Color(0xFF14C8B4), Color(0xFFFF4F9A), Color(0xFF3A1F66), 1, Look.LCD, aspect = 10f / 9f,
        blurb = "The pocket screen finally turned to colour.", handheld = true,
    )
    val GBA = GameSystem(
        "gba", "Game Boy Advance", "GBA", "Nintendo", 2001, Media.HANDHELD, setOf("gba", "agb"),
        "mgba", "mGBA", "Nintendo - Game Boy Advance",
        Color(0xFF5B4BDB), Color(0xFF9FA8FF), Color(0xFF221A5C), 1, Look.LCD, aspect = 3f / 2f,
        blurb = "A Super NES that fitted in your hand, and then some.", handheld = true,
    )
    val N64 = GameSystem(
        "n64", "Nintendo 64", "N64", "Nintendo", 1997, Media.CARTRIDGE, setOf("n64", "z64", "v64", "ndd"),
        "mupen", "Mupen64Plus-Next", "Nintendo - Nintendo 64",
        Color(0xFF16A34A), Color(0xFFF5B400), Color(0xFF1D4ED8), 4, Look.SMOOTH,
        // 64DD disk games (.ndd) need the 64DD's start-up firmware, kept where the engine looks for it.
        bios = listOf(Bios("IPL.n64", "64DD firmware (for .ndd disk games)", setOf("8d3d9f294b6e174bc7b1d2fd1c727530"), false, size = 4194304, folder = "Mupen64plus")),
        blurb = "Three-dimensional worlds and four pads round one TV.", rewind = false,
    )
    val PS1 = GameSystem(
        "ps1", "PlayStation", "PS1", "Sony", 1995, Media.DISC, setOf("cue", "chd", "pbp", "m3u", "ccd", "img", "iso", "ecm", "exe"),
        "pcsx", "PCSX ReARMed", "Sony - PlayStation",
        Color(0xFF9AA3B5), Color(0xFF00A3E0), Color(0xFF20242E), 4, Look.CRT,
        bios = listOf(
            Bios("scph5501.bin", "North America (SCPH-5501)", setOf("490f666e1afb15b7362b406ed1cea246"), false, size = 524288),
            Bios("scph5502.bin", "Europe (SCPH-5502)", setOf("32736f17079d0b2b7024407c39bd3050"), false, size = 524288),
            Bios("scph5500.bin", "Japan (SCPH-5500)", setOf("8dd7d5296a650fac7319bce665a6a53c"), false, size = 524288),
            Bios("scph1001.bin", "North America (SCPH-1001)", setOf("924e392ed05558ffdb115408c263dccf"), false, size = 524288),
            Bios("scph7001.bin", "North America (SCPH-7001)", setOf("1e68c231d0896b7eadcad1d7d8e76129"), false, size = 524288),
            Bios("scph101.bin", "PS one (SCPH-101)", setOf("6e3735ff4c7dc899ee98981385f6f3d0"), false, size = 524288),
        ),
        blurb = "Discs, polygons and the soundtrack to the late nineties.",
    )
    val PSP = GameSystem(
        "psp", "PlayStation Portable", "PSP", "Sony", 2005, Media.HANDHELD, setOf("iso", "cso", "chd", "pbp", "elf", "prx"),
        "ppsspp", "PPSSPP", "Sony - PlayStation Portable",
        Color(0xFF5E6B82), Color(0xFFD7DEEA), Color(0xFF0A0D14), 1, Look.SMOOTH, aspect = 16f / 9f,
        blurb = "Console games on a wide, bright screen. Even better on a big one.", rewind = false,
    )
    val ZX = GameSystem(
        "zx", "ZX Spectrum", "ZX", "Sinclair", 1982, Media.COMPUTER, setOf("tzx", "tap", "z80", "sna", "szx", "dsk", "trd", "scl", "rzx", "pzx"),
        "fuse", "Fuse", "Sinclair - ZX Spectrum",
        Color(0xFFFF3B30), Color(0xFFFFCC00), Color(0xFF111111), 2, Look.CRT,
        blurb = "Rubber keys, loading screeches and British bedroom coding.",
    )
    val AMIGA = GameSystem(
        "amiga", "Amiga", "AMIGA", "Commodore", 1985, Media.COMPUTER, setOf("adf", "adz", "dms", "ipf", "hdf", "hdz", "lha", "lhz", "uae", "m3u"),
        "puae", "PUAE", "Commodore - Amiga",
        Color(0xFFE5303A), Color(0xFFF2F2F2), Color(0xFF1C3FA8), 2, Look.CRT,
        bios = listOf(
            Bios("kick34005.A500", "Kickstart 1.3 (A500)", setOf("82a21c1890cae844b3df741f2762d48d"), false, size = 262144),
            Bios("kick40063.A600", "Kickstart 3.1 (A600)", setOf("e40a5dfb3d017ba8779faba30cbd1c8e"), false, size = 524288),
            Bios("kick40068.A1200", "Kickstart 3.1 (A1200)", setOf("646773759326fbac3b2311fd8c8793ee"), false, size = 524288),
        ),
        blurb = "The home computer that played like an arcade.",
    )

    /** Shown in this order on the home screen. */
    val all = listOf(NES, SNES, MD, GB, GBC, GBA, N64, PS1, PSP, ZX, AMIGA)
    private val byId = all.associateBy { it.id }
    fun of(id: String): GameSystem? = byId[id]

    /** Every file type any system plays (plus archives and playlists the scanner looks inside). */
    val allExtensions: Set<String> = all.flatMap { it.extensions }.toSet() + setOf("zip", "7z")
}
