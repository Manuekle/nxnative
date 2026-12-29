package io.github.nxnative.pad.input

import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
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

    /** [acc] in G and its time in ns; the rotation rate in rad/s, in the same frame. */
    fun next(acc: Vec3, time: Long): Vec3 {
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
        val to = if (size in 0.7f..1.3f) Vec3(from.x + (acc.x - from.x) * k, from.y + (acc.y - from.y) * k, from.z + (acc.z - from.z) * k) else from
        near = to
        val d = Vec3((to.x - far.x) * k, (to.y - far.y) * k, (to.z - far.z) * k)
        far += d
        val g = far
        val s = (g.x * g.x + g.y * g.y + g.z * g.z) * dt
        if (s < 1e-6f) return Vec3()
        // What stands still in the world turns the other way in the phone's frame: dg/dt = g x w
        return Vec3((d.y * g.z - d.z * g.y) / s, (d.z * g.x - d.x * g.z) / s, (d.x * g.y - d.y * g.x) / s)
    }

    private companion object {
        const val SMOOTH = 0.06f   // s: at rest the noise stays under the dead zone of a stick the phone moves
        const val GAP = 0.25f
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
