package io.github.nxnative.pad.input

import io.github.nxnative.pad.link.Vibration
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.RumbleTuning
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Turns the game's HD Rumble into what a phone can play: a low and a high buzz, and taps for sudden hits. A Joy-Con's actuators
 * play a whole waveform; a phone has one, weaker at low levels, and a buzz that never stops (an engine) numbs the hand and hides
 * everything else. So a buzz that goes on sinks to `steady` of itself within a moment, what changes stands out above it, and a
 * sudden rise also taps. The iPhone app's RumbleMixer.swift.
 */
class RumbleMixer {
    /** Levels from 0 to 1, the player's strength applied; sharpness from 0 (dull) to 1 (crisp), from each band's pitch; [hit] a tap now, 0 for none. */
    data class Output(
        val low: Double = 0.0, val high: Double = 0.0, val lowSharpness: Double = 0.4, val highSharpness: Double = 0.6,
        val hit: Double = 0.0, val hitSharpness: Double = 0.5,
    ) {
        val isSilent get() = low <= FLOOR && high <= FLOOR && hit <= 0
    }

    var tuning = RumbleTuning()
    var strength = 1.0

    private var envLow = 0.0
    private var envHigh = 0.0
    private var lastTime: Double? = null
    private val recent = ArrayDeque<Pair<Double, Double>>()   // time, level
    private var lastHit = -1.0

    /** [time] in seconds, never going back. */
    fun mix(motors: List<Vibration>, mode: PadMode, time: Double): Output {
        var al = 0.0; var ah = 0.0; var fl = 160.0; var fh = 320.0
        motors.forEachIndexed { i, m ->
            if (mode == PadMode.LEFT && i != 0 || mode == PadMode.RIGHT && i != 1) return@forEachIndexed
            val l = amplitude(m.ampLow); val h = amplitude(m.ampHigh)
            if (l > al) { al = l; fl = frequency(m.freqLow, 160.0) }
            if (h > ah) { ah = h; fh = frequency(m.freqHigh, 320.0) }
        }
        val dt = (time - (lastTime ?: time)).coerceIn(0.0, 1.0)
        lastTime = time
        val k = 1 - exp(-dt / SETTLE)
        envLow += (al - envLow) * k
        envHigh += (ah - envHigh) * k

        val level = max(al, ah)
        while (recent.size > 1 && time - recent.first().first > HIT_WINDOW) recent.removeFirst()   // the newest stays: frames may come apart
        val rise = level - (recent.minOfOrNull { it.second } ?: 0.0)
        recent.addLast(time to level)
        var hit = 0.0
        var hitSharpness = 0.5
        if (rise > HIT_RISE && time - lastHit >= HIT_GAP && tuning.hits > 0 && strength > 0) {
            lastHit = time
            hit = min(1.0, 0.35 + rise * 0.9) * tuning.hits * strength
            hitSharpness = sharpness(if (al >= ah) fl else fh)
        }
        return Output(shape(al, envLow), shape(ah, envHigh), sharpness(fl), sharpness(fh), hit, hitSharpness)
    }

    /** Everything still: as before the first frame. */
    fun reset() {
        envLow = 0.0
        envHigh = 0.0
        lastTime = null
        recent.clear()
        lastHit = -1.0
    }

    private fun shape(a: Double, env: Double): Double {
        val kept = min(a, env) * tuning.steady.coerceIn(0.0, 1.0) + max(0.0, a - env)
        if (kept <= 0.001) return 0.0
        val v = kept.pow(0.6) * strength.coerceIn(0.0, 1.0)
        return if (v > FLOOR) min(1.0, v) else 0.0
    }

    companion object {
        const val FLOOR = 0.02
        /** How fast a buzz turns from new to steady, in seconds. */
        const val SETTLE = 0.25
        /** A rise this big within HIT_WINDOW taps, at most one tap in HIT_GAP. */
        const val HIT_RISE = 0.18
        const val HIT_WINDOW = 0.04
        const val HIT_GAP = 0.06

        private fun amplitude(x: Float) = if (x.isFinite()) x.coerceIn(0f, 1f).toDouble() else 0.0
        private fun frequency(x: Float, usual: Double) = if (x.isFinite() && x > 0) x.toDouble() else usual

        /** HD Rumble runs from about 40 to 1250 Hz, heard and felt by octaves. */
        fun sharpness(hz: Double) = (log2(max(hz, 40.0) / 40) / log2(1250.0 / 40)).coerceIn(0.0, 1.0)
    }
}
