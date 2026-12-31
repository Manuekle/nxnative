package io.github.nxnative.pad.input

import io.github.nxnative.pad.layout.Box
import io.github.nxnative.pad.layout.Control
import io.github.nxnative.pad.layout.PadAction
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.model.CameraArea
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.Vec2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * What the fingers on the controller press. It tracks every finger itself, so several press at once and a finger slides from key to key
 * (rolling over the direction buttons, A to B) the way thumbs do on a real pad. The iPhone app's TouchSurfaceView, without the view:
 * times in milliseconds, places in dp.
 */
class TouchTracker {
    var layout = PadLayout.EMPTY
        /** Another mode or screen size: whatever the fingers held is gone. */
        set(new) {
            val other = new.key != field.key
            field = new
            if (other) releaseAll()
        }
    /** Stick dead zone, as a fraction of full tilt. */
    var deadzone = 0.12
    /** A stick's centre is wherever the thumb lands, not the drawn ring's centre. */
    var floating = false

    private sealed interface Owner {
        /**
         * [held]: the second touch of a double tap; the stick stays clicked while it lasts. [kept]: the stick kept its tilt from the
         * thumb before; a tap lets it go, and clicks nothing. [moved]: how far the finger went from where it [landed].
         */
        data class Stick(
            val side: Side, val origin: Pt, val ring: Double, val began: Long, val travel: Double, val held: Boolean, val kept: Boolean,
            val landed: Pt, val moved: Double = 0.0,
        ) : Owner
        data class Keys(val held: Set<PadKey>) : Owner
        data class Screen(val slot: Int, val area: Box) : Owner
        data class Camera(val side: Side, val origin: Pt, val area: CameraArea) : Owner
        data class Action(val action: PadAction, val inside: Boolean) : Owner
        /** It did its work as it landed. */
        data object Spent : Owner
    }

    private val owners = mutableMapOf<Int, Owner>()
    private val sticks = mutableMapOf<Side, Vec2>()
    private val stickOwner = mutableMapOf<Side, Int>()
    private val lastTap = mutableMapOf<Side, Long>()
    private val pulses = mutableMapOf<PadButton, Long>()
    /** The fingers on the touch screen area, by slot. */
    private val screen = sortedMapOf<Int, TouchPoint>()

    /** The action the finger did as it landed, if any: the lock key's, with the keys the other fingers hold. */
    fun begin(id: Int, p: Pt, time: Long): PadAction? {
        val c = layout.control(p)
        owners[id] = when (val kind = c?.kind) {
            null -> Owner.Keys(emptySet())   // on nothing yet; it may slide onto a key
            is Control.Kind.Stick -> if (kind.side in stickOwner) Owner.Keys(emptySet()) else {
                // A thumb on the knob takes it where it is; one on the ring around it tilts the stick at once.
                val onKnob = hypot(p.x - c.center.x, p.y - c.center.y) <= kind.knob * 1.15
                val origin = if (floating || onKnob) p else c.center
                val kept = sticks[kind.side].let { it != null && it != Vec2.ZERO }
                stickOwner[kind.side] = id
                sticks[kind.side] = vector(p, origin, kind.ring)
                Owner.Stick(kind.side, origin, kind.ring, time, 0.0, lastTap[kind.side]?.let { time - it < DOUBLE_TAP_MS } ?: false, kept, p)
            }
            is Control.Kind.Action -> if (kind.action == PadAction.LOCK) Owner.Spent else Owner.Action(kind.action, true)
            is Control.Kind.Screen -> {
                val slot = (0 until Wire.MAX_TOUCHES).firstOrNull { it !in screen }
                if (slot == null) Owner.Keys(emptySet()) else {
                    val area = Box(c.center.x - kind.size.w / 2, c.center.y - kind.size.h / 2, kind.size.w, kind.size.h)
                    screen[slot] = point(p, slot, area)
                    Owner.Screen(slot, area)
                }
            }
            is Control.Kind.Camera -> {
                val area = layout.key.custom.camera
                if (kind.side in stickOwner || area == null) Owner.Keys(emptySet()) else {
                    stickOwner[kind.side] = id
                    sticks[kind.side] = Vec2.ZERO
                    Owner.Camera(kind.side, p, area)
                }
            }
            else -> Owner.Keys(layout.keys(p, emptySet()))
        }
        return PadAction.LOCK.takeIf { owners[id] == Owner.Spent }
    }

