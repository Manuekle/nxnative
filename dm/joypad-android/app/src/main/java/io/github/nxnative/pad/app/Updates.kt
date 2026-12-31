package io.github.nxnative.pad.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import io.github.nxnative.pad.model.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A version of this app on GitHub: its APK, and what the file must be. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String) {
    val code get() = code(version)

    companion object {
        private val TAG = Regex("nx-pad-v(\\d{1,2}\\.\\d{1,2}\\.\\d{1,2})-android")
        private val DIGEST = Regex("sha256:([0-9a-f]{64})")

        /** The version as one number, as app/build.gradle.kts makes the versionCode. */
        fun code(version: String) = version.split(".").fold(0) { all, part -> all * 100 + (part.toIntOrNull() ?: 0) }

        /** The newest one in GitHub's list of releases, which has the iPhone app's and the packer's too. */
        fun newest(list: String): Release? {
            val all = JSONArray(list)
            return (0 until all.length()).mapNotNull { of(all.getJSONObject(it)) }.maxByOrNull { it.code }
        }

        private fun of(release: JSONObject): Release? {
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
            val version = TAG.matchEntire(release.optString("tag_name"))?.groupValues?.get(1) ?: return null
            val assets = release.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.optString("name") == "NX-Pad-$version-android.apk" } ?: return null
            val url = apk.optString("browser_download_url").takeIf { it.startsWith(Updates.DOWNLOADS) } ?: return null
            val sha256 = DIGEST.matchEntire(apk.optString("digest"))?.groupValues?.get(1) ?: return null
            return Release(version, url, apk.optLong("size").takeIf { it in 1..Updates.LARGEST } ?: return null, sha256)
        }
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Looking : UpdateState
    /** This is the newest version. */
    data object Current : UpdateState
    data class Found(val release: Release) : UpdateState
    data class Loading(val release: Release) : UpdateState
    /** Downloaded and whole. */
    data class Ready(val release: Release, val file: File) : UpdateState
    /** [release]: the one that did not arrive; null when looking for one failed. */
    data class Failed(val message: String, val release: Release?) : UpdateState
}

/**
 * Newer versions of this app: found in the releases on GitHub that the download page links to, downloaded, checked and given to
 * Android's installer, which asks the player and takes only an APK signed with this one's key. Main thread only.
 *
 * [published]: this app is signed with the published one's key. One built with another key could not be updated from there, so it does
 * not look. [open]: reads an address; the tests give their own.
 */
