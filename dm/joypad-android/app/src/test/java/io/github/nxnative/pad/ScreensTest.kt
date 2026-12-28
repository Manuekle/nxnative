package io.github.nxnative.pad

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.app.PadApplication
import io.github.nxnative.pad.app.RootView
import io.github.nxnative.pad.input.MotionProbe
import io.github.nxnative.pad.input.MotionSource
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.link.Endpoint
import io.github.nxnative.pad.link.HostBrowser
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.ButtonTweak
import io.github.nxnative.pad.model.CameraArea
import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.PairStore
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.ProfileStore
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.Vec3
import io.github.nxnative.pad.ui.KeyTarget
import io.github.nxnative.pad.ui.MotionTestContent
import io.github.nxnative.pad.ui.Page
import io.github.nxnative.pad.ui.Pages
import io.github.nxnative.pad.ui.TouchSurfaceView
import io.github.nxnative.pad.ui.WiiStripes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Every screen as the phone draws it, driven as a player would; the pictures go to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w844dp-h390dp-land-xhdpi")
class ScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<PadApplication>()
    private val model get() = app.model
    private val pages = Pages()
    private val mk8 = BuiltInProfile.named("0100152000022000")!!.let { ProfileScope.Game(it.id, it.title) }

    private fun show() = compose.setContent { RootView(model, pages = pages) }

    private fun picture(name: String) {
        compose.waitForIdle()
        val dir = File(System.getProperty("nxpad.screens")!!).apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun surface(): TouchSurfaceView {
        fun find(v: View): TouchSurfaceView? = v as? TouchSurfaceView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(compose.activity.window.decorView)!!
    }

    private fun touch(action: Int, at: Pt) {
        val density = compose.activity.resources.displayMetrics.density
        val now = SystemClock.uptimeMillis()
        compose.runOnUiThread { surface().dispatchTouchEvent(MotionEvent.obtain(now, now, action, (at.x * density).toFloat(), (at.y * density).toFloat(), 0)) }
        compose.waitForIdle()
    }

    private fun host(name: String, game: String, tid: String, mac: Long) = HostBrowser.Host.of(name, java.net.InetAddress.getByName("127.0.0.1"), 9,
        mapOf("game" to game.toByteArray(), "tid" to tid.toByteArray(), "mac" to "%016x".format(mac).toByteArray(), "host" to "Studio Mac".toByteArray()))

    @Test fun games() {
        show()
        picture("connect-empty")
        compose.runOnUiThread {
            model.profiles.changeAutoJoin(false)
            model.store.add(7, "Studio Mac", ByteArray(32) { 1 })
            model.store.saw("01006A800016E000", "Super Smash Bros. Ultimate", 7, "Studio Mac")
            model.browser.update(listOf(host("a", mk8.title, mk8.key, 7), host("b", "Super Mario Galaxy 2", "0100FD8022DAA000", 9)).associateBy { it.id })
        }
        compose.onNodeWithText("Right Joy-Con · 1 to 4 players · Studio Mac").assertExists()
        compose.onNodeWithText("Studio Mac · pair once to play").assertExists()
        picture("connect-games")
        // A paired one is linked and shown at once, held as its profile says
        compose.onNodeWithText(mk8.title).performClick()
        compose.waitForIdle()
        assertEquals(AppModel.Screen.CONTROLLER, model.screen)
        assertEquals(PadMode.RIGHT, model.mode)
        assertEquals(mk8, model.scope)
        picture("controller-connecting")
        compose.runOnUiThread { model.leave() }
        // Another Mac's asks to pair
        compose.onNodeWithText("Super Mario Galaxy 2").performClick()
        compose.onNodeWithText("Pair with Studio Mac").assertExists()
        picture("pair")
        compose.onNodeWithText("Close").performClick()
        assertFalse(model.showPairing)
        // Closed games go off the list one by one or all at once; an open one is kept
        compose.runOnUiThread { model.store.saw("01008F6008C5E000", "Pokémon Violet", 7, "Studio Mac") }
        compose.onNodeWithText("Clear closed games").assertExists()
        compose.onNodeWithContentDescription("Take Pokémon Violet off the list").performScrollTo().performClick()
        compose.onNodeWithText("Pokémon Violet").assertDoesNotExist()
        compose.onNodeWithText("Clear closed games").assertDoesNotExist()
        compose.runOnUiThread { model.store.saw("01008F6008C5E000", "Pokémon Violet", 7, "Studio Mac") }
        picture("connect-closed")
        compose.onNodeWithText("Clear closed games").performScrollTo().performClick()
        assertEquals(listOf(mk8.key), PairStore(app).mac(7)!!.games.map { it.id })
    }

    @Test fun shiftCameraAndAStickThatPresses() {
        show()
        val game = ProfileScope.Game("test", "A game of many keys")
        fun custom() = model.profiles.settings(game).custom(PadMode.PAIR)
        compose.runOnUiThread {
            model.profiles.set(ProfileScope.General, { it.copy(theme = "wii", mode = PadMode.PAIR) }, { it })
            model.startOffline(game)
        }
        compose.waitForIdle()
        compose.runOnUiThread { pages.open(Page.Editor(game, PadMode.PAIR)) }
        compose.onNodeWithContentDescription("Add").performClick()
        picture("editor-add")
        compose.onNodeWithText("A camera area").performClick()
        compose.onNodeWithContentDescription("What it does").performClick()
        compose.onNodeWithText("Flip up and down").performClick()
        picture("camera-area")
        assertEquals(CameraArea(flipY = true), custom().camera)
        compose.runOnUiThread { pages.back() }
        picture("editor-camera")
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("A shift key").performClick()
        picture("key-options-shift")
        val fn = custom().extras.single()
        assertEquals(true, fn.shift)
        compose.onNodeWithText("Turbo: ten presses a second").assertDoesNotExist()
        compose.runOnUiThread { pages.back(); pages.open(Page.Keys(game, PadMode.PAIR, KeyTarget.Buttons(listOf(PadButton.R)))) }
        compose.onNodeWithText("While Shift is held").performClick()
        compose.onNodeWithText("Capture").performScrollTo().performClick()
        assertEquals(ButtonTweak(second = "capture"), custom().buttons["r"])
        compose.runOnUiThread { pages.back(); pages.open(Page.Stick(game, PadMode.PAIR, Side.LEFT)) }
        compose.onNodeWithText("Stays tilted until a tap").performClick()
        compose.onNodeWithText("Make it the direction buttons").performScrollTo().performClick()
        picture("stick-rule")
        assertEquals(StickRule(up = "up", down = "down", left = "left", right = "right", keep = true), custom().sticks["left"])
        compose.runOnUiThread { pages.close() }
        compose.waitForIdle()
        fun control(id: String) = surface().tracker.layout.controls.first { it.id == id }
        touch(MotionEvent.ACTION_DOWN, control("extra.${fn.id}").center)
        assertTrue(model.frame.shifted)
        picture("controller-shifted")
        touch(MotionEvent.ACTION_UP, control("extra.${fn.id}").center)
        val camera = control("camera").center
        touch(MotionEvent.ACTION_DOWN, camera)
        touch(MotionEvent.ACTION_MOVE, Pt(camera.x + 100, camera.y))
        assertEquals(1f, model.frame.rightStick.x, 1e-3f)
        picture("controller-camera")
        touch(MotionEvent.ACTION_UP, camera)
        assertEquals(InputFrame(), model.frame)
        assertEquals(model.profiles.games, ProfileStore(app).games)
        compose.runOnUiThread { model.profiles.resetLayout(game, PadMode.PAIR) }
        assertFalse(model.profiles.isCustomized("test"))
        compose.runOnUiThread { model.leave() }
    }

    @Test fun controllers() {
        show()
        for (g in BuiltInProfile.all) {
            val scope = ProfileScope.Game(g.id, g.title)
            compose.runOnUiThread { model.startOffline(scope) }
            assertEquals(g.mode ?: PadMode.PAIR, model.mode)
            picture("controller-" + g.title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'))
            compose.runOnUiThread { model.leave() }
        }
        for ((theme, mode) in listOf("neon" to PadMode.PAIR, "purple" to PadMode.LEFT, "wii" to PadMode.PAIR)) {
            compose.runOnUiThread {
                model.profiles.set(ProfileScope.General, { it.copy(theme = theme, mode = mode) }, { it })
                model.startOffline()
            }
            picture("controller-$theme-${mode.id}")
            compose.runOnUiThread { model.leave() }
        }
    }

    @Test fun autoKeyHoldsThroughTheSurface() {
        show()
        compose.runOnUiThread { model.startOffline(mk8) }
        compose.waitForIdle()
        val auto = surface().tracker.layout.controls.first { it.id.startsWith("extra.") }
        touch(MotionEvent.ACTION_DOWN, auto.center)
        assertEquals(setOf<PadKey>(PadKey.Extra(auto.id.removePrefix("extra."))), model.frame.keys)
        touch(MotionEvent.ACTION_UP, auto.center)
        assertTrue("a tap leaves it held", model.frame.keys.isNotEmpty())
        picture("controller-auto-held")
        touch(MotionEvent.ACTION_DOWN, auto.center)
        touch(MotionEvent.ACTION_UP, auto.center)
        assertTrue(model.frame.keys.isEmpty())
        val menu = surface().tracker.layout.controls.first { it.id == "action.menu" }.center
        touch(MotionEvent.ACTION_DOWN, menu)
        touch(MotionEvent.ACTION_UP, menu)
        assertEquals(listOf<Page>(Page.Menu), pages.stack.toList())
        picture("menu")
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        picture("settings")
        compose.onNodeWithText("Game profiles").performScrollTo().performClick()
        picture("profiles")
        compose.onNodeWithText("Super Mario Galaxy 2").performScrollTo().performClick()
        picture("profile")
        compose.onNodeWithText("Done").performClick()
        assertTrue(pages.stack.isEmpty())
    }

    @Test fun editorChangesAndKeepsTheGamesOwnController() {
        show()
        compose.runOnUiThread { model.startOffline(mk8) }
        compose.waitForIdle()
        fun control(id: String) = surface().tracker.layout.controls.first { it.id == id }
        val before = control("key.r")
        compose.runOnUiThread { pages.open(Page.Editor(mk8, PadMode.RIGHT)) }
        compose.waitForIdle()
        val density = compose.activity.resources.displayMetrics.density
        fun px(p: Pt) = androidx.compose.ui.geometry.Offset((p.x * density).toFloat(), (p.y * density).toFloat())
        compose.onRoot().performTouchInput {
            down(px(before.center))
            moveTo(px(Pt(before.center.x - 20, before.center.y + 12)))
            moveTo(px(Pt(before.center.x - 60, before.center.y + 30)))
            up()
        }
        compose.onNodeWithContentDescription("Bigger").performClick()
        compose.onNodeWithContentDescription("Bigger").performClick()
        picture("editor")
        val tweak = model.profiles.settings(mk8).custom(PadMode.RIGHT).layout["key.r"]!!
        assertEquals(1.2, tweak.scale, 1e-9)
        assertTrue("$tweak", tweak.dx < -40 && tweak.dy > 20)

        // A key added, made a shake, and named
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("A key").performClick()
        compose.onNodeWithText("Presses").performClick()
        picture("pick")
        compose.onNodeWithText("Shake the controller").performClick()
        compose.onNodeWithText("Name").performTextInput("Trick jump now")
        picture("key-options")
        compose.onNodeWithText("Done").performClick()
        compose.onAllNodesWithText("Done")[0].performClick()
        assertTrue(pages.stack.isEmpty())
        val extra = model.profiles.settings(mk8).custom(PadMode.RIGHT).extras.last()
        assertEquals(true, extra.shake)
        assertNull(extra.sends)
        assertEquals("Trick jump n", extra.label)
        compose.waitForIdle()
        assertEquals(before.center.x - 60, control("key.r").center.x, 1.0)
        picture("controller-changed")
        val shake = control("extra.${extra.id}")
        touch(MotionEvent.ACTION_DOWN, shake.center)
        assertTrue(model.motion.drain(4).isNotEmpty())   // a shake goes out without a sensor
        touch(MotionEvent.ACTION_UP, shake.center)

        // Kept on the phone, for this game only
        val again = ProfileStore(app)
        assertEquals(model.profiles.games, again.games)
        assertEquals(tweak, again.settings(mk8).custom(PadMode.RIGHT).layout["key.r"])
        assertTrue(again.settings("0100FD8022DAA000").custom(PadMode.RIGHT).layout.isEmpty())
        compose.runOnUiThread { pages.open(Page.Profile(mk8)) }
        compose.onNodeWithText("Back to NX Pad's profile for this game").performScrollTo().performClick()
        picture("question")
        compose.onNodeWithText("Undo my changes").performClick()
        assertFalse(model.profiles.isCustomized(mk8.key))
        assertEquals(before, surfaceAfter { control("key.r") })
    }

    @Test fun touchScreenTurboAndAStickThePhoneMoves() {
        show()
        val game = ProfileScope.Game("test", "A touch game")
        fun custom() = model.profiles.settings(game).custom(PadMode.PAIR)
        compose.runOnUiThread {
            model.profiles.set(ProfileScope.General, { it.copy(theme = "wii", mode = PadMode.PAIR) }, { it })
            model.startOffline(game)
        }
        compose.waitForIdle()
        compose.runOnUiThread { pages.open(Page.Editor(game, PadMode.PAIR)) }
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("The Switch's touch screen").performClick()
        assertTrue(custom().touchScreen)
        picture("editor-touch-screen")
        compose.onNodeWithContentDescription("Move a stick with the phone").performClick()
        compose.onNodeWithText("Move a stick with the phone").performClick()
        compose.onNodeWithText("Aim").performClick()
        compose.onNodeWithText("When").performClick()
        compose.onNodeWithText("While ZL is held").performScrollTo().performClick()
        picture("motion-stick")
        assertEquals(GyroStick(GyroStick.Style.AIM, hold = "zl"), custom().gyro)
        compose.runOnUiThread { pages.back(); pages.open(Page.Keys(game, PadMode.PAIR, KeyTarget.Buttons(listOf(PadButton.R)))) }
        compose.onNodeWithText("Turbo: ten presses a second").performClick()
        compose.onNodeWithText("Presses with it").performClick()
        picture("pick-some")
        for (name in listOf("L", "ZR")) compose.onNode(hasText(name) and hasAnyAncestor(hasScrollAction())).performScrollTo().performClick()   // the controller below has them too
        picture("pick-some")
        compose.onAllNodesWithText("Done")[1].performClick()
        picture("key-options-turbo")
        assertEquals(ButtonTweak(turbo = true, also = listOf("l", "zr")), custom().buttons["r"])
        compose.runOnUiThread { pages.close() }
        compose.waitForIdle()
        val area = surface().tracker.layout.controls.first { it.id == "touchscreen" }
        touch(MotionEvent.ACTION_DOWN, Pt(area.center.x + 30, area.center.y - 20))
        assertEquals(1, model.frame.touches.size)
        picture("controller-touch-screen")
        touch(MotionEvent.ACTION_UP, area.center)
        assertTrue(model.frame.touches.isEmpty())
        assertEquals(model.profiles.games, ProfileStore(app).games)
        compose.runOnUiThread { pages.open(Page.Editor(game, PadMode.PAIR)) }
        compose.onNodeWithContentDescription("Put everything back").performClick()
        compose.onNodeWithText("Put them back").performClick()
        assertFalse(model.profiles.isCustomized("test"))
        compose.runOnUiThread { model.leave() }
    }

    private fun <T> surfaceAfter(f: () -> T): T {
        compose.waitForIdle()
        return f()
    }

    @Test fun motionTest() {
        compose.setContent {
            WiiStripes()
            MotionTestContent(model, mk8, MotionSource.Reading(Vec3(0.42f, -0.75f, -0.5f), Vec3(0.9f, -1.6f, 0.3f), 900), MotionProbe.Seen(right = true, twist = true, rate = 100)) {}
        }
        picture("motion")
    }

    @Test fun pairingsAreKept() {
        val key = ByteArray(32) { it.toByte() }
        model.store.add(-2, "Mac mini", key)
        model.store.saw(mk8.key, mk8.title, -2, "Mac mini")
        val again = PairStore(app)
        assertEquals(model.store.clientID, again.clientID)
        assertEquals(listOf("Mac mini"), again.macs.map { it.name })
        assertEquals(listOf(mk8.title), again.macs[0].games.map { it.title })
        assertTrue(key.contentEquals(again.key(-2)))
        again.forget(-2)
        assertNull(PairStore(app).key(-2))
        assertEquals(Endpoint("fe80::1", 5), Endpoint.of("[fe80::1]:5"))
    }
}
