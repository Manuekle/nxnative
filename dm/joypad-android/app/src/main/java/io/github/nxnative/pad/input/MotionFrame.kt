package io.github.nxnative.pad.input

import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The turns between the phone's sensors, the picture on its screen and the upright Joy-Con. The iPhone app's MotionFrame.swift. */
object MotionFrame {
    /**
     * The phone's hardware frame (portrait: x right, y up, z out of the screen) turned into the picture's, as
     * dm/host/motion_fusion.h's motion_phone_to_switch does. [rotation] is the display's, in quarter turns (Surface.ROTATION_*): 1
     * has the phone's top edge to the left (an iPhone's "landscape right"), 3 to the right; 0 is a phone that stands up.
     */
    fun phoneToPicture(v: Vec3, rotation: Int) = when (rotation) {
        1 -> Vec3(-v.y, v.x, v.z)
        2 -> Vec3(-v.x, -v.y, v.z)
        3 -> Vec3(v.y, -v.x, v.z)
        else -> v
    }

    /**
     * The picture's frame turned into the upright Joy-Con's. A pair is held upright, faces to the player, and so is one Joy-Con on a
     * phone that stands up: the picture's frame as it is. One held sideways is the left one turned a quarter counterclockwise or the
     * right one a quarter clockwise: dm/host/pad_jc1.h's jc1_sideways_vec, undone.
     */
    fun pictureToJoyCon(v: Vec3, mode: PadMode) = when (mode) {
        PadMode.PAIR, PadMode.LEFT_UP, PadMode.RIGHT_UP -> v
        PadMode.LEFT -> Vec3(v.y, -v.x, v.z)
        PadMode.RIGHT -> Vec3(-v.y, v.x, v.z)
    }
}

/** From how the phone is held and turned (the picture's frame) to a stick's tilt, y up. */
object GyroMath {
    /** How far the phone is turned like a steering wheel, in degrees, clockwise positive; 0 is level. */
    fun wheelAngle(gravity: Vec3) = atan2(gravity.x.toDouble(), -gravity.y.toDouble()) * 180 / PI

    /** [gravity] is its direction in G, [rate] in rad/s; [center] is the wheel angle that counts as straight. */
    fun tilt(rule: GyroStick, gravity: Vec3, rate: Vec3, center: Double): Vec2 {
        val k = rule.sensitivity.coerceIn(0.5, 3.0)
        fun axis(v: Double, dead: Double, full: Double) = ((abs(v) - dead) / (full - dead)).coerceIn(0.0, 1.0).let { if (v < 0) -it else it }
        val gx = gravity.x.toDouble()
        val gy = gravity.y.toDouble()
        val gz = gravity.z.toDouble()
        val x: Double
        val y: Double
        when (rule.style) {
            GyroStick.Style.WHEEL -> {
                if (hypot(gx, gy) <= 0.3) return Vec2.ZERO   // laid flat, a phone has no wheel angle to read
                var a = wheelAngle(gravity) - center
                if (a > 180) a -= 360 else if (a < -180) a += 360
                x = axis(a, 2.5, 45 / k)
                y = 0.0
            }
            GyroStick.Style.AIM -> {
                // Turned to the right about the world's upright, however far back the phone leans, is right; its top edge coming up
                // from a flat phone is up, as with a real controller's gyro
                val size = sqrt(gx * gx + gy * gy + gz * gz)
                val turn = if (size > 0.3) (rate.x * gx + rate.y * gy + rate.z * gz) / size else -rate.y.toDouble()
                x = axis(turn, 0.06, 3.5 / k)
                y = axis(rate.x.toDouble(), 0.06, 3.5 / k)
            }
        }
        return Vec2((if (rule.flipX) -x else x).toFloat(), (if (rule.flipY) -y else y).toFloat())
    }

    /** The thumb's tilt and the phone's, never beyond full. */
    fun add(a: Vec2, b: Vec2): Vec2 {
        val x = a.x + b.x
        val y = a.y + b.y
        val size = hypot(x, y)
        return if (size > 1) Vec2(x / size, y / size) else Vec2(x, y)
    }
}

