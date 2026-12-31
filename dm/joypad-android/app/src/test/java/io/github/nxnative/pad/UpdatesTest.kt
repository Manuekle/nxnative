package io.github.nxnative.pad

import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.app.PadApplication
import io.github.nxnative.pad.app.Release
import io.github.nxnative.pad.app.RootView
import io.github.nxnative.pad.app.UpdateState
import io.github.nxnative.pad.app.Updates
import io.github.nxnative.pad.model.Words
import io.github.nxnative.pad.ui.Page
import io.github.nxnative.pad.ui.Pages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.CountDownLatch

/** A newer version, from GitHub's list to Android's installer; GitHub is a function here. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w844dp-h390dp-land-xhdpi")
class UpdatesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<PadApplication>()
    private val apk = ByteArray(200_000) { (it * 7).toByte() }
    private val asked = mutableListOf<String>()
    private var web: (String) -> InputStream = { if (it == Updates.RELEASES) list("0.6.4", "0.6.10", "0.6.9").byteInputStream() else apk.inputStream() }

    private fun entry(version: String, tag: String = "nx-pad-v$version-android", url: String = "${Updates.DOWNLOADS}$tag/NX-Pad-$version-android.apk", more: String = ""): String {
        val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
        return """{"tag_name":"$tag","draft":false,"prerelease":false$more,"assets":[{"name":"SHA256SUMS.txt","size":91},
            {"name":"NX-Pad-$version-android.apk","size":${apk.size},"digest":"sha256:$sha","browser_download_url":"$url"}]}"""
    }

    private fun list(vararg versions: String) = versions.joinToString(",", "[", "]") { entry(it) }

    private fun updates(version: String = "0.6.5", published: Boolean = true) = Updates(app, version, published) { synchronized(asked) { asked += it }; web(it) }

    /** Each test has a folder of its own, which the provider would keep from the one before. */
    @Before fun forgetTheFolder() {
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null).let { (it as MutableMap<*, *>).clear() }
    }

    /** Until the other thread's work has come back to this one. */
    private fun until(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 8000
        while (!what() && System.currentTimeMillis() < end) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(what())
        compose.waitForIdle()
    }

    private fun picture(name: String) {
        compose.waitForIdle()
        val dir = File(System.getProperty("nxpad.screens")!!).apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun theNewestOneForAndroid() {
        assertEquals("0.6.10", Release.newest(list("0.6.4", "0.6.10", "0.6.9"))!!.version)
        // The iPhone app's, the packer's, one not out yet, one from elsewhere and one without a digest
        val others = listOf(entry("0.9.0", tag = "nx-pad-v0.9.0"), entry("1.0.2", tag = "gui-v1.0.2"), entry("0.9.1", more = ""","prerelease":true"""),
            entry("0.9.2", url = "https://example.com/NX-Pad-0.9.2-android.apk"), entry("0.9.3").replace("sha256:", "md5:"), """{"tag_name":"nx-pad-v0.9.4-android"}""")
        assertNull(Release.newest(others.joinToString(",", "[", "]")))
        assertEquals("0.6.4", Release.newest((others + entry("0.6.4")).joinToString(",", "[", "]"))!!.version)
        assertEquals(605, Release.code("0.6.5"))
    }

    /** The app finds it by itself, says so on the games screen, downloads it and opens the installer with it. */
    @Test fun saidDownloadedAndGivenToTheInstaller() {
        val updates = updates()
        val model = AppModel(app, app.phone, updates)
        val pages = Pages()
        compose.setContent { RootView(model, pages = pages) }
        updates.look()
        until { updates.state is UpdateState.Found }
        compose.onNodeWithText("NX Pad 0.6.10 is out").assertExists()
        picture("update-found")
        // Not over a game
        compose.runOnUiThread { model.startOffline() }
        compose.onNodeWithText("NX Pad 0.6.10 is out").assertDoesNotExist()
        compose.runOnUiThread { model.leave() }
        // Put off, it is not said again by itself, and stays in the settings
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("NX Pad 0.6.10 is out").assertDoesNotExist()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofHours(2))
        updates.look()
        until { asked.size == 2 }
        until { updates.state is UpdateState.Found }
        assertFalse(updates.wanted)
        compose.runOnUiThread { pages.open(Page.Settings) }
        compose.onNodeWithText("Update to NX Pad 0.6.10").performScrollTo()
        picture("update-settings")
        compose.onNodeWithText("Update to NX Pad 0.6.10").performClick()
        until { updates.state is UpdateState.Found }
        val go = CountDownLatch(1)
        val half = CountDownLatch(1)
        web = { object : InputStream() {
            private val from = apk.inputStream()
            override fun read() = from.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (from.available() < apk.size / 2) { half.countDown(); go.await() }
                return from.read(b, off, len)
            }
        } }
        compose.onNodeWithText("Update").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        half.await()
        assertTrue(updates.share in 0.5f..0.9f)
        compose.onNodeWithText("Downloading NX Pad 0.6.10…").assertExists()
        picture("update-loading")
        assertNull(shadowOf(app).nextStartedActivity)
        go.countDown()
        until { updates.state is UpdateState.Ready }
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("io.github.nxnative.pad.update", intent.data!!.authority)
        assertArrayEquals(apk, app.contentResolver.openInputStream(intent.data!!)!!.use { it.readBytes() })
        // The player said no to Android, or it closed the app to change its setting: the file is still here
        picture("update-ready")
        compose.onNodeWithText("Install").performClick()
        assertEquals(intent.data, shadowOf(app).nextStartedActivity.data)
        val again = updates()
        web = { list("0.6.10").byteInputStream() }
        again.look()
        until { again.state is UpdateState.Ready }
        // Updated: its file goes
        val updated = updates("0.6.10")
        updated.look(asks = true)
        until { updated.state == UpdateState.Current }
        assertEquals(emptyList<String>(), File(app.cacheDir, "update").list()!!.toList())
    }

    @Test fun whatGoesWrongIsSaidOnlyWhenAsked() {
        val updates = updates()
        val model = AppModel(app, app.phone, updates)
        compose.setContent { RootView(model) }
        web = { throw IOException("no internet") }
        updates.look()
        until { asked.size == 1 }
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(updates.wanted)
        compose.runOnUiThread { updates.look(asks = true) }
        until { updates.state is UpdateState.Failed }
        compose.onNodeWithText("The download page did not answer. Check that the phone is on the internet.").assertExists()
        // The page is back, but the file comes changed, then cut short
        web = { if (it == Updates.RELEASES) list("0.6.10").byteInputStream() else apk.copyOf().also { b -> b[5] = 0 }.inputStream() }
        compose.onNodeWithText("Try again").performClick()
        until { updates.state is UpdateState.Found }
        compose.onNodeWithText("Update").performClick()
        until { updates.state is UpdateState.Failed }
        compose.onNodeWithText("The download did not arrive whole.").assertExists()
        picture("update-failed")
        web = { apk.copyOf(apk.size / 2).inputStream() }
        compose.onNodeWithText("Try again").performClick()
        until { updates.state is UpdateState.Failed }
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(emptyList<String>(), File(app.cacheDir, "update").list()!!.toList())
        web = { apk.inputStream() }
        compose.onNodeWithText("Try again").performClick()
        until { updates.state is UpdateState.Ready }
        assertEquals(Intent.ACTION_VIEW, shadowOf(app).nextStartedActivity.action)
    }

    /** An app built with another key could not take the published APK: it neither looks nor offers to. */
    @Test fun aBuildOfOnesOwnDoesNotLook() {
        assertFalse(app.model.updates.published)
        val updates = updates(published = false)
        updates.look()
        updates.look(asks = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<String>(), asked)
        assertEquals(UpdateState.Idle, updates.state)
        assertFalse(updates.wanted)
    }

    @Test fun spanish() {
        val catalog = File("../../joypad/Resources/Localizable.xcstrings").readText()
        Words.load(catalog, "es")
        try {
            val updates = updates()
            val model = AppModel(app, app.phone, updates)
            compose.setContent { RootView(model) }
            updates.look()
            until { updates.state is UpdateState.Found }
            compose.onNodeWithText("Ya salió NX Pad 0.6.10").assertExists()
            picture("update-spanish")
        } finally {
            Words.load(catalog, "en")
        }
    }
}
