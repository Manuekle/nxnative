package io.github.nxnative.pad

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.nxnative.pad.input.Buzz
import io.github.nxnative.pad.input.BuzzPlanner
import io.github.nxnative.pad.input.CompassRate
import io.github.nxnative.pad.input.GyroRest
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
        // Over nothing it ends by itself: the motor is told once, and never to stop
        assertEquals(Buzz.On(0.0, 0.8, 20), p.next(0.0, 0.8, 0.9, 100))
        assertNull(p.wakeAt)
        for (t in 101L..200L) assertNull(p.next(0.0, 0.0, 0.0, t))
        // A faint buzz right after it starts at once, not when the last command is old
        assertEquals(Buzz.On(0.0, 0.8, 20), p.next(0.0, 0.8, 0.9, 300))
        assertNull(p.next(0.025, 0.0, 0.0, 310))
        assertEquals(320L, p.wakeAt)
        assertEquals(Buzz.On(0.025), p.next(0.025, 0.0, 0.0, 320))
        assertEquals(Buzz.Click(0.8), BuzzPlanner(clicks = true).next(0.0, 0.8, 0.9, 0))
    }

    /** A motor that is only on or off: a knock is as hard as it is long, and the plan knows how long that is. */
    @Test fun knockOfAMotorWithoutLevels() {
        fun knock(hit: Double, sharpness: Double) = (BuzzPlanner(clicks = false, levels = false).next(0.0, hit, sharpness, 0) as Buzz.On).hitMs
        assertEquals(listOf(26, 42), listOf(knock(0.35, 0.8), knock(1.0, 0.8)))   // a key press, a full hit
        assertEquals(listOf(41, 64), listOf(knock(0.35, 0.2), knock(1.0, 0.2)))
        val p = BuzzPlanner(clicks = false, levels = false)
        p.next(0.5, 1.0, 0.2, 0)
        assertNull(p.next(0.0, 0.0, 0.0, 60))
        assertEquals(Buzz.Off, p.next(0.0, 0.0, 0.0, 64))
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

    private fun size(v: Vec3) = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)

    /**
     * A phone without a gyroscope but with a compass, held leaning back 37 degrees. The world: z up, the field 25 microtesla to the north
     * and 40 down; [yaw] turns the phone about the upright, [pitch] about its own x.
     */
    @Test fun compassTellsTheTurnToTheSides() {
        val noise = java.util.Random(2)
        fun run(yaw: (Double) -> Double, pitch: (Double) -> Double = { 0.0 }, swing: Boolean = false): List<Vec3> {
            val tilt = TiltRate()
            val compass = CompassRate()
            return List(300) { n ->
                val time = 1_000_000_000L + n * 10_000_000L
                val a = yaw(n * 0.01)
                val b = Math.toRadians(53.0) + pitch(n * 0.01)
                /** A direction of the world as the phone sees it: turned back by the yaw, then by the lean. */
                fun seen(x: Double, y: Double, z: Double): DoubleArray {
                    val x1 = x * cos(a) + y * sin(a)
                    val y1 = -x * sin(a) + y * cos(a)
                    return doubleArrayOf(x1, y1 * cos(b) + z * sin(b), -y1 * sin(b) + z * cos(b))
                }
                fun hiss(size: Double) = noise.nextGaussian() * size
                val (ax, ay, az) = seen(0.0, 0.0, -1.0)
                val pull = if (swing && n in 150..180) 2.5 else 0.0
                val acc = Vec3((ax + hiss(0.004) + pull).toFloat(), (ay + hiss(0.004)).toFloat(), (az + hiss(0.004)).toFloat())
                val tilted = tilt.next(acc, time)
                val (mx, my, mz) = seen(0.0, 25.0, -40.0)
                compass.next(Vec3((mx + hiss(0.4)).toFloat(), (my + hiss(0.4)).toFloat(), (mz + hiss(0.4)).toFloat()), tilt.down, time)
                tilted + compass.about(tilt.down, time)
            }
        }
        // The upright in the phone's frame, which the turn is about
        fun about(v: Vec3) = v.y * sin(Math.toRadians(53.0)) + v.z * cos(Math.toRadians(53.0))
        val still = run({ 0.0 })
        assertTrue("at rest " + still.maxOf(::size), still.maxOf(::size) < 0.12)
        assertEquals("no drift", 0.0, still.sumOf { about(it) * 0.01 }, 0.02)
        // 60 degrees to the left in half a second is a positive turn about the upright, as a gyroscope has it, and it stays there
        val left = run({ t -> Math.toRadians(60.0) * ((t - 1.0) / 0.5).coerceIn(0.0, 1.0) })
        assertEquals(Math.toRadians(60.0), left.sumOf { about(it) * 0.01 }, 0.06)
        assertEquals("most of it 0.2 s after the hand", 1.0, left.take(170).sumOf { about(it) * 0.01 } / Math.toRadians(60.0), 0.15)
        assertTrue(left.drop(240).maxOf(::size) < 0.12)
        // A tilt is the accelerometer's alone, and a swing no turn
        val nod = run({ 0.0 }, pitch = { t -> Math.toRadians(-40.0) * ((t - 1.0) / 0.3).coerceIn(0.0, 1.0) })
        assertEquals(Math.toRadians(-40.0), nod.sumOf { it.x * 0.01 }, 0.06)
        assertEquals(0.0, nod.sumOf { it.y * 0.01 }, 0.08)
        assertEquals(0.0, nod.sumOf { it.z * 0.01 }, 0.08)
        assertTrue(run({ 0.0 }, swing = true).drop(150).maxOf(::size) < 0.12)
        // Nothing to go by: no compass sample for a while, or a field that is a magnet's
        val far = CompassRate()
        for (n in 1L..100L) far.next(Vec3(0f, 25f * cos(n * 0.05).toFloat(), 25f * sin(n * 0.05).toFloat()), Vec3(-1f, 0f, 0f), n * 10_000_000L)
        assertTrue(size(far.about(Vec3(-1f, 0f, 0f), 1_010_000_000L)) > 4)
        assertEquals(Vec3(), far.about(Vec3(-1f, 0f, 0f), 2_000_000_000L))
    }

    @Test fun gyroOffsetIsLearnedAtRest() {
        val offset = Vec3(0.03f, -0.05f, 0.02f)   // 1.7, -2.9 and 1.1 degrees a second
        val noise = java.util.Random(3)
        fun hiss(size: Double) = (noise.nextGaussian() * size).toFloat()
        class Phone(var error: Vec3) {
            val rest = GyroRest()
            var time = 1_000_000_000L
            /** [seconds] of the phone turning at [turn], and what the last sample came out as; [hand]: the tremor of one that holds it. */
            fun run(seconds: Double, turn: Vec3 = Vec3(), hand: Double = 0.0): Vec3 {
                var out = Vec3()
                repeat((seconds * 100).toInt()) { n ->
                    time += 10_000_000
                    val shake = (hand * sin(n * 0.5)).toFloat()
                    out = rest.next(Vec3(hiss(0.003), hiss(0.003), -1f + hiss(0.003)), turn + error + Vec3(shake + hiss(0.002), hiss(0.002), hiss(0.002)), time)
                }
                return out
            }
        }
        val phone = Phone(offset)
        assertTrue(size(phone.run(1.5)) > 0.04)   // one still second may be a slow turn
        assertTrue(size(phone.run(1.8)) < 0.01)
        // From then on a turn is what it is, also a slow one that goes on as steadily as no hand does
        val turned = phone.run(2.0, Vec3(0f, 1f, 0f))
        assertEquals(1f, turned.y, 0.01f)
        assertEquals(-0.035f, phone.run(5.0, Vec3(0f, -0.035f, 0f)).y, 0.01f)
        assertTrue(size(phone.run(5.0)) < 0.01)
        // A hand's tremor is no rest, and nothing is learned from it
        assertTrue(size(Phone(offset).run(6.0, hand = 0.05)) > 0.03)
        // The phone's own correction came in meanwhile: the old offset goes, in three still seconds
        phone.error = Vec3()
        assertTrue(size(phone.run(0.5)) > 0.04)
        assertTrue(size(phone.run(4.5)) < 0.01)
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