/**
 * The turning of a phone that has no gyroscope, from how its accelerometer sees gravity move: a tilt to any side, but not a turn
 * about the upright, which leaves gravity where it was. Without it the game's six-axis sensor (dm/host/motion_fusion.h) only creeps
 * toward the measured gravity: 90 % of a tilt took 4.8 s, and takes 0.4 s with it.
 */
class TiltRate {
    private var near: Vec3? = null   // gravity, smoothed once
    private var far = Vec3()         // and once more: what it moves by is the turning
    private var last = 0L
    /** Where gravity pulls, as the turning is told from it; null while a shake or a swing hides it. */
    var down: Vec3? = null
        private set

    /** [acc] in G and its time in ns; the rotation rate in rad/s, in the same frame. */
    fun next(acc: Vec3, time: Long): Vec3 {
        down = null
        val dt = (time - last) / 1e9f
        last = time
        val from = near
        if (from == null || dt <= 0 || dt > GAP) {
            near = acc
            far = acc
            return Vec3()
        }
        val k = 1 - exp(-dt / SMOOTH)
        // A shake or a swing hides where gravity is
        val size = sqrt(acc.x * acc.x + acc.y * acc.y + acc.z * acc.z)
        val still = size in 0.7f..1.3f
        val to = if (still) Vec3(from.x + (acc.x - from.x) * k, from.y + (acc.y - from.y) * k, from.z + (acc.z - from.z) * k) else from
        near = to
        val d = Vec3((to.x - far.x) * k, (to.y - far.y) * k, (to.z - far.z) * k)
        far += d
        val g = far
        val s = (g.x * g.x + g.y * g.y + g.z * g.z) * dt
        if (s < 1e-6f) return Vec3()
        if (still) down = g
        // What stands still in the world turns the other way in the phone's frame: dg/dt = g x w
        return Vec3((d.y * g.z - d.z * g.y) / s, (d.z * g.x - d.x * g.z) / s, (d.x * g.y - d.y * g.x) / s)
    }

    companion object {
        const val SMOOTH = 0.06f   // s: at rest the noise stays under the dead zone of a stick the phone moves
        private const val GAP = 0.25f
    }
}

/**
 * The turn about the upright that TiltRate cannot tell, for a phone with a compass and no gyroscope: how the Earth's field goes round
 * gravity. It comes from a direction, so it does not drift, but a few hundredths of a second after the hand; a swing hides it.
 */
class CompassRate {
    private var near = Vec3()   // the field, smoothed as TiltRate smooths gravity, so that a tilt moves both together
    private var far = Vec3()
    private var last = 0L
    /** The field's level part and gravity, both of length 1, at the last sample; null when that was no good. */
    private var before: Pair<Vec3, Vec3>? = null
    private var settled = 0L
    private var rate = 0f

    /** [field] in microtesla, [down] TiltRate's, the time in ns, in one frame. */
    fun next(field: Vec3, down: Vec3?, time: Long) {
        val dt = (time - last) / 1e9f
        last = time
        if (down == null || dt <= 0 || dt > GAP) {   // nothing until both have come to where they are now
            near = field
            far = field
            settled = time + SETTLE_NS
            return forget()
        }
        val k = 1 - exp(-dt / TiltRate.SMOOTH)
        near += (field - near) * k
        far += (near - far) * k
        val d = down * (1 / length(down))
        val level = far - d * dot(far, d)
        val size = length(level)
        if (time < settled || size < WEAKEST || length(far) > STRONGEST) return forget()   // the field goes straight down, or it is a magnet's
        val h = level * (1 / size)
        val old = before
        before = h to d
        if (old == null) return
        // The last one, brought along with the tilt since: what is left is the turn about gravity, and the world turns the other way
        val (h0, d0) = old
        val axis = cross(d0, d)
        val c = dot(d0, d)
        val brought = h0 * c + cross(axis, h0) + axis * (dot(axis, h0) / (1 + c).coerceAtLeast(0.1f))
        val turn = -atan2(dot(d, cross(brought, h)), dot(brought, h)) / dt
        if (abs(turn) > FASTEST) return forget()
        rate += (turn - rate) * (1 - exp(-dt / SMOOTH))
    }

