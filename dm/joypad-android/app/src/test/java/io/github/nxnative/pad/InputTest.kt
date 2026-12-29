package io.github.nxnative.pad

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.nxnative.pad.input.Buzz
import io.github.nxnative.pad.input.BuzzPlanner
import io.github.nxnative.pad.input.MotionProbe
import io.github.nxnative.pad.input.MotionSource
import io.github.nxnative.pad.input.TiltRate
import io.github.nxnative.pad.input.TouchTracker
import io.github.nxnative.pad.layout.Insets
import io.github.nxnative.pad.layout.PadAction
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.layout.Sz
import io.github.nxnative.pad.model.CameraArea
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadCustom
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.Vec3
import io.github.nxnative.pad.ui.newKey
import io.github.nxnative.pad.ui.readQr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The fingers, the motor's commands, the motion test and the QR code: what the phone's own classes only pass on. */
class InputTest {
    private val layout = PadLayout.make(PadMode.PAIR, Sz(844.0, 390.0), Insets(0.0, 47.0, 21.0, 47.0))
    private fun tracker() = TouchTracker().also { it.layout = layout }
    private fun at(id: String) = layout.controls.first { it.id == id }.center
    private fun buttons(vararg b: PadButton) = b.map { PadKey.Button(it) }.toSet()

    @Test fun severalFingersPressAndSlide() {
        val t = tracker()
        t.begin(0, at("key.zl"), 0)
        t.begin(1, at("key.zr"), 5)
        assertEquals(buttons(PadButton.ZL, PadButton.ZR), t.frame(5).keys)
        t.move(1, at("key.r"))
        assertEquals(buttons(PadButton.ZL, PadButton.R), t.frame(9).keys)
        t.end(0, 20, false)
        assertEquals(buttons(PadButton.R), t.frame(20).keys)
        t.layout = PadLayout.make(PadMode.LEFT, Sz(844.0, 390.0), Insets())
        assertEquals(emptySet<PadKey>(), t.frame(21).keys)
    }

    @Test fun stickTiltsClicksAndHolds() {
        val t = tracker()
        val c = at("stick.left")
        t.begin(0, c, 0)
        t.move(0, Pt(c.x + 200, c.y))
        assertEquals(Vec2(1f, 0f), t.frame(10).leftStick)
        t.end(0, 400, false)
        assertEquals(Vec2.ZERO, t.frame(400).leftStick)
        assertEquals(emptySet<PadKey>(), t.frame(400).keys)
        // A short tap clicks for a moment
        t.begin(0, c, 1000)
        t.end(0, 1080, false)
        assertEquals(buttons(PadButton.LS), t.frame(1081).keys)
        assertNotNull(t.nextPulse)
        assertEquals(emptySet<PadKey>(), t.frame(1200).keys)
        assertNull(t.nextPulse)
        // Touched again right after: held for as long as the finger stays
        t.begin(0, c, 1250)
        assertEquals(buttons(PadButton.LS), t.frame(3000).keys)
        t.end(0, 3001, false)
        assertEquals(emptySet<PadKey>(), t.frame(3001).keys)
    }

    @Test fun menuOnlyWhenLetGoOnIt() {
        val t = tracker()
        t.begin(0, at("action.menu"), 0)
        assertEquals(PadAction.MENU, t.end(0, 50, false))
        t.begin(0, at("action.menu"), 100)
        t.move(0, at("stick.left"))
        assertNull(t.end(0, 150, false))
        t.begin(0, at("action.menu"), 200)
        assertNull(t.end(0, 250, true))
    }

    @Test fun fingersOnTheTouchScreen() {
        val t = TouchTracker()
        t.layout = PadLayout.make(PadMode.PAIR, Sz(844.0, 390.0), Insets(0.0, 47.0, 21.0, 47.0), custom = PadCustom(touchScreen = true))
        val area = t.layout.controls.first()
        assertEquals("touchscreen", area.id)
        t.begin(4, area.center, 0)
        t.begin(7, Pt(area.center.x + area.halfSize.w / 2, area.center.y), 5)
        val (one, two) = t.frame(5).touches
        assertEquals(TouchPoint(0, 32768, 32768), one)
        assertEquals(1, two.id)
        assertEquals(49152.0, two.x.toDouble(), 1.0)
        // Off its edge a finger stays on the screen's, over a key too, and presses nothing there
        t.move(4, at("key.zl"))
        assertEquals(0, t.frame(9).touches[0].x)
        assertEquals(emptySet<PadKey>(), t.frame(9).keys)
        t.end(4, 20, false)
        assertEquals(listOf(1), t.frame(20).touches.map { it.id })
        t.begin(5, area.center, 30)   // the lowest slot that is free
        assertEquals(listOf(0, 1), t.frame(30).touches.map { it.id })
        // A key keeps its touches where the area lies under it
        assertEquals("key.zl", t.layout.control(at("key.zl"))?.id)
        t.releaseAll()
        assertTrue(t.frame(40).touches.isEmpty())
    }

