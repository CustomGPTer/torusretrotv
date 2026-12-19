package uk.jj.torusretrotv.library

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uk.jj.torusretrotv.core.Store
import java.io.File
import java.util.UUID

/** A USB drive (or SD card) the TV can see right now. */
data class Drive(val label: String, val uuid: String, val path: File?, val volume: StorageVolume?)

/**
 * Getting at games. The TV shows a folder picker where it has one; TVs without one read the stick
 * directly once "All files access" is allowed. Phone uploads land in the app's own Inbox folder.
 */
object Sources {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    const val PICK_TREE = 4101
    const val ASK_READ = 4102

    fun inbox(c: Context): File = File(c.filesDir, "inbox").apply { mkdirs() }

    /** Removable drives currently plugged in. */
    fun drives(c: Context): List<Drive> {
        val sm = c.getSystemService(StorageManager::class.java) ?: return emptyList()
        return sm.storageVolumes.filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }.map { v ->
            val uuid = v.uuid ?: ""
            val path = if (Build.VERSION.SDK_INT >= 30) v.directory else File("/storage/$uuid").takeIf { uuid.isNotEmpty() }
            Drive(v.getDescription(c) ?: "USB drive", uuid, path, v)
        }
    }

    /** Can this app read whole drives directly? */
    fun canReadDirectly(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The TV's folder picker, opened at [d] where possible. Null if this TV has no picker. */
    fun pickerIntent(c: Context, d: Drive?): Intent? {
        val i = if (d?.volume != null && Build.VERSION.SDK_INT >= 29) d.volume.createOpenDocumentTreeIntent() else Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        return i.takeIf { it.resolveActivity(c.packageManager) != null }
    }

    /** Where "All files access" is switched on (Android 11+), if this TV has the screen. */
    fun allFilesIntent(c: Context): Intent? {
        if (Build.VERSION.SDK_INT < 30) return null
        return listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${c.packageName}")),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
        ).firstOrNull { it.resolveActivity(c.packageManager) != null }
    }

    /**
     * Adds a drive the best way this TV allows. Returns what the screen should do next:
     * true if the drive was added straight away, false if a system screen was opened.
     */
    fun addDrive(a: Activity, d: Drive): Boolean {
        if (canReadDirectly(a) && d.path?.canRead() == true) { add(a, SourceKind.USB, d.path.absolutePath, d.label, d.uuid); return true }
        if (Build.VERSION.SDK_INT < 30) { a.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), ASK_READ); return false }
        val pick = pickerIntent(a, d)
        if (pick != null) { a.startActivityForResult(pick, PICK_TREE); return false }
        allFilesIntent(a)?.let { uk.jj.torusretrotv.MainActivity.pendingDrive = d.uuid; a.startActivity(it); return false }
        return false
    }

    /** Called with the folder the player picked. */
    fun onPicked(c: Context, uri: Uri) {
        runCatching { c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
        val volume = docId.substringBefore(':')
        val label = drives(c).firstOrNull { it.uuid == volume }?.label ?: "USB drive"
        val folder = docId.substringAfter(':', "")
        add(c, SourceKind.USB, uri.toString(), if (folder.isBlank()) label else "$label · ${folder.substringAfterLast('/')}", volume)
    }

    fun ensureInbox(c: Context) {
        val path = inbox(c).absolutePath
        if (Library.data.value.sources.none { it.location == path }) Library.addSource(Source("inbox", SourceKind.PHONE, path, "Sent from phone"))
    }

    fun add(c: Context, kind: SourceKind, location: String, label: String, volume: String = "") {
        val existing = Library.data.value.sources.firstOrNull { it.location == location }
        val s = existing ?: Source(UUID.randomUUID().toString().take(8), kind, location, label, volume)
        Library.addSource(s)
        scanAll(c, only = s.id)
    }

    /** Re-reads sources (all, or one) and refreshes which are reachable. */
    fun scanAll(c: Context, only: String? = null) {
        if (job?.isActive == true && only == null) return
        val app = c.applicationContext
        job = scope.launch {
            refreshOnline(app)
            val list = Library.data.value.sources.filter { only == null || it.id == only }
            for (s in list) {
                if (s.id in Library.offline.value) continue
                val games = Scanner.scan(app, s, Library.data.value.systemOverrides) { Library.scan.value = it } ?: continue
                Library.replaceGames(s.id, games, System.currentTimeMillis())
                Covers.fetch(Library.titles(games, Store.settings.value.region).map { it.main })
            }
            Library.scan.value = ScanState(false, message = "Library up to date")
        }
    }

    fun reachable(c: Context, location: String): Boolean = if (location.startsWith("smb://")) Smb.reachable(location)
    else if (location.startsWith("content://"))
        runCatching { androidx.documentfile.provider.DocumentFile.fromTreeUri(c, Uri.parse(location))?.let { it.exists() && it.canRead() } == true }.getOrDefault(false)
    else File(location).let { it.isDirectory && it.canRead() }

    /** Which sources can be reached now. Network folders are checked in the background (they can take a moment). */
    fun refreshOnline(c: Context) {
        val (net, local) = Library.data.value.sources.partition { it.kind == SourceKind.NETWORK }
        val offNet = Library.offline.value.filter { id -> net.any { it.id == id } }
        Library.offline.value = (local.filter { s -> !reachable(c, s.location) }.map { it.id } + offNet).toSet()
        if (net.isNotEmpty()) scope.launch {
            val down = net.filter { !reachable(c, it.location) }.map { it.id }.toSet()
            Library.offline.value = Library.offline.value.filter { id -> net.none { it.id == id } }.toSet() + down
        }
    }

    /** Adds a network folder after checking it opens. Returns null on success or what went wrong. */
    suspend fun addNetwork(c: Context, input: String, user: String, pass: String): String? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val loc = Smb.normalise(input) ?: return@withContext "Type it like \\\\192.168.1.20\\Games"
        Smb.check(loc, user, pass)?.let { return@withContext it }
        val a = Smb.parse(loc)!!
        val label = "${a.share}" + (if (a.path.isNotEmpty()) " · ${a.path.substringAfterLast('/')}" else "") + " on ${a.host}"
        val existing = Library.data.value.sources.firstOrNull { it.location.equals(loc, true) }
        val s = (existing ?: Source(UUID.randomUUID().toString().take(8), SourceKind.NETWORK, loc, label)).copy(user = user, secret = uk.jj.torusretrotv.core.Secret.seal(pass))
        Library.addSource(s)
        Library.offline.value = Library.offline.value - s.id
        scanAll(c, only = s.id)
        null
    }
}
