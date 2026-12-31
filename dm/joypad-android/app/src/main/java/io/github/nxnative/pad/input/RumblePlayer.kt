package io.github.nxnative.pad.input

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import io.github.nxnative.pad.link.Vibration
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.RumbleTuning
import io.github.nxnative.pad.model.tr
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What the phone's one motor does next. */
sealed interface Buzz {
    data object Off : Buzz
    /** Goes on at [level] (0 to 1) until told otherwise; [hit] above 0 starts it with a knock of [hitMs]. */
    data class On(val level: Double, val hit: Double = 0.0, val hitMs: Int = 0) : Buzz
    /** One crisp click, over nothing. */
    data class Click(val strength: Double) : Buzz
}

/**
 * Turns the mixer's stream into few commands: Android starts a vibration anew with every one, and a motor restarted 60 times a second
 * only rattles. So the level changes at most every [EVERY_MS], small changes wait, and a knock is never cut short. [levels]: the
 * motor's strength can be set; without it a knock is as hard as it is long.
 */
class BuzzPlanner(private val clicks: Boolean, private val levels: Boolean = true) {
    private var level = 0.0        // what the motor was last told, 0 for off
    private var since = -1_000_000L
    private var knockUntil = -1_000_000L
    /** When [next] has something to do though no new frame comes; null for never. */
    var wakeAt: Long? = null
        private set

    fun next(wanted: Double, hit: Double, sharpness: Double, now: Long): Buzz? {
        wakeAt = null
        if (hit > 0) {
            val sharp = sharpness >= 0.5   // a low, dull hit lasts longer
            // A motor that is only on or off is a weight that has to get going first: what a driven one does in 20 ms is not felt there
            val ms = if (levels) (if (sharp) 20 else 36) else (if (sharp) 18 + 24 * hit else 28 + 36 * hit).roundToInt()
            knockUntil = now + ms
            since = now
            level = max(wanted, 0.0)
            // Over nothing it ends by itself: told to stop as it should end, a motor that started late lost the rest of it
            return if (level == 0.0 && clicks && sharp) Buzz.Click(hit) else Buzz.On(level, hit, ms)
        }
        if (now < knockUntil) {
            if (wanted != level) wakeAt = knockUntil
            return null
        }
        if (wanted <= 0) {
            if (level == 0.0) return null
            level = 0.0
            return Buzz.Off
        }
        val change = abs(wanted - level)
        val due = since + if (change > BIG) EVERY_MS / 2 else EVERY_MS
        if (change > SMALL || level == 0.0) {
            if (now < due && level > 0) {
                wakeAt = due
                return null
            }
        } else if (now - since < AGAIN_MS) return null
        level = wanted
        since = now
        return Buzz.On(level)
    }

    fun reset() {
        level = 0.0
        since = -1_000_000L
        knockUntil = -1_000_000L
        wakeAt = null
    }

    companion object {
        const val EVERY_MS = 40L
        /** A buzz is told to last this long, and told again a little before it ends. */
        const val LASTS_MS = 1000L
        const val AGAIN_MS = 700L
        private const val SMALL = 0.03
        private const val BIG = 0.2
    }
}

/**
 * Plays the game's HD Rumble on the phone's motor as RumbleMixer shapes it: a buzz whose level follows the game, and a knock for every
 * sudden hit. Everything runs on its own thread. The iPhone app's RumblePlayer.swift does it on the Taptic Engine.
 */
class RumblePlayer(context: Context) {
    /** Something to feel without a game (the vibration test). */
    enum class Sample(private val english: String) {
        ENGINE("Engine"), BUMP("Bumps"), BLAST("Blast"), COIN("Coin");

        val title get() = tr(english)

