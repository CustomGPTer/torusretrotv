package uk.jj.torusretrotv.library

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import uk.jj.torusretrotv.ui.Confirm
import java.io.File

/**
 * Getting at a USB drive, in the order that works on the most TVs: Android's normal Allow box first, then whichever of
 * the "All files access" screen and the folder picker the TV really has. A permission is never trusted by itself:
 * [reads] opens the drive to see. (The Allow box only opens a whole drive because the app asks the way older Android
 * versions did: see targetSdk in build.gradle.kts.)
 */
object Access {
    const val ASK = 4102
    const val PICK_TREE = 4101

    /** What still has to happen before a drive can be read. */
    enum class Step { /** It can be read. */ READY, /** Android's Allow box. */ ALLOW, /** The TV's All files access switch. */ ALL_FILES, /** The TV's folder picker. */ PICKER, /** This TV offers no way in. */ BLOCKED }

    /** The next thing to try. [tried] are the ways that have been offered since the player pressed the drive. */
    fun step(reads: Boolean, granted: Boolean, refused: Boolean, allFiles: Boolean, picker: Boolean, tried: Set<Step>): Step = when {
        reads -> Step.READY
        !granted && !refused -> Step.ALLOW
        allFiles && Step.ALL_FILES !in tried -> Step.ALL_FILES
        picker && Step.PICKER !in tried -> Step.PICKER
        else -> Step.BLOCKED
    }

    /** The drive being added (its volume id), while the TV's own boxes and screens are gone through. */
    private var want: String? = null
    private val tried = HashSet<Step>()
    private var refused = false
    /** One of the TV's settings screens is open; what happens next is decided when it closes. */
    private var away = false
    private var pickedAt = 0L

    /** Set when every way in has failed, so Add games says so. */
    var blocked by mutableStateOf(false); private set

    /** The player pressed a drive: add it, or start on whatever stands in the way. */
    fun start(a: Activity, d: Drive) {
        want = d.uuid; tried.clear(); refused = false; blocked = false; away = false
        next(a)
    }

    private fun next(a: Activity) {
        val d = drive(a) ?: run { want = null; return }
        when (step(reads(a, d.path), granted(a), refused, allFiles(a) != null, picker(a, d) != null, tried)) {
            Step.READY -> { want = null; d.path?.let { Sources.add(a, SourceKind.USB, it.absolutePath, d.label, d.uuid) } }
            Step.ALLOW -> { uk.jj.torusretrotv.MainActivity.ownScreen = true; a.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), ASK) }
            Step.ALL_FILES -> {
                tried += Step.ALL_FILES
                val i = allFiles(a)!!
                Confirm.show(Confirm.Ask("One more switch", "This TV keeps USB drives behind a switch called All files access. On the next screen choose Torus Retro TV, switch it on, then press Back. Games are only read, never changed.",
                    "Open it", "Not now") { open(a, i) })
            }
            Step.PICKER -> {
                tried += Step.PICKER; pickedAt = SystemClock.uptimeMillis()
                @Suppress("DEPRECATION") if (runCatching { a.startActivityForResult(picker(a, d)!!, PICK_TREE) }.isFailure) next(a)
            }
            Step.BLOCKED -> { want = null; blocked = true }
        }
    }

    private fun open(a: Activity, i: Intent) { if (runCatching { a.startActivity(i) }.isSuccess) away = true else next(a) }

    /** The Allow box was answered. */
    fun onAnswer(a: Activity, results: IntArray) {
        uk.jj.torusretrotv.MainActivity.ownScreen = false
        if (want == null) return
        if (granted(a)) { next(a); return }
        if (results.isEmpty()) { want = null; return } // closed without an answer
        if (a.shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE)) {
            Confirm.show(Confirm.Ask("The drive wasn't opened", "Torus Retro TV can't see your games until file access is allowed. Your games stay on the drive and nothing on it is changed.", "Ask me again", "Not now") { next(a) })
            return
        }
        // Android won't show its box again: only the TV's settings can allow it now.
        refused = true
        val i = appSettings(a)
        if (i == null) { next(a); return }
        Confirm.show(Confirm.Ask("Switch file access on in the TV's settings", "The TV won't show its Allow box again. On the next screen choose Permissions, then Files or Storage, and allow it. Then press Back until you're here again.",
            "Open settings", "Not now") { open(a, i) })
    }

    /** The app is back in front: carry on if one of the TV's screens had been opened. */
    fun onResume(a: Activity) {
        if (!away || want == null) return
        away = false
        if (granted(a) || Step.ALL_FILES in tried) next(a)
        else { val d = drive(a); if (d != null && reads(a, d.path)) next(a) else want = null }
    }

    /** The folder picker closed: with a folder, or without one ([uri] null). */
    fun onPicked(a: Activity, uri: Uri?) {
        if (uri != null) { want = null; Sources.onPicked(a, uri); return }
        // Closing by itself straight away means there's no real picker here, whatever the TV says.
        if (want != null && SystemClock.uptimeMillis() - pickedAt < 1500) next(a) else want = null
    }

    private fun drive(c: Context): Drive? = Sources.drives(c).firstOrNull { it.uuid == want }

    fun granted(c: Context) = c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** True only when [path] can really be listed. */
    fun reads(c: Context, path: File?): Boolean = path != null && runCatching {
        val everything = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        (everything || (granted(c) && (Build.VERSION.SDK_INT < 29 || Environment.isExternalStorageLegacy()))) && path.list() != null
    }.getOrDefault(false)

    private fun appSettings(c: Context): Intent? = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).takeIf { present(c, it) }

    /** Where "All files access" is switched on (Android 11+), if this TV has the screen. */
    private fun allFiles(c: Context): Intent? = if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) null else listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${c.packageName}")),
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    ).firstOrNull { present(c, it) }

    /** The TV's folder picker, opened at [d] where possible. Null if this TV hasn't a real one. */
    private fun picker(c: Context, d: Drive): Intent? {
        val i = (if (d.volume != null && Build.VERSION.SDK_INT >= 29) d.volume.createOpenDocumentTreeIntent() else Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        return i.takeIf { present(c, it) }
    }

    /** Many TVs answer for a screen they don't have with a stand-in that only says so. Those don't count. */
    private fun present(c: Context, i: Intent): Boolean {
        val a = c.packageManager.resolveActivity(i, 0)?.activityInfo ?: return false
        return a.exported && !standIn(a.packageName, a.name)
    }

    internal fun standIn(packageName: String, name: String) = packageName.contains("frameworkpackagestubs", true) || name.contains("stub", true)
}