    /** The turning in rad/s about [down], at [time]. */
    fun about(down: Vec3?, time: Long) = if (down == null || time - last > GAP * 1e9f) Vec3() else down * (rate / length(down))

    private fun forget() {
        before = null
        rate = 0f
    }

    private fun dot(a: Vec3, b: Vec3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun cross(a: Vec3, b: Vec3) = Vec3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
    private fun length(a: Vec3) = sqrt(dot(a, a))
    private operator fun Vec3.times(f: Float) = Vec3(x * f, y * f, z * f)
    private operator fun Vec3.minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)

    private companion object {
        const val SMOOTH = 0.08f              // s
        const val GAP = 0.25f                 // s
        const val SETTLE_NS = 300_000_000L
        const val WEAKEST = 6f                // microtesla: the Earth's level part is 15 to 40
        const val STRONGEST = 200f
        const val FASTEST = 25f               // rad/s
    }
}

/**
 * Takes a gyroscope's rest offset off: a cheap phone's reads a slow turn while it lies still, and the game's aim creeps to the side
 * (Core Motion does this on an iPhone, and the Mac for the controllers it reads itself, not for a phone: dm/host/motion_fusion.h's
 * motion_rest). A second in which nothing varies is a phone lying still, and its mean an offset. A slow steady turn looks the same, so
 * it takes two such seconds in a row that agree. An offset in use gives way only to a smaller one, after three: the phone found its
 * own correction meanwhile.
 */
class GyroRest {
    private var began = 0L
    private var last = 0L
    private var count = 0
    private val sum = DoubleArray(3)
    private val least = FloatArray(6)
    private val most = FloatArray(6)
    private var offset: FloatArray? = null
    /** What the offset was before, which it is eased over from. */
    private var before = FloatArray(3)
    private var since = 0L
    private var candidate: FloatArray? = null
    private var agreed = 0

    /** One sample ([acc] in G, [rot] in rad/s, its time in ns): the rotation without the offset. */
    fun next(acc: Vec3, rot: Vec3, time: Long): Vec3 {
        if (time - last !in 1..GAP_NS) moved()
        last = time
        learn(floatArrayOf(rot.x, rot.y, rot.z, acc.x, acc.y, acc.z), time)
        val (x, y, z) = now(time)
        return Vec3(rot.x - x, rot.y - y, rot.z - z)
    }

    private fun moved() {
        count = 0
        candidate = null
    }

    private fun learn(v: FloatArray, time: Long) {
        if (count == 0) {
            began = time
            sum.fill(0.0)
            v.copyInto(least)
            v.copyInto(most)
        }
        for (i in v.indices) {
            least[i] = min(least[i], v[i])
            most[i] = max(most[i], v[i])
            if (!v[i].isFinite() || most[i] - least[i] > (if (i < 3) TURN_SPAN else PULL_SPAN)) return moved()
            if (i < 3) sum[i] += v[i].toDouble()
        }
        count++
        if (time - began < WINDOW_NS || count < 10) return
        val mean = FloatArray(3) { (sum[it] / count).toFloat() }
        count = 0
        val used = offset
        if (used != null && close(mean, used)) {
            candidate = null
            return use(FloatArray(3) { (used[it] + mean[it]) / 2 }, time)
        }
        fun size(a: FloatArray) = a.sumOf { (it * it).toDouble() }
        if (mean.any { abs(it) > LARGEST } || used != null && size(mean) >= size(used)) return moved()
        agreed = if (candidate?.let { close(mean, it) } == true) agreed + 1 else 1
        candidate = mean
        if (agreed >= (if (used == null) 2 else 3)) {
            candidate = null
            use(mean, time)
        }
    }

    private fun use(new: FloatArray, time: Long) {
        before = now(time)
        offset = new
        since = time
    }