    fun move(id: Int, p: Pt) {
        owners[id] = when (val owner = owners[id] ?: return) {
            is Owner.Stick -> {
                sticks[owner.side] = vector(p, owner.origin, owner.ring)
                owner.copy(travel = max(owner.travel, hypot(p.x - owner.origin.x, p.y - owner.origin.y)), moved = max(owner.moved, hypot(p.x - owner.landed.x, p.y - owner.landed.y)))
            }
            is Owner.Keys -> Owner.Keys(layout.keys(p, owner.held))
            is Owner.Screen -> owner.also { screen[it.slot] = point(p, it.slot, it.area) }
            is Owner.Camera -> owner.also {
                val v = vector(p, it.origin, it.area.ring)
                sticks[it.side] = Vec2(if (it.area.flipX) -v.x else v.x, if (it.area.flipY) -v.y else v.y)
            }
            is Owner.Action -> owner.copy(inside = layout.control(owner.action)?.let { it.score(p) <= it.slop } ?: false)
            Owner.Spent -> owner
        }
    }

    /** The action the finger let go on, if any. */
    fun end(id: Int, time: Long, cancelled: Boolean): PadAction? {
        when (val owner = owners.remove(id)) {
            is Owner.Stick -> {
                if (stickOwner[owner.side] == id) stickOwner.remove(owner.side)
                // Some sticks keep their tilt; a tap only lets go of it
                val tapped = time - owner.began < TAP_MS && owner.moved < owner.ring * 0.25
                if (!cancelled && !tapped && layout.key.custom.sticks[owner.side.id]?.keep == true) return null
                sticks[owner.side] = Vec2.ZERO
                // A short tap that hardly moves clicks the stick; touching it again right after holds the click.
                if (!cancelled && !owner.held && !owner.kept && time - owner.began < TAP_MS && owner.travel < owner.ring * 0.25) {
                    pulses[click(owner.side)] = time + PULSE_MS
                    lastTap[owner.side] = time
                }
            }
            is Owner.Action -> if (owner.inside && !cancelled) return owner.action
            is Owner.Screen -> screen.remove(owner.slot)
            is Owner.Camera -> {
                sticks[owner.side] = Vec2.ZERO
                if (stickOwner[owner.side] == id) stickOwner.remove(owner.side)
            }
            else -> Unit
        }
        return null
    }

    fun releaseAll() {
        owners.clear()
        sticks.clear()
        stickOwner.clear()
        pulses.clear()
        screen.clear()
    }

    /** When a stick's click ends by itself; null for none. */
    val nextPulse: Long? get() = pulses.values.minOrNull()

    fun frame(time: Long): InputFrame {
        pulses.values.removeAll { it <= time }
        val keys = mutableSetOf<PadKey>()
        for (owner in owners.values) {
            if (owner is Owner.Keys) keys += owner.held
            if (owner is Owner.Stick && owner.held) keys += PadKey.Button(click(owner.side))
        }
        pulses.keys.mapTo(keys) { PadKey.Button(it) }
        return InputFrame(keys, sticks[Side.LEFT] ?: Vec2.ZERO, sticks[Side.RIGHT] ?: Vec2.ZERO, screen.values.toList())
    }

    private fun point(p: Pt, slot: Int, area: Box) = TouchPoint.of(slot, (p.x - area.x) / area.w, (p.y - area.y) / area.h)

    private fun click(side: Side) = if (side == Side.LEFT) PadButton.LS else PadButton.RS

    /** The stick's tilt: full at 80 % of the ring, nothing inside the dead zone, the rest scaled so it starts at 0. */
    private fun vector(p: Pt, origin: Pt, ring: Double): Vec2 {
        val full = ring * 0.8
        val dx = (p.x - origin.x) / full
        val dy = (origin.y - p.y) / full
        val m = hypot(dx, dy)
        val dead = deadzone.coerceIn(0.0, 0.9)
        if (m <= dead) return Vec2.ZERO
        val scaled = min(1.0, (m - dead) / (1 - dead))
        return Vec2((dx / m * scaled).toFloat(), (dy / m * scaled).toFloat())
    }

    companion object {
        const val TAP_MS = 250L
        const val DOUBLE_TAP_MS = 300L
        const val PULSE_MS = 90L
    }
}
