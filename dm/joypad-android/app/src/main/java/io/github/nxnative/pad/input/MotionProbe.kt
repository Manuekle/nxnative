package io.github.nxnative.pad.input

import io.github.nxnative.pad.model.Vec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Which movements the phone has made in the motion test, and how many samples a second come. */
class MotionProbe {
    data class Seen(val left: Boolean = false, val right: Boolean = false, val twist: Boolean = false, val shake: Boolean = false, val rate: Int = 0)

    var seen = Seen()
        private set
    private var from: Pair<Double, Int>? = null

    fun add(r: MotionSource.Reading, time: Double) {
        fun size(v: Vec3) = sqrt(v.x.toDouble() * v.x + v.y.toDouble() * v.y + v.z.toDouble() * v.z)
        val pull = size(r.acc)
        val held = pull < 1.4   // not swung
        seen = seen.copy(
            left = seen.left || held && steer(r.acc) < -25, right = seen.right || held && steer(r.acc) > 25,
            twist = seen.twist || size(r.rot) > 3, shake = seen.shake || pull > 2.2,
        )
        val (began, count) = from ?: (time to r.count).also { from = it }
        if (time - began >= 1) {
            seen = seen.copy(rate = ((r.count - count) / (time - began)).roundToInt())
            from = time to r.count
        }
    }

    companion object {
        /** The wheel's angle in degrees, right positive: gravity in the picture's plane. */
        fun steer(acc: Vec3) = atan2(acc.x.toDouble(), hypot(acc.y.toDouble(), acc.z.toDouble())) * 180 / PI
        /** How far the top edge leans back, 0 upright and 90 flat. */
        fun pitch(acc: Vec3) = atan2(-acc.z.toDouble(), -acc.y.toDouble()) * 180 / PI
    }
}