    @Test fun aStickKeepsItsTiltUntilATap() {
        val t = TouchTracker()
        t.layout = PadLayout.make(PadMode.PAIR, Sz(844.0, 390.0), Insets(0.0, 47.0, 21.0, 47.0), custom = PadCustom(sticks = mapOf("left" to StickRule(keep = true))))
        val c = at("stick.left")
        t.begin(0, c, 0)
        t.move(0, Pt(c.x, c.y - 200))
        t.end(0, 120, false)   // a flick is enough
        assertEquals(Vec2(0f, 1f), t.frame(5000).leftStick)
        // A tap lets go, on the ring around the knob too, and clicks nothing
        t.begin(0, Pt(c.x + 40, c.y), 6000)
        t.move(0, Pt(c.x + 42, c.y + 1))
        t.end(0, 6080, false)
        assertEquals(Vec2.ZERO, t.frame(6081).leftStick)
        assertEquals(emptySet<PadKey>(), t.frame(6081).keys)
        // The next one clicks as ever
        t.begin(0, c, 7000)
        t.end(0, 7080, false)
        assertEquals(buttons(PadButton.LS), t.frame(7081).keys)
        // The other stick has no such rule, and a call that takes the screen lets go of everything
        val right = at("stick.right")
        t.begin(1, right, 8000)
        t.move(1, Pt(right.x + 200, right.y))
        t.end(1, 9000, false)
        assertEquals(Vec2.ZERO, t.frame(9001).rightStick)
        t.begin(0, c, 9100)
        t.move(0, Pt(c.x - 200, c.y))
        t.end(0, 9900, true)
        assertEquals(Vec2.ZERO, t.frame(9901).leftStick)
    }

    @Test fun cameraAreaSteersAStick() {
        val t = TouchTracker()
        t.layout = PadLayout.make(PadMode.PAIR, Sz(844.0, 390.0), Insets(0.0, 47.0, 21.0, 47.0), custom = PadCustom(camera = CameraArea(sensitivity = 2.0, flipY = true)))
        val area = t.layout.controls.first { it.id == "camera" }
        t.begin(3, Pt(area.center.x - 30, area.center.y + 10), 0)
        assertEquals(Vec2.ZERO, t.frame(1).rightStick)   // from where it lands
        t.move(3, Pt(area.center.x - 30, area.center.y + 10 - 36))
        assertEquals(Vec2(0f, -1f), t.frame(2).rightStick)
        // The stick itself waits for its turn, and a tap on the area clicks nothing
        t.begin(4, at("stick.right"), 10)
        assertEquals(Vec2(0f, -1f), t.frame(11).rightStick)
        t.end(4, 20, false)
        t.end(3, 60, false)
        assertEquals(InputFrame(), t.frame(61))
    }

    @Test fun motorGetsFewCommands() {
        val p = BuzzPlanner(clicks = false)
        // An engine at 60 frames a second whose level wavers a little: one command, told again before it ends
        val sent = (0L until 2000L step 16).mapNotNull { t -> p.next(0.5 + 0.01 * (t / 16 % 2), 0.0, 0.0, t)?.let { t } }
        assertTrue("$sent", sent.size in 2..4)
        assertEquals(0L, sent[0])
        // A level that climbs is followed, no more often than every 20 ms
        p.reset()
        val climb = (0L until 400L step 8).mapNotNull { t -> p.next(t / 400.0 + 0.05, 0.0, 0.0, t)?.let { t } }
        assertTrue("$climb", climb.size in 6..20 && climb.zipWithNext { a, b -> b - a }.all { it >= BuzzPlanner.EVERY_MS / 2 })
        assertEquals(Buzz.Off, p.next(0.0, 0.0, 0.0, 500))
        assertNull(p.next(0.0, 0.0, 0.0, 510))
    }

    @Test fun knockIsNeverCutShort() {
        val p = BuzzPlanner(clicks = false)
        assertEquals(Buzz.On(0.4), p.next(0.4, 0.0, 0.0, 0))
        assertEquals(Buzz.On(0.4, 0.9, 36), p.next(0.4, 0.9, 0.2, 10))
        assertNull(p.next(0.0, 0.0, 0.0, 26))
        assertEquals(46L, p.wakeAt)
        assertEquals(Buzz.Off, p.next(0.0, 0.0, 0.0, 46))
        // Over nothing it ends by itself, and the motor is told once
        assertEquals(Buzz.On(0.0, 0.8, 20), p.next(0.0, 0.8, 0.9, 100))
        assertEquals(120L, p.wakeAt)
        assertEquals(Buzz.Off, p.next(0.0, 0.0, 0.0, 120))
        assertNull(p.next(0.0, 0.0, 0.0, 140))
        assertEquals(Buzz.Click(0.8), BuzzPlanner(clicks = true).next(0.0, 0.8, 0.9, 0))
    }

