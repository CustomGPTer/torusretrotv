package uk.jj.torusretrotv.emu

import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.GameSystem
import uk.jj.torusretrotv.library.Titles
import java.io.File
import java.io.RandomAccessFile

/**
 * How many players a game can take, and the multi-player adapter it needs for more than two. A Super NES, Mega Drive or
 * PlayStation has two sockets; players 3 and 4 came through an adapter, and the engines only pass their buttons on when
 * one is "plugged in". It's switched on by itself for games known to use one, because a game that doesn't know the
 * adapter can lose its first controller with one plugged in. The pause menu has a switch for the rest.
 */
object Players {
    /** Mega Drive files that are really Master System, Game Gear or SG-1000 games, which have two pads at most. */
    private val eightBit = setOf("sms", "gg", "sg")
    private fun eightBit(g: Game) = g.fileName.substringAfterLast('.', "").lowercase() in eightBit

    /** Codemasters built two extra sockets into some Mega Drive cartridges: four players without any adapter. */
    private fun ownSockets(g: Game) = g.system == "md" && g.players > 2 && (g.publisher.contains("codemasters", true) || g.fullName.contains("j-cart", true))

    /** Whether the pause menu offers the adapter switch for this game. */
    fun offered(g: Game): Boolean = g.system in setOf("snes", "md", "ps1") && !(g.system == "md" && (eightBit(g) || ownSockets(g)))

    /** Whether the adapter is on: the player's own choice for this game, else what the game is known to use. */
    fun adapter(g: Game, file: String?): Boolean = offered(g) && (Store.settings.value.multitap[g.id] ?: suits(g, file))

    /** How many controllers get a player of their own. On a one-player machine every controller steers player 1. */
    fun limit(sys: GameSystem, g: Game, adapter: Boolean): Int = when {
        sys.maxPlayers <= 1 -> 1
        sys.id == "md" && ownSockets(g) -> 4
        sys.id in setOf("snes", "md", "ps1") -> if (adapter) 4 else 2
        else -> minOf(4, sys.maxPlayers)
    }

    /** The controller type for each socket, by part of the engine's own name for it (lower case; empty for a plain pad). */
    fun devices(sys: GameSystem, g: Game, adapter: Boolean, file: String?): List<String> = when {
        // A DualShock, so analogue games get their sticks. (The PlayStation's adapter is an engine option: see Engines.options.)
        sys.id == "ps1" -> List(4) { "dualshock" }
        !adapter -> emptyList()
        // Player 1 stays in the first socket; 2, 3 and 4 share the second.
        sys.id == "snes" -> listOf("", "multitap")
        sys.id == "md" -> {
            val pad = if (support(file).contains('6')) "md joypad 6 button" else "md joypad 3 button"
            listOf("$pad + " + if (fourWay(g)) "4-wayplay" else "teamplayer")
        }
        else -> emptyList()
    }

    private fun suits(g: Game, file: String?): Boolean = when (g.system) {
        "snes" -> g.players > 2
        // Electronic Arts games look for EA's own adapter; Sega's is named in the cartridge's header.
        "md" -> g.players > 2 && (fourWay(g) && !takesTurns(g) || !fourWay(g) && support(file).contains('4'))
        // The catalogue has no player counts for PlayStation games, so only the well-known adapter games are switched on.
        "ps1" -> Titles.key(Titles.clean(g.fullName)) in ps1Known
        else -> false
    }

    private fun fourWay(g: Game) = g.publisher.contains("electronic arts", true) || g.publisher.contains("ea sports", true)
    private fun takesTurns(g: Game) = g.genre.equals("pinball", true) || g.genre.equals("simulation", true) || g.fullName.contains("golf", true) || g.fullName.contains("pga", true)

    private val ps1Known = setOf("Crash Bash", "CTR - Crash Team Racing", "Crash Team Racing", "Micro Machines V3", "Bomberman World", "Bomberman - Party Edition",
        "Team Buddies", "Poy Poy", "Poy Poy 2", "Gauntlet Legends", "Rampage - World Tour", "Rampage 2 - Universal Tour").map { Titles.key(it) }.toSet()

    /**
     * The controllers a Mega Drive cartridge says it supports: one letter each at 0x190 in its header, '4' for Sega's
     * Team Player and '6' for the six-button pad. Empty when it can't be read. Files in the old .smd layout have a
     * 512-byte start and each 16 KB block split into its odd bytes, then its even ones.
     */
    internal fun support(file: String?): String = runCatching {
        RandomAccessFile(File(file ?: return ""), "r").use { f ->
            val plain = ByteArray(16); f.seek(0x190); f.readFully(plain)
            val sega = ByteArray(4); f.seek(0x100); f.readFully(sega)
            if (String(sega, Charsets.ISO_8859_1) == "SEGA") return String(plain, Charsets.ISO_8859_1).trim()
            if (f.length() % 16384 != 512L) return ""
            val block = ByteArray(16384); f.seek(512); f.readFully(block)
            fun at(a: Int) = block[(if (a % 2 == 0) 8192 else 0) + a / 2]
            if (String(ByteArray(4) { at(0x100 + it) }, Charsets.ISO_8859_1) != "SEGA") return ""
            String(ByteArray(16) { at(0x190 + it) }, Charsets.ISO_8859_1).trim()
        }
    }.getOrDefault("")
}
