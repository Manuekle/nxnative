package io.github.nxnative.pad.input

import io.github.nxnative.pad.model.ButtonTweak
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadCustom
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.Vec2
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

/**
 * From the keys the fingers hold to what the game gets: a key may send another button or several, stay held after a tap, beat (turbo),
 * shake, or give the others a second function while it is held (shift). The iPhone app's KeyMapper.swift.
 */
class KeyMapper {
    data class Output(
        /** The keys to draw pressed: the held ones and the ones a tap left held. */
        val shown: Set<PadKey> = emptySet(),
        val buttons: Set<PadButton> = emptySet(),
        /** The buttons as held, whatever the turbo's beat lets go of now. */
        val held: Set<PadButton> = emptySet(),
        val shake: Boolean = false,
        /** A turbo key is down: what it presses changes with the time, so map again soon. */
        val beats: Boolean = false,
        /** A shift key is down. */
        val shifted: Boolean = false,
    )

    private data class Rule(
        val sends: Set<PadButton>, val shake: Boolean = false, val latch: Boolean = false, val turbo: Boolean = false,
        val shift: Boolean = false,
        /** What it sends while a shift key is held; null for the same. */
        val second: Set<PadButton>? = null,
    )

    private var rules: Map<PadKey, Rule> = emptyMap()
    private var held: Set<PadKey> = emptySet()
    private val latched = mutableSetOf<PadKey>()
    /** When the turbo keys down now started to beat, all together: a press is a press at once. */
    private var beatFrom: Double? = null

    /** The rules of a mode; keys that were left held let go when they change. */
    fun configure(custom: PadCustom, mode: PadMode) {
        fun sends(first: PadButton?, also: List<String>?) = (also.orEmpty().mapNotNull(PadButton::of).filter(mode::has) + listOfNotNull(first)).toSet()
        fun second(name: String?) = if (name == ButtonTweak.NOTHING) emptySet() else PadButton.of(name)?.takeIf(mode::has)?.let(::setOf)
        val new = mutableMapOf<PadKey, Rule>()
        for ((name, tweak) in custom.buttons) {
            val button = PadButton.of(name) ?: continue
            val shift = tweak.shift ?: false
            val rule = Rule(sends(if (shift) null else PadButton.of(tweak.sends)?.takeIf(mode::has) ?: button, tweak.also), latch = tweak.latch ?: false, turbo = tweak.turbo ?: false,
                            shift = shift, second = second(tweak.second))
            if (rule != Rule(setOf(button))) new[PadKey.Button(button)] = rule
        }
        for (extra in custom.extras) {
            val shift = extra.shift ?: false
            new[PadKey.Extra(extra.id)] = Rule(sends(if (shift) null else PadButton.of(extra.sends)?.takeIf(mode::has), extra.also), !shift && extra.shake == true, extra.latch ?: false,
                                               extra.turbo ?: false, shift, second(extra.second))
        }
        if (new == rules) return
        rules = new
        release()
    }

    fun release() {
        held = emptySet()
        latched.clear()
        beatFrom = null
    }

    /** [time] in seconds, on any clock that only goes forward. */
    fun map(keys: Set<PadKey>, time: Double): Output {
        for (key in keys - held) if (rules[key]?.latch == true && !latched.remove(key)) latched.add(key)
        held = keys
        val shown = (keys + latched).filterTo(mutableSetOf()) { rules[it]?.latch != true || it in latched }   // not the tap that lets one go
        val shifted = shown.any { rules[it]?.shift == true }
        val steady = mutableSetOf<PadButton>()
        val beating = mutableSetOf<PadButton>()
        var shake = false
        for (key in shown) {
            val rule = rules[key]
            if (rule == null) {
                if (key is PadKey.Button) steady += key.button
                continue
            }
            val second = rule.second.takeIf { shifted && !rule.shift }
            if (rule.shake && second == null) shake = true
            (if (rule.turbo) beating else steady) += second ?: rule.sends
        }
        val all = steady + beating
        if (beating.isEmpty()) {
            beatFrom = null
            return Output(shown, steady, all, shake, shifted = shifted)
        }
        val from = beatFrom ?: time.also { beatFrom = it }
        val down = floor((time - from) / HALF_BEAT).toLong() % 2 == 0L
        return Output(shown, if (down) all else steady, all, shake, beats = true, shifted = shifted)
    }

    companion object {
        /** A turbo key is down this long, then up as long: ten presses a second, each longer than a frame of a 30 fps game. */
        const val HALF_BEAT = 0.05
    }
}

/** A stick this far out is tilted all the way. */
private const val FULL_TILT = 0.95f

/** What the game gets for a tilt (y up): the stick, and the buttons it holds. */
fun StickRule.apply(v: Vec2, mode: PadMode): Pair<Vec2, Set<PadButton>> {
    var x = v.x
    var y = v.y
    val upright = abs(y) > abs(x)
    if (four) { if (upright) x = 0f else y = 0f }
    val buttons = mutableSetOf<PadButton>()
    fun press(on: Boolean, name: String?) {
        if (on) PadButton.of(name)?.takeIf(mode::has)?.let(buttons::add)
    }
    val far = reach.coerceIn(0.2, 0.9).toFloat()
    press(y > far, up)
    press(y < -far, down)
    press(x < -far, left)
    press(x > far, right)
    press(hypot(v.x, v.y) > FULL_TILT, full)
    if (up != null) y = minOf(y, 0f)
    if (down != null) y = maxOf(y, 0f)
    if (left != null) x = maxOf(x, 0f)
    if (right != null) x = minOf(x, 0f)
    if (axis == StickRule.Axis.X) y = 0f
    if (axis == StickRule.Axis.Y) x = 0f
    return Vec2(x, y) to buttons
}