    /** Eased in, so that the game sees no step. */
    private fun now(time: Long): FloatArray {
        val to = offset ?: return FloatArray(3)
        val f = ((time - since) / 0.75e9f).coerceIn(0f, 1f)
        return FloatArray(3) { before[it] + (to[it] - before[it]) * f }
    }

    private fun close(a: FloatArray, b: FloatArray) = (0..2).all { abs(a[it] - b[it]) <= AGREE }

    private companion object {
        const val WINDOW_NS = 1_000_000_000L
        const val GAP_NS = 250_000_000L
        const val TURN_SPAN = 0.03f    // rad/s, 1.7 degrees a second
        const val PULL_SPAN = 0.04f    // G
        const val AGREE = 0.0218f      // rad/s, 1.25 degrees a second
        const val LARGEST = 0.0873f    // rad/s, 5 degrees a second: more is a turn
    }
}

/**
 * A shake made by a key: side to side in the picture's frame, six times a second, in whole cycles so the controller comes back to
 * rest, and never shorter than two (dm/host/hle_hid.c shakes the same way for Space on the Mac).
 */
class Shaker {
    private var from: Double? = null
    private var until: Double? = null

    /** The key went down or up, at [time] in seconds. */
    fun set(on: Boolean, time: Double) {
        val start = from
        if (on) {
            if (!active(time)) from = time
            until = null
        } else if (start != null && until == null) {
            until = start + max(SHORTEST, ceil((time - start) * HZ)) / HZ
        }
    }

    fun active(time: Double): Boolean {
        val start = from ?: return false
        return time >= start && (until?.let { time < it } ?: true)
    }

    /** What to add: acceleration along the picture's x in G, and rotation about its z in rad/s. */
    fun offset(time: Double): Pair<Float, Float> {
        val start = from
        if (start == null || !active(time)) return 0f to 0f
        val phase = sin(2 * PI * HZ * (time - start))
        return (ACCELERATION * phase).toFloat() to (ROTATION * phase).toFloat()
    }

    private companion object {
        const val HZ = 6.0
        const val ACCELERATION = 3.0   // G
        const val ROTATION = 1.5       // rad/s
        const val SHORTEST = 2.0
    }
}

/**
 * The phone as both Joy-Cons at once, one in each hand with the arms out as wings, for a game that is flown so (Super Mario Party
 * Jamboree's Paratroopa Flight School). The game takes them pointing ahead, face up: gravity along x is a turn, along y a climb or a
 * dive, and a hand that goes up and down turns its Joy-Con about y and x, so that a left wing's rate is -x-y and a right one's y-x, up
 * negative. Both Joy-Cons get the one sample a phone sends, and these two sums still tell them apart.
 */
class Wings {
    private class Flap(val from: Double, var until: Double? = null) {
        fun active(time: Double) = until?.let { time < it } ?: true
        fun rate(time: Double) = if (time < from || !active(time)) 0.0 else -STROKE * sin(2 * PI * (time - from) / PERIOD)
    }

    private var left: Flap? = null
    private var right: Flap? = null
    /**
     * How far back the phone leans when the wings are level, in radians from lying flat: as it was held first, and as it is held on the
     * whole from then on.
     */
    private var level: Double? = null
    private var speed = 0.0
    /** The last sample: its time and where gravity was for the wings. */
    private var last = 0.0
    private var before: DoubleArray? = null

    /** The keys that flap a wing, at [time] in seconds. */
    fun set(left: Boolean, right: Boolean, time: Double) {
        this.left = key(this.left, left, this.right, time)
        this.right = key(this.right, right, this.left, time)
    }

    private fun key(flap: Flap?, on: Boolean, other: Flap?, time: Double): Flap? {
        if (on) return when {
            flap != null && flap.active(time) -> flap.also { it.until = null }
            other != null && other.active(time) -> Flap(other.from + max(0.0, ceil((time - other.from) / PERIOD)) * PERIOD)   // in step with the other wing
            else -> Flap(time + TOGETHER)
        }
        if (flap != null && flap.until == null) flap.until = flap.from + max(1.0, ceil((time - flap.from) / PERIOD)) * PERIOD   // whole flaps, one at least
        return flap
    }