        /** The actuators' state at [time] seconds, null once it is over. */
        fun motors(time: Double): Vibration? = when (this) {
            // A motor running, revving up halfway
            ENGINE -> if (time >= 1.6) null else Vibration(0.3f + (0.12 * sin(time * 40)).toFloat(), (70 + 60 * time).toFloat(), 0f, 320f)
            // Three knocks
            BUMP -> if (time >= 0.75) null else if (time % 0.25 < 0.05) Vibration(0.75f, 140f, 0.4f, 400f) else Vibration()
            // A hard start that dies away
            BLAST -> if (time >= 0.9) null else exp(-time * 4).toFloat().let { Vibration(it, 90f, 0.7f * it, 260f) }
            // Two light ticks
            COIN -> if (time >= 0.25) null else if (time < 0.03 || time > 0.09 && time < 0.14) Vibration(0f, 160f, 0.45f, 900f) else Vibration()
        }
    }

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    val supported = vibrator?.hasVibrator() == true
    /** Without it the motor is only on or off, and a level is a share of the time. */
    private val levels = vibrator?.hasAmplitudeControl() == true
    private val clicks = Build.VERSION.SDK_INT >= 30 && vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) == true

    private val queue = Executors.newSingleThreadScheduledExecutor { Thread(it, "nxpad.rumble").apply { priority = Thread.MAX_PRIORITY; isDaemon = true } }
    private val planner = BuzzPlanner(clicks, levels)
    private val mixer = RumbleMixer()
    private var enabled = true
    private var mode = PadMode.PAIR
    private var last = RumbleMixer.Output()
    private var wake: ScheduledFuture<*>? = null
    /** The vibration test's sample while it plays: the game's own rumble waits, or each would cut the other off. */
    private var sample: ScheduledFuture<*>? = null

    fun configure(enabled: Boolean, strength: Double, tuning: RumbleTuning) = queue.execute {
        this.enabled = enabled
        mixer.strength = strength.coerceIn(0.0, 1.0)
        mixer.tuning = tuning
        if (!enabled) render(RumbleMixer.Output())
    }

    fun setMode(new: PadMode) = queue.execute { mode = new }

    fun play(motors: List<Vibration>) = queue.execute { if (enabled && sample == null) render(mixer.mix(motors, mode, SystemClock.elapsedRealtimeNanos() / 1e9)) }

    /** A key went down: a light tick, over whatever the game plays (Android's own key click would cut that off). */
    fun press() = queue.execute { render(last.copy(hit = 0.35, hitSharpness = 0.8), keep = true) }

    fun play(s: Sample) = queue.execute {
        sample?.cancel(false)
        val start = SystemClock.elapsedRealtimeNanos()
        sample = queue.scheduleAtFixedRate({   // as often as a host sends
            val now = SystemClock.elapsedRealtimeNanos()
            val motors = s.motors((now - start) / 1e9)
            if (motors == null) endSample()
            render(mixer.mix(List(2) { motors ?: Vibration() }, PadMode.PAIR, now / 1e9))
        }, 0, 15, TimeUnit.MILLISECONDS)
    }

    fun stop() = queue.execute {
        endSample()
        wake?.cancel(false)
        mixer.reset()
        planner.reset()
        last = RumbleMixer.Output()
        vibrator?.cancel()
    }

    // Private

    private fun endSample() {
        sample?.cancel(false)
        sample = null
    }

    /** [keep]: [out] is not the game's, which goes on as it was. */
    private fun render(out: RumbleMixer.Output, keep: Boolean = false) {
        if (!supported) return
        if (!keep) last = out
        val level = min(1.0, hypot(out.low, out.high))
        val now = SystemClock.elapsedRealtime()
        planner.next(if (level > RumbleMixer.FLOOR) level else 0.0, out.hit, out.hitSharpness, now)?.let(::send)
        wake?.cancel(false)
        wake = planner.wakeAt?.let { at -> queue.schedule({ render(last.copy(hit = 0.0)) }, max(at - now, 1), TimeUnit.MILLISECONDS) }
    }

    private fun send(buzz: Buzz) {
        val v = vibrator ?: return
        val effect = when (buzz) {
            Buzz.Off -> return v.cancel()
            is Buzz.Click -> if (Build.VERSION.SDK_INT >= 30) {
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, buzz.strength.toFloat().coerceIn(0f, 1f)).compose()
            } else return
            is Buzz.On -> if (levels) waveform(buzz) else pulses(buzz)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        }
    }

    /** The knock, a short dip that sets it off, then the buzz. */
    private fun waveform(b: Buzz.On): VibrationEffect {
        if (b.hit <= 0) return VibrationEffect.createOneShot(BuzzPlanner.LASTS_MS, max(1, amplitude(b.level)))
        if (b.level <= 0) return VibrationEffect.createOneShot(b.hitMs.toLong(), max(1, amplitude(b.hit)))
        return VibrationEffect.createWaveform(longArrayOf(b.hitMs.toLong(), 12, BuzzPlanner.LASTS_MS), intArrayOf(amplitude(max(b.hit, b.level)), amplitude(b.level) / 3, amplitude(b.level)), -1)
    }

    /**
     * For a motor that is only on or off: what it shakes with grows with the square of its speed, and its speed with the share of the
     * time it is on.
     */
    private fun pulses(b: Buzz.On): VibrationEffect {
        val timings = mutableListOf(0L)
        if (b.hit > 0) timings += listOf(b.hitMs.toLong(), 14L)
        if (b.level > 0) {
            val on = (sqrt(b.level) * 40).roundToInt().coerceIn(12, 40).toLong()   // a motor needs a moment to turn at all
            if (on >= 34) timings += BuzzPlanner.LASTS_MS else repeat((BuzzPlanner.LASTS_MS / 40).toInt()) { timings += listOf(on, 40 - on) }
        }
        return VibrationEffect.createWaveform(timings.toLongArray(), -1)
    }

    /** Below about a tenth most motors do not turn. */
    private fun amplitude(level: Double) = if (level <= 0) 0 else (24 + level.coerceAtMost(1.0) * 231).roundToInt()
}