    /** A phone without a gyroscope, held leaning back and turned 40 degrees like a wheel in 0.3 s. */
    @Test fun tiltTurnsWithoutAGyroscope() {
        val noise = java.util.Random(1)
        val dead = 0.06f   // rad/s: what a stick the phone moves leaves out (GyroMath)
        fun run(turn: (Double) -> Double, shake: Float = 0f): List<Vec3> {
            val rate = TiltRate()
            return List(200) { n ->
                val a = turn(n * 0.01)
                fun hiss() = (noise.nextGaussian() * 0.004).toFloat()   // G: twice a phone accelerometer's at this rate
                val jolt = if (shake > 0 && n in 50..90) shake * (if (n % 16 < 8) 1 else -1) else 0f
                rate.next(Vec3((0.8 * sin(a)).toFloat() + hiss() + jolt, (-0.8 * cos(a)).toFloat() + hiss(), -0.6f + hiss()), 1_000_000_000L + n * 10_000_000L)
            }
        }
        fun size(v: Vec3) = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        val still = run({ 0.0 })
        assertTrue("at rest " + still.maxOf(::size), still.maxOf(::size) < dead)
        // Clockwise is a negative turn about the axis out of the screen, as a gyroscope has it. What can be told of it is the part
        // across gravity: 0.64 of 40 degrees about z, and the lean the rest of it looks like
        val wheel = run({ t -> Math.toRadians(40.0) * ((t - 0.5) / 0.3).coerceIn(0.0, 1.0) })
        assertEquals(-0.64 * Math.toRadians(40.0), wheel.sumOf { it.z * 0.01 }, 0.05)
        assertTrue(wheel.drop(130).maxOf(::size) < dead)
        // A jolt to the sides is no turn
        assertTrue(run({ 0.0 }, shake = 2.5f).maxOf(::size) < dead)
        // The first sample after a pause starts over
        val rate = TiltRate()
        rate.next(Vec3(0f, -1f, 0f), 1_000_000_000L)
        assertEquals(Vec3(), rate.next(Vec3(1f, 0f, 0f), 9_000_000_000L))
    }

    @Test fun motionTestSeesTheMovements() {
        val probe = MotionProbe()
        fun feed(acc: Vec3, rot: Vec3 = Vec3(), count: Int = 0, time: Double = 0.0) = probe.add(MotionSource.Reading(acc, rot, count), time)
        feed(Vec3(0f, -1f, 0f))
        assertEquals(MotionProbe.Seen(), probe.seen)
        feed(Vec3(0.7f, -0.7f, 0f))
        assertTrue(probe.seen.right && !probe.seen.left)
        feed(Vec3(-0.7f, -0.7f, 0f))
        feed(Vec3(0f, -1f, 0f), Vec3(0f, 0f, 4f))
        feed(Vec3(2.5f, -1f, 0f), count = 100, time = 1.0)
        assertEquals(MotionProbe.Seen(left = true, right = true, twist = true, shake = true, rate = 100), probe.seen)
        assertEquals(0.0, MotionProbe.pitch(Vec3(0f, -1f, 0f)), 1e-6)
        assertEquals(90.0, MotionProbe.pitch(Vec3(0f, 0f, -1f)), 1e-6)
    }

    @Test fun addedKeysLieOnNothing() {
        for (mode in PadMode.entries) for (w in listOf(667.0, 844.0, 915.0)) {
            var custom = PadCustom()
            fun layout() = PadLayout.make(mode, Sz(w, w * 0.46), Insets(0.0, 40.0, 16.0, 40.0), custom = custom, editing = true)
            repeat(3) { custom = custom.copy(extras = custom.extras + newKey(layout(), custom)) }
            val all = layout().controls
            val added = all.filter { it.id.startsWith("extra.") }
            assertEquals(3, added.size)
            for (a in added) for (b in all) if (a !== b) {
                val over = kotlin.math.abs(a.center.x - b.center.x) < a.halfSize.w + b.halfSize.w && kotlin.math.abs(a.center.y - b.center.y) < a.halfSize.h + b.halfSize.h
                assertTrue("$mode $w: ${a.id} at ${a.center} on ${b.id} at ${b.center}", !over)
            }
        }
    }

    @Test fun readsTheMacsCode() {
        val text = "nxpad://pair?v=2&m=102030405060708&k=00112233445566778899aabbccddeeff&a=192.168.1.20&p=48620&n=Mac&g=Game"
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 300, 300)
        val stride = 704
        val luma = ByteArray(stride * 480) { i -> if (i % stride in 150 until 450 && i / stride in 90 until 390 && code.get(i % stride - 150, i / stride - 90)) 20 else 230.toByte() }
        assertEquals(text, readQr(luma, stride, 640, 480))
        assertEquals(text, readQr(luma.copyOf(luma.size - 64), stride, 640, 480))
        assertNull(readQr(ByteArray(640 * 480) { 100 }, 640, 640, 480))
    }
}