    /** The rates of the left and the right wing as the Joy-Cons' own. */
    private fun rotation(l: Double, r: Double) = Vec3((-(l + r) / 2).toFloat(), ((r - l) / 2).toFloat(), 0f)

    /** What the keys do alone, for a phone whose sensors say nothing. */
    fun rotation(time: Double) = rotation(left?.rate(time) ?: 0.0, right?.rate(time) ?: 0.0)

    /**
     * The Joy-Cons' motion (acceleration, rotation) for the phone's, in the picture's frame: turned like a steering wheel it turns,
     * leaned back from how it was held first it climbs, and moved up and down, or flicked at the top edge, it flaps both wings. The
     * rates have the lean in them too, as a real one's do: the host makes the direction the Joy-Cons point in from them, and gravity
     * alone would take seconds to bring it there (dm/host/motion_fusion.h).
     */
    fun next(acc: Vec3, gravity: Vec3, time: Double): Pair<Vec3, Vec3> {
        val gx = gravity.x.toDouble()
        val gy = gravity.y.toDouble()
        val gz = gravity.z.toDouble()
        val back = atan2(sqrt(gx * gx + gy * gy), -gz)
        val old = before
        val passed = if (old == null) 0.0 else max(time - last, 0.0)
        val dt = min(passed, 0.1)
        val held = back.coerceIn(10 * PI / 180, 90 * PI / 180)
        val level = this.level?.let { it + (held - it) * dt / SETTLING } ?: held
        this.level = level
        fun leaned(angle: Double) = (angle * LEAN).coerceIn(-LEAN_MOST, LEAN_MOST)
        val climb = leaned(back - level)
        val turn = leaned(asin(gx.coerceIn(-1.0, 1.0)))
        // Both are the direction things fall in: what the phone reads besides gravity, along it, is how hard it is pushed up
        val push = (acc.x - gx) * gx + (acc.y - gy) * gy + (acc.z - gz) * gz
        speed = (speed + push * 9.81 * dt) * exp(-dt / MEMORY)
        val moved = max(0.0, abs(speed) - STILL) * LIFT
        val up = min(moved, STROKE) * (if (speed < 0) -1 else 1)
        val down = doubleArrayOf(sin(turn) * cos(climb), -sin(climb), -cos(turn) * cos(climb))
        // What stands still in the world turns the other way in the Joy-Con's frame: d(down)/dt = down x rate
        var lean = Vec3()
        if (old != null && passed > 0) {
            val (x, y, z) = List(3) { (down[it] - old[it]) / passed }
            lean = Vec3((y * down[2] - z * down[1]).toFloat(), (z * down[0] - x * down[2]).toFloat(), (x * down[1] - y * down[0]).toFloat())
        }
        last = time
        before = down
        return Vec3(down[0].toFloat(), down[1].toFloat(), down[2].toFloat()) to rotation((left?.rate(time) ?: 0.0) - up, (right?.rate(time) ?: 0.0) - up) + lean
    }

    private companion object {
        /** One flap, up and then down. */
        const val PERIOD = 0.4      // s
        /** The fastest of it: an arm's, not a thumb's. */
        const val STROKE = 12.0     // rad/s
        /** A key waits this long for the other wing's, so two thumbs that are not quite together flap both. */
        const val TOGETHER = 0.06   // s
        /** A phone moved up and down by both hands, 10 cm or so, flaps as arms do. */
        const val LIFT = 15.0       // rad/s for each m/s
        const val STILL = 0.12      // m/s: hands that only hold it
        /** How much further than the phone the wings lean: the screen must stay in sight. */
        const val LEAN = 1.4
        const val LEAN_MOST = 75 * PI / 180
        const val MEMORY = 0.35     // s: how long the lift's speed lasts without more push
        const val SETTLING = 30.0   // s: hands that go on holding it otherwise hold it level in the end
    }
}
