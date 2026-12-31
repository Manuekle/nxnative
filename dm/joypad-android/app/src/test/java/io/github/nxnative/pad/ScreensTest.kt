package io.github.nxnative.pad

import android.graphics.Bitmap
import android.os.Looper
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
import io.github.nxnative.pad.layout.PadAction
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.link.Endpoint
import io.github.nxnative.pad.link.HostBrowser
import io.github.nxnative.pad.link.LinkStatus
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.link.WireWriter
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.ButtonTweak
import io.github.nxnative.pad.model.CameraArea
import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadCustom
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.PairStore
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.ProfileStore
import io.github.nxnative.pad.model.ProfileUse
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.Vec3
import io.github.nxnative.pad.model.Words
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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

    private fun host(name: String, game: String, tid: String, mac: Long, port: Int = 9) = HostBrowser.Host.of(name, java.net.InetAddress.getByName("127.0.0.1"), port,
        mapOf("game" to game.toByteArray(), "tid" to tid.toByteArray(), "mac" to "%016x".format(mac).toByteArray(), "host" to "Studio Mac".toByteArray()))

    @Test fun games() {
        show()
        picture("connect-empty")
        assertTrue(model.updates.version, Regex("""\d+\.\d+\.\d+""").matches(model.updates.version))
        compose.onNodeWithText("NX Pad ${model.updates.version}").assertExists()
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
        // The first time, the player picks the controller for it
        assertEquals(mk8, model.choosing)
        picture("chooser")
        compose.onNodeWithText("Default").performClick()
        compose.waitForIdle()
        assertNull(model.choosing)
        assertEquals(ProfileUse.STANDARD, model.profiles.use(mk8.key))
        assertEquals(PadMode.PAIR, model.mode)
        compose.runOnUiThread { model.pick(ProfileUse.GAME, mk8) }
        assertEquals(PadMode.RIGHT, model.mode)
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

    /** A game that is off the network but answers is played on; it is let go once it is silent too. */
    @Test fun aGameThatStillAnswersIsKept() {
        val heard = CopyOnWriteArrayList<Int>()
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        fun kind(p: DatagramPacket) = p.data[5].toInt() and 0xff
        val game = Thread {
            val p = DatagramPacket(ByteArray(2048), 2048)
            while (true) {
                p.length = p.data.size
                try { socket.receive(p) } catch (_: IOException) { return@Thread }
                heard += kind(p)
                val answer = when (kind(p)) {
                    Wire.HELLO -> WireWriter(Wire.WELCOME, 1).run { u8(1); u8(3); u8(0); u8(0); string("Test Game", 32); data() }
                    Wire.PING -> WireWriter(Wire.PONG, 2).run { bytes(p.data.copyOfRange(12, 20)); data() }
                    else -> continue
                }
                socket.send(DatagramPacket(answer, answer.size, p.socketAddress))
            }
        }.apply { isDaemon = true; start() }
        /** The phone's clock goes on by [ms], its link's thread keeping up. */
        fun pass(ms: Int) = repeat(ms / 100) {
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            Thread.sleep(15)
        }
        show()
        compose.runOnUiThread {
            model.store.add(7, "Studio Mac", ByteArray(32) { 1 })
            model.browser.update(listOf(host("a", "Test Game", "0100000000000001", 7, socket.localPort)).associateBy { it.id })
        }
        val end = System.currentTimeMillis() + 8000
        while (model.status != LinkStatus.Connected && System.currentTimeMillis() < end) pass(100)
        assertEquals(LinkStatus.Connected, model.status)
        compose.runOnUiThread { model.browser.update(emptyMap()) }
        pass(6000)
        assertEquals(LinkStatus.Connected, model.status)
        assertEquals(AppModel.Screen.CONTROLLER, model.screen)
        assertFalse(Wire.BYE in heard)
        socket.close()
        game.join()
        pass(9000)
        assertTrue(model.sessions.isEmpty())
        assertEquals(AppModel.Screen.CONNECT, model.screen)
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
        compose.onNodeWithText("Add and more").performClick()
        picture("editor-add")
        compose.onNodeWithText("A camera area").performClick()
        compose.onNodeWithText("What it does").performClick()
        compose.onNodeWithText("Flip up and down").performClick()
        picture("camera-area")
        assertEquals(CameraArea(flipY = true), custom().camera)
        compose.runOnUiThread { pages.back() }
        picture("editor-camera")
        compose.onNodeWithText("Add and more").performClick()
        compose.onNodeWithText("A shift button").performClick()
        picture("key-options-shift")
        val fn = custom().extras.single()
        assertEquals(true, fn.shift)
        compose.onNodeWithText("Presses").assertDoesNotExist()
        compose.runOnUiThread { pages.back(); pages.open(Page.Keys(game, PadMode.PAIR, KeyTarget.Buttons(listOf(PadButton.R)))) }
        compose.onNodeWithText("While Shift is held").performScrollTo().performClick()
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
        assertFalse(model.profiles.settings(game).custom(PadMode.PAIR) != PadCustom())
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

    @Test @Config(qualifiers = "w390dp-h844dp-port-xhdpi") fun uprightJoyCon() {
        val stands = mutableListOf<Boolean>()
        compose.setContent { RootView(model, onStand = { upright, _ -> stands += upright }, pages = pages) }
        val jamboree = BuiltInProfile.named("0100965017338000")!!.let { ProfileScope.Game(it.id, it.title) }
        compose.waitForIdle()
        assertEquals("the games screen lies down", listOf(false), stands)
        for (mode in listOf(PadMode.LEFT_UP, PadMode.RIGHT_UP)) {
            compose.runOnUiThread {
                model.profiles.setMode(mode, jamboree)
                model.startOffline(jamboree)
            }
            compose.waitForIdle()
            assertEquals(mode, model.mode)
            assertTrue(stands.last())
            picture("controller-upright-${mode.side!!.id}")
            // The button on the right of the cluster is the one on the right of the Joy-Con
            val face = surface().tracker.layout.controls.first { it.id == "cluster.face" }.center
            val u = surface().tracker.layout.unit
            touch(MotionEvent.ACTION_DOWN, Pt(face.x + 50 * u, face.y))
            assertEquals(setOf<PadKey>(PadKey.Button(if (mode == PadMode.LEFT_UP) PadButton.RIGHT else PadButton.A)), model.frame.keys)
            touch(MotionEvent.ACTION_UP, Pt(face.x + 50 * u, face.y))
            compose.runOnUiThread { model.leave() }
            compose.waitForIdle()
            assertFalse(stands.last())
        }
        // The switch under the Joy-Cons, and the layout editor over a sideways controller
        compose.runOnUiThread { model.startOffline(jamboree) }
        compose.waitForIdle()
        compose.runOnUiThread { pages.open(Page.Menu) }
        picture("menu-upright")
        compose.onNodeWithText("Upright, with the phone standing up").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(PadMode.RIGHT, model.mode)
        assertFalse(stands.last())
        compose.runOnUiThread { pages.close(); pages.open(Page.Editor(jamboree, PadMode.RIGHT_UP)) }
        compose.waitForIdle()
        assertTrue(stands.last())
        picture("editor-upright")
        compose.runOnUiThread { pages.close() }
        compose.waitForIdle()
        assertFalse(stands.last())
        compose.runOnUiThread { model.leave() }
    }

    /** The wings: the key turns them on, each side's key flaps its own, and other games have none. */
    @Test fun wingsForTheFlight() {
        show()
        val jamboree = BuiltInProfile.named("0100965017338000")!!.let { ProfileScope.Game(it.id, it.title) }
        compose.runOnUiThread { model.startOffline(mk8) }
        compose.waitForIdle()
        assertNull(surface().tracker.layout.control(PadAction.FLY))
        compose.runOnUiThread { model.leave(); model.startOffline(jamboree) }
        compose.waitForIdle()
        fun tap(p: Pt) { touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); compose.waitForIdle() }
        assertFalse(model.flying)
        tap(surface().tracker.layout.control(PadAction.FLY)!!.center)
        assertTrue(model.flying)
        picture("controller-wings")
        for (side in Side.entries) {
            val key = surface().tracker.layout.controls.first { it.id == "extra.wing.${side.id}" }.center
            touch(MotionEvent.ACTION_DOWN, key)
            assertEquals(setOf(PadKey.wing(side)), model.frame.keys)
            touch(MotionEvent.ACTION_UP, key)
        }
        tap(surface().tracker.layout.control(PadAction.FLY)!!.center)
        assertFalse(model.flying)
        assertTrue(surface().tracker.layout.controls.any { it.id == "cluster.dpad" })
        compose.runOnUiThread { model.leave() }
    }

    /**
     * Switch Sports takes a pair or one upright Joy-Con, and asks for the other half without end when it gets half a pair: whatever the
     * player holds the phone as, it gets a whole pair while it takes only pairs, and the one Joy-Con once it takes that.
     */
    @Test @Config(qualifiers = "w390dp-h844dp-port-xhdpi") fun oneJoyConPlaysAPairsGame() {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        /** What the game says it takes: styles and hold. */
        val takes = AtomicReference(0x6 to 2)
        /** The last input: sides, left buttons, left stick up, right buttons, right stick up. */
        val got = AtomicReference<List<Int>>()
        val halves = AtomicInteger()
        val game = Thread {
            val p = DatagramPacket(ByteArray(2048), 2048)
            var told: Pair<Int, Int>? = null
            fun send(data: ByteArray) = socket.send(DatagramPacket(data, data.size, p.socketAddress))
            while (true) {
                p.length = p.data.size
                try { socket.receive(p) } catch (_: IOException) { return@Thread }
                val body = ByteBuffer.wrap(p.data).order(ByteOrder.LITTLE_ENDIAN)
                when (p.data[5].toInt() and 0xff) {
                    Wire.HELLO -> {
                        send(WireWriter(Wire.WELCOME, 1).run { u8(1); u8(p.data[20].toInt()); u8(0); u8(0); string("Sports", 32); data() })
                        told = null
                    }
                    Wire.PING -> send(WireWriter(Wire.PONG, 2).run { bytes(p.data.copyOfRange(12, 20)); data() })
                    Wire.INPUT -> {
                        val sides = p.data[20].toInt()
                        if (told?.first == 0x6 && sides != 3) halves.incrementAndGet()
                        got.set(listOf(sides, body.getInt(24), body.getShort(30).toInt(), body.getInt(32), body.getShort(38).toInt()))
                    }
                }
                val now = takes.get()
                if (now != told) {
                    told = now
                    send(WireWriter(Wire.GAME, 3).run { u8(4); u8(0); u8(1); u8(1); u8(1); u8(now.second); u16(0); u32(now.first); data() })
                }
            }
        }.apply { isDaemon = true; start() }
        fun until(what: String, f: () -> Boolean) {
            val end = System.currentTimeMillis() + 8000
            while (!f()) {
                assertTrue("waited for $what: ${got.get()}, ${model.mode}", System.currentTimeMillis() < end)
                shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
        }
        fun key(id: String): Pt {
            compose.waitForIdle()
            return surface().tracker.layout.controls.first { it.id == id }.center
        }
        fun sides() = got.get()?.get(0)
        show()
        compose.runOnUiThread {
            model.store.add(8, "Studio Mac", ByteArray(32) { 1 })
            model.browser.update(listOf(host("s", "Nintendo Switch Sports", "0100D2F00D5C0000", 8, socket.localPort)).associateBy { it.id })
        }
        until("the pair") { sides() == 3 && model.active?.info?.styles == 0x6L }
        compose.runOnUiThread { model.pick(ProfileUse.GAME, model.scope as ProfileScope.Game) }
        halves.set(0)
        // The big key under the thumb is both halves' trigger, and the screen stays the upright Joy-Con
        assertEquals(PadMode.RIGHT_UP, model.mode)
        touch(MotionEvent.ACTION_DOWN, key("key.zr"))
        until("the trigger") { got.get()[1] == 1 shl PadButton.ZL.bit!! && got.get()[3] == 1 shl PadButton.ZR.bit!! }
        touch(MotionEvent.ACTION_UP, key("key.zr"))
        until("its release") { got.get()[1] == 0 && got.get()[3] == 0 }

        // Every other way to hold it, one after the other
        for (mode in listOf(PadMode.LEFT_UP, PadMode.LEFT, PadMode.RIGHT, PadMode.PAIR, PadMode.RIGHT_UP)) {
            compose.runOnUiThread { model.choose(mode) }
            until("$mode") { model.mode == mode }
            repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); Thread.sleep(15) }
            assertEquals("$mode", mode, model.mode)
            assertEquals("$mode", 3, sides())
        }
        assertEquals("half a pair for a game that takes whole ones", 0, halves.get())

        // One Joy-Con each, then soccer's pair, then one each again
        takes.set(0x1a to 1)
        until("one Joy-Con") { sides() == 2 }
        assertEquals(PadMode.RIGHT_UP, model.mode)
        // A key held meanwhile stays held, though the finger does not move
        touch(MotionEvent.ACTION_DOWN, key("key.zr"))
        until("the trigger of one") { got.get()[3] == 1 shl PadButton.ZR.bit!! }
        takes.set(0x6 to 2)
        until("the pair again") { sides() == 3 }
        until("the held trigger") { got.get()[1] == 1 shl PadButton.ZL.bit!! && got.get()[3] == 1 shl PadButton.ZR.bit!! }
        touch(MotionEvent.ACTION_UP, key("key.zr"))
        takes.set(0x1a to 1)
        until("one Joy-Con again") { sides() == 2 }
        assertEquals(PadMode.RIGHT_UP, model.mode)
        compose.runOnUiThread { model.browser.update(emptyMap()) }
        socket.close()
        game.join()
        until("the end") { model.sessions.isEmpty() }
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-xhdpi") fun switchSportsUpright() {
        val catalog = app.assets.open("Localizable.xcstrings").use { it.readBytes().toString(Charsets.UTF_8) }
        val games = app.assets.open("games.json").use { it.readBytes().toString(Charsets.UTF_8) }
        val english = BuiltInProfile.all
        show()
        try {
            for (language in listOf("en", "es")) {
                Words.load(catalog, language)
                BuiltInProfile.all = BuiltInProfile.load(games, language)
                val sports = BuiltInProfile.named("0100D2F00D5C0000")!!.let { ProfileScope.Game(it.id, it.title) }
                for (mode in listOf(PadMode.LEFT_UP, PadMode.RIGHT_UP)) {
                    compose.runOnUiThread {
                        model.profiles.setMode(mode, sports)
                        model.startOffline(sports)
                    }
                    picture("$language-sports-${mode.id}")
                    val layout = surface().tracker.layout
                    val shown = layout.controls.filter { !it.hidden && !it.isArea }
                    for (a in shown) for (b in shown) if (a.id < b.id) assertTrue("${a.id} lies on ${b.id}",
                        kotlin.math.abs(a.center.x - b.center.x) >= a.halfSize.w + b.halfSize.w || kotlin.math.abs(a.center.y - b.center.y) >= a.halfSize.h + b.halfSize.h)
                    compose.runOnUiThread { model.leave() }
                }
            }
        } finally {
            Words.load(catalog, "en")
            BuiltInProfile.all = english
        }
    }

    @Test fun lockKeyHoldsThroughTheSurface() {
        show()
        compose.runOnUiThread { model.startOffline(mk8) }
        compose.waitForIdle()
        fun control(id: String) = surface().tracker.layout.controls.first { it.id == id }.center
        fun tap(at: Pt) {
            touch(MotionEvent.ACTION_DOWN, at)
            touch(MotionEvent.ACTION_UP, at)
        }
        val go = PadKey.Button(PadButton.X)
        tap(control("action.lock"))
        assertEquals("one tap keeps Go held", setOf<PadKey>(go), model.frame.keys)
        assertEquals(setOf<PadKey>(go), model.frame.locked)
        picture("controller-locked")
        tap(control("key.rightSR"))
        assertEquals("another key does not let it go", setOf<PadKey>(go), model.frame.keys)
        tap(control("action.lock"))
        assertTrue(model.frame.keys.isEmpty())
        // The default controller locks whichever key is pressed next
        compose.runOnUiThread { model.pick(ProfileUse.STANDARD, mk8) }
        assertEquals(PadMode.PAIR, model.mode)
        tap(control("action.lock"))
        assertTrue(model.frame.arming)
        picture("controller-arming")
        tap(control("key.zr"))
        assertEquals(setOf<PadKey>(PadKey.Button(PadButton.ZR)), model.frame.locked)
        picture("controller-locked-zr")
        tap(control("key.zr"))
        assertTrue(model.frame.locked.isEmpty())
        compose.runOnUiThread { model.pick(ProfileUse.GAME, mk8) }
        compose.waitForIdle()   // its layout is on the surface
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
        // From the menu: the player's own controller starts from the game's
        compose.runOnUiThread { pages.open(Page.Menu) }
        compose.onNodeWithText("Change the buttons…").performClick()
        compose.waitForIdle()
        assertEquals(ProfileUse.CUSTOM, model.profiles.use(mk8.key))
        assertEquals(listOf(Page.Menu, Page.Editor(mk8, PadMode.RIGHT)), pages.stack.toList())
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
        compose.onNodeWithText("Add and more").performClick()
        compose.onNodeWithText("Another button").performClick()
        compose.onNodeWithText("Presses").performClick()
        picture("pick")
        compose.onNodeWithText("Shake the controller").performClick()
        compose.onNodeWithText("Name").performTextInput("Trick jump now")
        picture("key-options")
        compose.onNodeWithText("Done").performClick()
        compose.runOnUiThread { pages.open(Page.Keys(mk8, PadMode.RIGHT, KeyTarget.Buttons(listOf(PadButton.Y, PadButton.X, PadButton.A, PadButton.B)))) }
        picture("key-list")
        compose.runOnUiThread { pages.close() }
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
        picture("profile-custom")
        // The game's own again, and the player's kept beside it
        compose.runOnUiThread { model.pick(ProfileUse.GAME, mk8) }
        assertEquals(before, surfaceAfter { control("key.r") })
        assertTrue(model.profiles.hasOwn(mk8.key))
        compose.onNodeWithText("Change the buttons…").performScrollTo().performClick()
        picture("question")
        compose.onNodeWithText("Change mine").performClick()
        assertEquals(tweak, model.profiles.settings(mk8).custom(PadMode.RIGHT).layout["key.r"])
        compose.runOnUiThread { pages.back() }
        compose.onNodeWithText("Delete my controller for this game").performScrollTo().performClick()
        compose.onNodeWithText("Delete it").performClick()
        assertFalse(model.profiles.hasOwn(mk8.key))
        assertEquals(ProfileUse.GAME, model.profiles.use(mk8.key))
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
        compose.onNodeWithText("Add and more").performClick()
        compose.onNodeWithText("The Switch's touch screen").performClick()
        assertTrue(custom().touchScreen)
        picture("editor-touch-screen")
        compose.onNodeWithText("Add and more").performClick()
        compose.onNodeWithText("Move a stick by tilting the phone").performScrollTo().performClick()
        compose.onNodeWithText("Move a stick with the phone").performClick()
        compose.onNodeWithText("Aim").performClick()
        compose.onNodeWithText("When").performClick()
        compose.onNodeWithText("While ZL is held").performScrollTo().performClick()
        picture("motion-stick")
        assertEquals(GyroStick(GyroStick.Style.AIM, hold = "zl"), custom().gyro)
        compose.runOnUiThread { pages.back(); pages.open(Page.Keys(game, PadMode.PAIR, KeyTarget.Buttons(listOf(PadButton.R)))) }
        compose.onNodeWithText("It works").performClick()
        compose.onNodeWithText("Turbo").performClick()
        compose.onNodeWithText("Presses with it").performScrollTo().performClick()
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
        compose.onNodeWithText("Add and more").performClick()
        compose.onNodeWithText("Put everything back").performScrollTo().performClick()
        compose.onNodeWithText("Put them back").performClick()
        assertFalse(model.profiles.settings(game).custom(PadMode.PAIR) != PadCustom())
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

    @Test fun spanish() {
        val catalog = app.assets.open("Localizable.xcstrings").use { it.readBytes().toString(Charsets.UTF_8) }
        val games = app.assets.open("games.json").use { it.readBytes().toString(Charsets.UTF_8) }
        val english = BuiltInProfile.all
        Words.load(catalog, "es")
        BuiltInProfile.all = BuiltInProfile.load(games, "es")
        try {
            show()
            picture("es-connect")
            compose.runOnUiThread { model.startOffline(mk8) }
            picture("es-controller")
            compose.runOnUiThread { pages.open(Page.Menu) }
            picture("es-menu")
            compose.runOnUiThread { pages.close(); pages.open(Page.Editor(mk8, PadMode.RIGHT)) }
            compose.waitForIdle()
            val density = compose.activity.resources.displayMetrics.density
            val lock = surface().tracker.layout.controls.first { it.id == "action.lock" }.center
            compose.onRoot().performTouchInput {
                down(androidx.compose.ui.geometry.Offset((lock.x * density).toFloat(), (lock.y * density).toFloat()))
                up()
            }
            picture("es-editor")
            compose.runOnUiThread { pages.open(Page.Keys(mk8, PadMode.RIGHT, KeyTarget.Buttons(listOf(PadButton.X)))) }
            picture("es-key")
            compose.runOnUiThread { pages.close(); pages.open(Page.Profile(mk8)) }
            picture("es-profile")
            compose.runOnUiThread { model.leave() }
        } finally {
            Words.load(catalog, "en")
            BuiltInProfile.all = english
        }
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