class Updates(
    private val context: Context,
    val version: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty(),
    val published: Boolean = signer(context) == KEY,
    private val open: (String) -> InputStream = ::fromWeb,
) {
    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    /** How much of the APK is here, 0 to 1. */
    var share by mutableFloatStateOf(0f)
        private set
    /** There is something to say to the player: on the games screen, or at once when they [asked]. */
    var wanted by mutableStateOf(false)
        private set
    var asked by mutableStateOf(false)
        private set
    /** The player sees it, so the installer may open by itself when the download ends. */
    var onScreen = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val folder = File(context.cacheDir, "update")
    private var job: Job? = null
    private var looked: Long? = null
    /** The version the player put off: not offered by itself again until the app starts anew. */
    private var later: String? = null

    /** The newer version there is, if one was found. */
    val release: Release? get() = when (val s = state) {
        is UpdateState.Found -> s.release
        is UpdateState.Loading -> s.release
        is UpdateState.Ready -> s.release
        is UpdateState.Failed -> s.release
        else -> null
    }

    /** Looks for a newer version: by itself at most once an hour and silent when that fails, or because the player [asks]. */
    fun look(asks: Boolean = false) {
        if (!published) return
        val now = SystemClock.elapsedRealtime()
        if (asks) {
            wanted = true
            asked = true
        } else if (looked?.let { now - it < HOUR } == true) return
        if (state is UpdateState.Loading || state is UpdateState.Ready) return
        if (asks) state = UpdateState.Looking
        start {
            try {
                val (release, file) = withContext(Dispatchers.IO) {
                    val list = open(RELEASES).use { it.readBytes() }.toString(Charsets.UTF_8)
                    val newer = Release.newest(list)?.takeIf { it.code > Release.code(version) }
                    clean(newer)
                    newer to newer?.let(::kept)
                }
                looked = now
                state = when {
                    release == null -> UpdateState.Current
                    file != null -> UpdateState.Ready(release, file)
                    else -> UpdateState.Found(release)
                }
                if (release != null && release.version != later) wanted = true
            } catch (e: IOException) {
                notFound()
            } catch (e: JSONException) {
                notFound()
            }
        }
    }

    private fun notFound() {
        if (state == UpdateState.Looking) state = UpdateState.Failed(tr("The download page did not answer. Check that the phone is on the internet."), null)
    }

    /** Downloads the version found, and opens the installer when the player is still there. */
    fun load() {
        val release = release ?: return
        share = 0f
        state = UpdateState.Loading(release)
        start {
            state = try {
                UpdateState.Ready(release, withContext(Dispatchers.IO) { download(release) { ensureActive() } })
            } catch (e: Damaged) {
                UpdateState.Failed(tr("The download did not arrive whole."), release)
            } catch (e: IOException) {
                UpdateState.Failed(tr("The download page did not answer. Check that the phone is on the internet."), release)
            }
            if (onScreen) install()
        }
    }

    /** Android's installer, with the APK. It asks the player, also to let this app install others the first time. */
    fun install() {
        val ready = state as? UpdateState.Ready ?: return
        if (!ready.file.exists()) return load()   // the phone needed the room
        val apk = FileProvider.getUriForFile(context, "${context.packageName}.update", ready.file)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(apk, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            state = UpdateState.Failed(tr("This phone did not open its installer."), ready.release)
        }
    }

    fun retry() = if (release != null) load() else look(asks = true)

    /** Not now: whatever is going on stops. What was found stays in the settings. */
    fun close() {
        wanted = false
        asked = false
        val s = state
        later = release?.version
        if (s == UpdateState.Looking || s is UpdateState.Loading) job?.cancel()
        if (s !is UpdateState.Ready) state = release?.let { UpdateState.Found(it) } ?: UpdateState.Idle
    }

    /** A game came on the screen: what the player asked for in the settings waits for the games screen, as the rest does. */
    fun stepBack() { asked = false }

    /** One thing at a time: what ran before has let go of the file. */
    private fun start(work: suspend CoroutineScope.() -> Unit) {
        val before = job
        job = scope.launch {
            before?.cancelAndJoin()
            work()
        }
    }

    private class Damaged : IOException()

    private fun file(release: Release) = File(folder, "NX-Pad-${release.version}.apk")

    /** The APK, when an earlier download left it whole. */
    private fun kept(release: Release) = file(release).takeIf { it.length() == release.size && it.inputStream().use(::sha256) == release.sha256 }

    /** Earlier versions' downloads go. */
    private fun clean(release: Release?) {
        folder.listFiles()?.filter { release == null || it != file(release) }?.forEach { it.delete() }
    }

    private fun download(release: Release, check: () -> Unit): File {
        folder.mkdirs()
        val part = File(folder, "part")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        open(release.url).use { from ->
            part.outputStream().use { to ->
                val some = ByteArray(1 shl 15)
                while (true) {
                    val n = from.read(some)
                    check()
                    if (n < 0) break
                    size += n
                    if (size > release.size) throw Damaged()
                    digest.update(some, 0, n)
                    to.write(some, 0, n)
                    share = size.toFloat() / release.size
                }
            }
        }
        if (size != release.size || hex(digest.digest()) != release.sha256) {
            part.delete()
            throw Damaged()
        }
        return file(release).also { if (!part.renameTo(it)) throw IOException("rename") }
    }

    companion object {
        /** Where this app is published (the download page: https://manuekle.github.io/nxnative/). */
        const val RELEASES = "https://api.github.com/repos/Manuekle/nxnative/releases?per_page=100"
        const val DOWNLOADS = "https://github.com/Manuekle/nxnative/releases/download/"
        const val LARGEST = 100_000_000L
        /** SHA-256 of the certificate the published APKs are signed with (apksigner verify --print-certs). */
        private const val KEY = "f1ee0cf267205ce2134b769b813e7c1f549b1cec3c15fb82fa7d9ef9f7ab9193"
        private const val HOUR = 3_600_000L

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        private fun sha256(from: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val some = ByteArray(1 shl 15)
            while (true) {
                val n = from.read(some)
                if (n < 0) return hex(digest.digest())
                digest.update(some, 0, n)
            }
        }

        @SuppressLint("PackageManagerGetSignatures")   // its own, and only on phones without the newer call
        private fun signer(context: Context): String? = runCatching {
            val manager = context.packageManager
            val keys = if (Build.VERSION.SDK_INT >= 28) manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
                else @Suppress("DEPRECATION") manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            keys?.singleOrNull()?.toByteArray()?.inputStream()?.use(::sha256)
        }.getOrNull()

        /** Says no more about the phone than that NX Pad asks. */
        private fun fromWeb(address: String): InputStream {
            val link = URL(address).openConnection() as HttpURLConnection
            link.connectTimeout = 10_000
            link.readTimeout = 15_000
            link.setRequestProperty("User-Agent", "NX-Pad")
            if (link.responseCode != 200) {
                link.disconnect()
                throw IOException("HTTP ${link.responseCode}")
            }
            return link.inputStream
        }
    }
}
