package io.github.nxnative.pad.layout

import io.github.nxnative.pad.model.ButtonTweak
import io.github.nxnative.pad.model.ControlTweak
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadCustom
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.tr
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// Where the controls go: the iPhone app's PadLayout.swift, number for number (ParityTest.kt). Everything is in dp, which Android
// phones and iPhones size alike, so a thumb finds the same key in the same place on both.

data class Pt(val x: Double, val y: Double)
data class Sz(val w: Double, val h: Double)
data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
    val midX get() = x + w / 2
    val midY get() = y + h / 2
}

/** What the screen keeps clear: the camera cutout at the sides, the gesture bar below. */
data class Insets(val top: Double = 0.0, val leading: Double = 0.0, val bottom: Double = 0.0, val trailing: Double = 0.0)

enum class PadAction(val id: String) {
    MENU("menu"),
    /** Keeps a key held without the finger (KeyMapper.lock). */
    LOCK("lock"),
    /** To the next open game (shown while the phone is linked to more than one). */
    SWITCH_GAME("switchGame"),
    /** Makes the phone a pair of wings, or a controller again (Wings). */
    FLY("fly"),
}

enum class Symbol { UP, RIGHT, DOWN, LEFT, MINUS, PLUS, DOT, HOUSE, FLAP }

sealed interface KeyLabel {
    data class Text(val text: String) : KeyLabel
    data class Sign(val symbol: Symbol) : KeyLabel
}

/**
 * What a key shows: its label, what it does in this game, whether a tap leaves it held, whether it beats while held, and what it does
 * while a shift key is held, if that is something else.
 */
data class KeyCap(val label: KeyLabel, val caption: String? = null, val latch: Boolean = false, val turbo: Boolean = false, val second: String? = null)

sealed interface KeyShape {
    data class Circle(val r: Double) : KeyShape
    data class Capsule(val w: Double, val h: Double) : KeyShape
    data class Square(val side: Double) : KeyShape

    val size: Sz get() = when (this) {
        is Circle -> Sz(2 * r, 2 * r)
        is Capsule -> Sz(w, h)
        is Square -> Sz(side, side)
    }

    fun scaled(k: Double): KeyShape = when (this) {
        is Circle -> Circle(r * k)
        is Capsule -> Capsule(w * k, h * k)
        is Square -> Square(side * k)
    }
}

/**
 * Four keys around a centre, north, east, south, west: the left Joy-Con's direction buttons or the right one's ABXY. A finger
 * between two neighbours presses both, within [comboHalfAngle] degrees of the diagonal.
 */
data class Cluster(val keys: List<PadButton>, val caps: List<KeyCap>, val gap: Double, val keyRadius: Double, val comboHalfAngle: Double) {
    val reach get() = gap + keyRadius

    fun keys(at: Pt, center: Pt): Set<PadKey> {
        val dx = at.x - center.x
        val dy = center.y - at.y
        if (hypot(dx, dy) < gap * 0.3) return emptySet()   // the middle presses nothing
        var angle = atan2(dy, dx) * 180 / PI
        if (angle < 0) angle += 360
        return keys.filterIndexed { i, _ ->
            val diff = abs(angle - DIRECTIONS[i])
            min(diff, 360 - diff) < 45 + comboHalfAngle
        }.mapTo(mutableSetOf()) { PadKey.Button(it) }
    }

    companion object {
        private val DIRECTIONS = doubleArrayOf(90.0, 0.0, 270.0, 180.0)
        /** North, east, south, west, y down. */
        val OFFSETS = listOf(Pt(0.0, -1.0), Pt(1.0, 0.0), Pt(0.0, 1.0), Pt(-1.0, 0.0))
    }
}

/**
 * [hidden]: taken off the controller by the player; only the layout editor still draws it. [holds]: the lock key's own button, if it has
 * one, and [caption] its name in this game.
 */
data class Control(val id: String, val kind: Kind, val center: Pt, val side: Side, val hidden: Boolean = false, val holds: PadButton? = null, val caption: String? = null) {
    sealed interface Kind {
        data class Key(val key: PadKey, val shape: KeyShape, val cap: KeyCap) : Kind
        data class Keys(val cluster: Cluster) : Kind
        data class Stick(val side: Side, val ring: Double, val knob: Double) : Kind
        data class Action(val action: PadAction, val radius: Double) : Kind
        /** The Switch's touch screen: under every other control, which take their touches first. */
        data class Screen(val size: Sz) : Kind
        /** Steers a stick from wherever a finger lands on it; under the others too. */
        data class Camera(val side: Side, val size: Sz) : Kind
    }

    /** An area that lies under the other controls. */
    val isArea get() = kind is Kind.Screen || kind is Kind.Camera

    /** Half the control's width and height. */
    val halfSize: Sz get() = when (kind) {
        is Kind.Key -> kind.shape.size.let { Sz(it.w / 2, it.h / 2) }
        is Kind.Keys -> Sz(kind.cluster.reach, kind.cluster.reach)
        is Kind.Stick -> Sz(kind.ring, kind.ring)
        is Kind.Action -> Sz(kind.radius, kind.radius)
        is Kind.Screen -> Sz(kind.size.w / 2, kind.size.h / 2)
        is Kind.Camera -> Sz(kind.size.w / 2, kind.size.h / 2)
    }

    /** The Joy-Con buttons on it. */
    val buttons: List<PadButton> get() = when (kind) {
        is Kind.Key -> listOfNotNull((kind.key as? PadKey.Button)?.button)
        is Kind.Keys -> kind.cluster.keys
        else -> emptyList()
    }

    /** How far a point is from the control, in units of its size: 0 at the centre, 1 on its edge. */
    fun score(p: Pt): Double {
        val dx = p.x - center.x
        val dy = p.y - center.y
        return when (kind) {
            is Kind.Key -> when (val shape = kind.shape) {
                is KeyShape.Circle -> hypot(dx, dy) / shape.r
                is KeyShape.Square -> hypot(dx, dy) / (shape.side * 0.62)
                is KeyShape.Capsule -> {
                    val r = shape.h / 2
                    hypot(max(0.0, abs(dx) - (shape.w / 2 - r)), dy) / r
                }
            }
            is Kind.Keys -> hypot(dx, dy) / kind.cluster.reach
            is Kind.Stick -> hypot(dx, dy) / kind.ring
            is Kind.Action -> hypot(dx, dy) / kind.radius
            is Kind.Screen, is Kind.Camera -> max(abs(dx) / halfSize.w, abs(dy) / halfSize.h)
        }
    }

    /** How far beyond its edge a control still takes a touch (a thumb is wide and lands a little off). */
    val slop: Double get() = when (kind) {
        is Kind.Key -> 1.35
        is Kind.Keys -> 1.25
        is Kind.Stick -> 1.3
        is Kind.Action -> 1.6
        is Kind.Screen, is Kind.Camera -> 1.0
    }
}

/** One Joy-Con's shell: its rectangle, its corners (top left, bottom left, bottom right, top right) and its coloured rail strip. */
data class BodyPiece(val id: String, val side: Side, val rect: Box, val radii: List<Double>, val rail: Box) {
    /** Whether a box of that half size around the point is on the shell whole, off the rail and inside the round corners. */
    fun holds(p: Pt, half: Sz): Boolean {
        if (abs(p.x - rail.midX) < half.w + rail.w / 2 && abs(p.y - rail.midY) < half.h + rail.h / 2) return false
        fun inside(x: Double, y: Double, r: Double) =   // x and y in from the corner
            x >= 0 && y >= 0 && (x >= r || y >= r || (r - x) * (r - x) + (r - y) * (r - y) <= r * r)
        val l = p.x - half.w - rect.x
        val r = rect.x + rect.w - p.x - half.w
        val t = p.y - half.h - rect.y
        val b = rect.y + rect.h - p.y - half.h
        return inside(l, t, radii[0]) && inside(l, b, radii[1]) && inside(r, b, radii[2]) && inside(r, t, radii[3])
    }
}

/** Where an added key goes, as an ExtraKey has it. */
data class Place(val side: String, val x: Double, val up: Double)

/** Where everything goes for a mode and a screen. The drawing and the touch surface both read it, so what you see is what you press. */
data class PadLayout(
    val key: Key, val mode: PadMode, val bodies: List<BodyPiece>, val controls: List<Control>,
    val statusCenter: Pt, val statusWidth: Double, val lightsCenter: Pt,
    /** The screen, dp per design unit, and where the design units count from: x in from either side, y up. */
    val size: Sz, val unit: Double, val origin: Pt,
) {
    /** What tells one layout from another: a change of it lets go of whatever the fingers held. */
    data class Key(val base: String, val switcher: Boolean = false, val flying: Boolean = false, val custom: PadCustom = PadCustom())

    /**
     * The control a new touch lands on, of any kind: the nearest one in units of size, within its slop; an area only where there is no
     * other, the smaller one where two lie on each other.
     */
    fun control(at: Pt): Control? = controls.filter { it.score(at) <= it.slop }
        .minWithOrNull(compareBy({ it.isArea }, { if (it.isArea) it.halfSize.w * it.halfSize.h else it.score(at) }))

    /**
     * The keys under a finger that may slide from key to key (sticks and actions do not take a sliding finger). A key already
     * held keeps the finger a little further out, so it does not flicker on its edge.
     */
    fun keys(at: Pt, holding: Set<PadKey>): Set<PadKey> {
        var best: Control? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (c in controls) {
            val held = when (c.kind) {
                is Control.Kind.Key -> c.kind.key in holding
                is Control.Kind.Keys -> c.kind.cluster.keys.any { PadKey.Button(it) in holding }
                else -> continue
            }
            val s = c.score(at)
            if (s <= c.slop + (if (held) 0.2 else 0.0) && s < bestScore) {
                best = c
                bestScore = s
            }
        }
        return when (val kind = best?.kind) {
            is Control.Kind.Key -> setOf(kind.key)
            is Control.Kind.Keys -> kind.cluster.keys(at, best.center)
            else -> emptySet()
        }
    }

    fun control(action: PadAction) = controls.firstOrNull { (it.kind as? Control.Kind.Action)?.action == action }

    /**
     * Where one more key goes: the place nearest the right thumb's buttons that is on the shell and on nothing else. The middle is
     * left to what is shown there, or an upright Joy-Con's top. null when the controls leave no room.
     */
    fun freePlace(): Place? {
        val thumb = controls.lastOrNull { it.kind is Control.Kind.Keys }?.center ?: return null
        val half = Sz(EXTRA_SIZE.w * unit / 2, EXTRA_SIZE.h * unit / 2)
        val gap = 5 * unit
        var best: Place? = null
        var nearest = Double.POSITIVE_INFINITY
        for (side in listOf("left", "right")) for (x in 0..400 step 4) for (up in 0..400 step 4) {
            val p = Pt(if (side == "left") origin.x + x * unit else size.w - origin.x - x * unit, origin.y - up * unit)
            val d = (p.x - thumb.x) * (p.x - thumb.x) + (p.y - thumb.y) * (p.y - thumb.y)
            if (d >= nearest - 0.001 || (if (mode.upright) p.y < statusCenter.y + 80 + half.h else abs(p.x - size.w / 2) < 108 + half.w) || bodies.none { it.holds(p, half) }) continue
            if (controls.any { c -> !c.isArea && c.halfSize.let { abs(c.center.x - p.x) < it.w + half.w + gap && abs(c.center.y - p.y) < it.h + half.h + gap } }) continue
            nearest = d
            best = Place(side, x.toDouble(), up.toDouble())
        }
        return best
    }

    private fun customized(custom: PadCustom, editing: Boolean): PadLayout {
        // First: drawn under the others
        val camera = custom.camera?.side(mode)?.let { side ->
            Control("camera", Control.Kind.Camera(side, Sz(CAMERA_SIZE.w * unit, CAMERA_SIZE.h * unit)), if (mode.upright) statusCenter else Pt(size.w / 2, size.h * 0.7), side)
        }
        val screen = Control("touchscreen", Control.Kind.Screen(Sz(SCREEN_SIZE.w * unit, SCREEN_SIZE.h * unit)), if (mode.upright) statusCenter else Pt(size.w / 2, size.h * 0.46), mode.side ?: Side.LEFT)
        val fly = if (custom.wings) action(PadAction.FLY, 21 * unit, Side.RIGHT, Pt(size.w - origin.x - 148 * unit, origin.y - 238 * unit)) else null
        /** "A+B": what a key of more than one button presses. */
        fun names(first: String?, also: List<String>?) = (listOfNotNull(first) + also.orEmpty().mapNotNull { PadButton.of(it)?.label }.filter { it != first }).joinToString("+")
        fun second(name: String?) = if (name == ButtonTweak.NOTHING) "–" else PadButton.of(name)?.label
        val added = custom.extras.map { extra ->
            val x = extra.x * unit
            val text = (extra.label ?: names(if (extra.shift == true) tr("Shift") else if (extra.shake == true) tr("Shake") else PadButton.of(extra.sends)?.label, extra.also)).ifEmpty { "?" }
            Control(
                "extra.${extra.id}",
                Control.Kind.Key(PadKey.Extra(extra.id), KeyShape.Capsule(EXTRA_SIZE.w * unit, EXTRA_SIZE.h * unit), KeyCap(KeyLabel.Text(text), latch = extra.latch ?: false, turbo = extra.turbo ?: false, second = second(extra.second))),
                Pt(if (extra.side == "left") origin.x + x else size.w - origin.x - x, origin.y - extra.up * unit),
                mode.side ?: if (extra.side == "left") Side.LEFT else Side.RIGHT,
            )
        }
        fun cap(button: PadButton, old: KeyCap): KeyCap {
            val tweak = custom.buttons[button.id] ?: return old
            val sends = PadButton.of(tweak.sends) ?: button
            val caption = tweak.label ?: if (tweak.shift == true) names(tr("Shift"), tweak.also) else if (sends == button && tweak.also == null) null else names(sends.label, tweak.also)
            return old.copy(caption = caption?.ifEmpty { null }, latch = tweak.latch ?: false, turbo = tweak.turbo ?: false, second = second(tweak.second))
        }
        return copy(
            key = key.copy(custom = custom),
            controls = (listOfNotNull(screen.takeIf { custom.touchScreen }, camera) + controls + listOfNotNull(fly) + added).mapNotNull { c ->
                val tweak = custom.layout[c.id] ?: ControlTweak()
                val hidden = tweak.hidden && c.id != "action.menu"   // without the menu there is no way out
                if (hidden && !editing) return@mapNotNull null
                val k = tweak.scale.coerceIn(0.5, 2.0)
                val kind = when (c.kind) {
                    is Control.Kind.Key -> c.kind.copy(shape = c.kind.shape.scaled(k), cap = (c.kind.key as? PadKey.Button)?.let { cap(it.button, c.kind.cap) } ?: c.kind.cap)
                    is Control.Kind.Keys -> c.kind.cluster.let { old ->
                        Control.Kind.Keys(old.copy(gap = old.gap * k, keyRadius = old.keyRadius * k, caps = old.keys.mapIndexed { i, b -> cap(b, old.caps[i]) }))
                    }
                    is Control.Kind.Stick -> c.kind.copy(ring = c.kind.ring * k, knob = c.kind.knob * k)
                    is Control.Kind.Action -> c.kind.copy(radius = c.kind.radius * k)
                    is Control.Kind.Screen -> Control.Kind.Screen(Sz(c.kind.size.w * k, c.kind.size.h * k))
                    is Control.Kind.Camera -> c.kind.copy(size = Sz(c.kind.size.w * k, c.kind.size.h * k))
                }
                val holds = custom.lock.takeIf { c.id == "action.lock" }
                val new = c.copy(kind = kind, hidden = hidden, holds = holds, caption = holds?.let { custom.buttons[it.id]?.label ?: it.label })
                if (tweak.dx == 0.0 && tweak.dy == 0.0) return@mapNotNull new
                val half = new.halfSize   // moved: never off the screen
                new.copy(center = Pt(within(c.center.x + tweak.dx * unit, half.w, size.w - half.w), within(c.center.y + tweak.dy * unit, half.h, size.h - half.h)))
            },
        )
    }

    /** A big key for each wing where the direction buttons and the right stick are, which nothing in the air needs. */
    private fun wingsSpread(): PadLayout {
        val all = controls.toMutableList()
        for ((side, id, x) in listOf(Triple(Side.LEFT, "cluster.dpad", 190.0), Triple(Side.RIGHT, "stick.right", 194.0))) {
            val old = all.firstOrNull { it.id == id }?.also(all::remove)
            val center = old?.center ?: Pt(if (side == Side.LEFT) origin.x + x * unit else size.w - origin.x - x * unit, origin.y - 58 * unit)
            all += Control("extra.wing.${side.id}", Control.Kind.Key(PadKey.wing(side), KeyShape.Circle(48 * unit), KeyCap(KeyLabel.Sign(Symbol.FLAP), caption = tr("Wing"))), center, side)
        }
        return copy(key = key.copy(flying = true), controls = all)
    }

    companion object {
        /** The width and height of an added key, in design units. */
        val EXTRA_SIZE = Sz(62.0, 38.0)
        /** The touch screen area's, the shape of the Switch's. */
        val SCREEN_SIZE = Sz(240.0, 135.0)
        val CAMERA_SIZE = Sz(220.0, 150.0)

        val EMPTY = PadLayout(Key("empty"), PadMode.PAIR, emptyList(), emptyList(), Pt(0.0, 0.0), 0.0, Pt(0.0, 0.0), Sz(0.0, 0.0), 1.0, Pt(0.0, 0.0))

        fun within(v: Double, low: Double, high: Double) = min(max(v, low), high)

        /**
         * [scale] is the player's Size setting (1 = as designed for a 414-point-tall phone). [switcher] adds the button that goes to
         * the next open game, beside the menu's. [custom] is what the game's profile changes; [editing] keeps the controls it hides,
         * marked. [flying] puts a key for each wing where the inner thumb controls are.
         */
        fun make(mode: PadMode, size: Sz, insets: Insets, scale: Double = 1.0, switcher: Boolean = false, custom: PadCustom = PadCustom(), editing: Boolean = false, flying: Boolean = false): PadLayout {
            if (size.w <= 200 || size.h <= 150) return EMPTY
            val base = when (mode) {
                PadMode.PAIR -> pair(size, insets, scale)
                PadMode.LEFT, PadMode.RIGHT -> single(mode, size, insets, scale)
                PadMode.LEFT_UP, PadMode.RIGHT_UP -> standing(mode, size, insets, scale)
            }
            val layout = base.customized(custom, editing).let { it.copy(key = it.key.copy(switcher = switcher)) }.let { if (flying && custom.wings) it.wingsSpread() else it }
            val menu = layout.control(PadAction.MENU)
            if (!switcher || menu == null) return layout
            val radius = (menu.kind as Control.Kind.Action).radius
            return layout.copy(controls = layout.controls + action(PadAction.SWITCH_GAME, radius, menu.side, Pt(menu.center.x + 2.8 * radius, menu.center.y)))
        }

        private val ARROWS = listOf(Symbol.UP, Symbol.RIGHT, Symbol.DOWN, Symbol.LEFT).map { KeyCap(KeyLabel.Sign(it)) }
        private fun letters(vararg text: String) = text.map { KeyCap(KeyLabel.Text(it)) }
        private fun key(b: PadButton, shape: KeyShape, text: String, at: Pt) = Control("key.${b.id}", Control.Kind.Key(PadKey.Button(b), shape, KeyCap(KeyLabel.Text(text))), at, b.side)
        private fun key(b: PadButton, shape: KeyShape, symbol: Symbol, at: Pt) = Control("key.${b.id}", Control.Kind.Key(PadKey.Button(b), shape, KeyCap(KeyLabel.Sign(symbol))), at, b.side)
        private fun stick(side: Side, ring: Double, knob: Double, at: Pt) = Control(if (side == Side.LEFT) "stick.left" else "stick.right", Control.Kind.Stick(side, ring, knob), at, side)
        private fun cluster(name: String, c: Cluster, side: Side, at: Pt) = Control("cluster.$name", Control.Kind.Keys(c), at, side)
        private fun action(a: PadAction, radius: Double, side: Side, at: Pt) = Control("action.${a.id}", Control.Kind.Action(a, radius), at, side)

        private fun layoutKey(mode: PadMode, size: Sz, insets: Insets, scale: Double) =
            Key("${mode.id} ${size.w.toInt()}x${size.h.toInt()} ${insets.leading.toInt()} ${insets.trailing.toInt()} ${insets.bottom.toInt()} ${(scale * 100).toInt()}")

        // Where the thumbs are. Held sideways in both hands, a phone's thumbs pivot near its lower outer corners and reach about 250 dp
        // in from the side: every control sits within that, sized in dp (times the player's Size setting), not stretched across the
        // screen; a wide phone gets a wider gap in the middle instead. The controls used most are lowest and outermost, the next ones
        // inward and a little lower, the shoulders just above them in the outer column, the small system buttons above the inner ones.
        // No control comes near the top or bottom edge, where the system waits for its own gestures, and the shells stay clear of the
        // camera cutout, which sits inside the side inset (its last 10 dp are only margin).

        private const val SHELL_MARGIN = 8.0

        /** The y range controls may use, top and bottom: clear of the edges. */
        private fun controlBand(h: Double, insets: Insets, extra: Double = 0.0) = SHELL_MARGIN + 10 + extra to h - max(insets.bottom, 20.0) - 16

        /** Where a shell's outer edge goes: just clear of the camera cutout. */
        private fun shellEdge(insets: Insets) = max(max(insets.leading, insets.trailing) - 10, SHELL_MARGIN)

        /** Dp per design unit: the phone's height against the 414 the layout was drawn for, times the Size setting. */
        private fun unit(h: Double, scale: Double) = (h / 414).coerceIn(0.85, 1.1) * scale.coerceIn(0.7, 1.4)

        /**
         * The phone held sideways in both hands as a Joy-Con pair: the left Joy-Con's shell on the left, the right one's on the right,
         * the player lights, the status and the menu button in the gap between them. x is measured in from the outer edge of the
         * controls, y up from the bottom of the control band.
         */
        private fun pair(size: Sz, insets: Insets, scale: Double): PadLayout {
            val w = size.w
            val h = size.h
            val edge = shellEdge(insets)
            val (top, bottom) = controlBand(h, insets)
            val rail = 7.0
            val pad = 6.0
            val reach = 256.0   // design units from the controls' outer edge to the innermost control's inner edge
            // The halves' controls never meet in the middle: on a narrow phone the layout shrinks to keep a 110 dp gap
            val u = minOf(unit(h, scale), ((w - 110) / 2 - edge - pad - rail - 8) / reach, (bottom - top) / 272)
            val shellW = pad + reach * u + 8 + rail
            val shellH = h - 2 * SHELL_MARGIN
            val outer = min(shellW * 0.42, shellH * 0.3)
            val inner = 16.0
            val bodies = listOf(
                BodyPiece("body.left", Side.LEFT, Box(edge, SHELL_MARGIN, shellW, shellH), listOf(outer, outer, inner, inner), Box(edge + shellW - rail, SHELL_MARGIN, rail, shellH)),
                BodyPiece("body.right", Side.RIGHT, Box(w - edge - shellW, SHELL_MARGIN, shellW, shellH), listOf(inner, inner, outer, outer), Box(w - edge - shellW, SHELL_MARGIN, rail, shellH)),
            )
            val ox = edge + pad
            fun l(x: Double, up: Double) = Pt(ox + x * u, bottom - up * u)
            fun r(x: Double, up: Double) = Pt(w - ox - x * u, bottom - up * u)
            val shoulder = KeyShape.Capsule(88 * u, 40 * u)
            val small = KeyShape.Circle(17 * u)
            val controls = listOf(
                stick(Side.LEFT, 56 * u, 30 * u, l(74.0, 96.0)),
                cluster("dpad", Cluster(StickRule.buttons(Side.LEFT, PadMode.PAIR), ARROWS, 36 * u, 21 * u, 22.5), Side.LEFT, l(190.0, 58.0)),
                key(PadButton.L, shoulder, "L", l(58.0, 186.0)),
                key(PadButton.ZL, shoulder, "ZL", l(58.0, 236.0)),
                key(PadButton.MINUS, small, Symbol.MINUS, l(190.0, 148.0)),
                key(PadButton.CAPTURE, KeyShape.Square(30 * u), Symbol.DOT, l(190.0, 196.0)),
                action(PadAction.LOCK, 21 * u, Side.LEFT, l(148.0, 238.0)),

                cluster("face", Cluster(StickRule.buttons(Side.RIGHT, PadMode.PAIR), letters("X", "A", "B", "Y"), 42 * u, 25 * u, 10.0), Side.RIGHT, r(78.0, 100.0)),
                stick(Side.RIGHT, 50 * u, 27 * u, r(194.0, 58.0)),
                key(PadButton.R, shoulder, "R", r(58.0, 196.0)),
                key(PadButton.ZR, shoulder, "ZR", r(58.0, 246.0)),
                key(PadButton.PLUS, small, Symbol.PLUS, r(194.0, 148.0)),
                key(PadButton.HOME, small, Symbol.HOUSE, r(194.0, 196.0)),

                action(PadAction.MENU, 20.0, Side.LEFT, Pt(w / 2, bottom - 30)),
            )
            val gap = w - 2 * (edge + shellW)
            return PadLayout(layoutKey(PadMode.PAIR, size, insets, scale), PadMode.PAIR, bodies, controls, Pt(w / 2, h * 0.46), min(gap - 24, 220.0), Pt(w / 2, top + 12), size, u, Pt(ox, bottom))
        }

        /**
         * One Joy-Con held sideways, rail away from the player and stick on the left, as one shell across the screen. The stick sits at
         * the left thumb, the face buttons at the right one, SL and SR (a sideways Joy-Con's shoulders) above each, the rest inward. The
         * face buttons keep the upright Joy-Con's names, turned with it (dm/host/pad_jc1.h, jc1_sideways_buttons): on the left one Right
         * is on top, Down on the right, Left below and Up on the left; on the right one Y, X, A and B.
         */
        private fun single(mode: PadMode, size: Sz, insets: Insets, scale: Double): PadLayout {
            val side = if (mode == PadMode.LEFT) Side.LEFT else Side.RIGHT
            val w = size.w
            val h = size.h
            val edge = shellEdge(insets)
            val rail = 8.0
            val (top, bottom) = controlBand(h, insets, rail)
            val shellH = h - 2 * SHELL_MARGIN
            val outer = min(shellH * 0.4, 160.0)
            val body = BodyPiece("body", side, Box(edge, SHELL_MARGIN, w - 2 * edge, shellH), listOf(18.0, outer, outer, 18.0), Box(edge, SHELL_MARGIN, w - 2 * edge, rail))
            val u = minOf(unit(h, scale), (w / 2 - edge - 30) / 276, (bottom - top) / 250)
            val ox = edge + 8
            fun l(x: Double, up: Double) = Pt(ox + x * u, bottom - up * u)
            fun r(x: Double, up: Double) = Pt(w - ox - x * u, bottom - up * u)
            val railKey = KeyShape.Capsule(124 * u, 44 * u)
            val shoulder = KeyShape.Capsule(76 * u, 40 * u)
            val small = KeyShape.Circle(17 * u)
            val controls = if (side == Side.LEFT) listOf(
                stick(Side.LEFT, 64 * u, 33 * u, l(96.0, 100.0)),
                cluster("face", Cluster(StickRule.buttons(Side.LEFT, PadMode.LEFT), ARROWS, 50 * u, 29 * u, 10.0), Side.LEFT, r(110.0, 100.0)),
                key(PadButton.LEFT_SL, railKey, "SL", l(96.0, 220.0)),
                key(PadButton.LEFT_SR, railKey, "SR", r(110.0, 220.0)),
                key(PadButton.L, shoulder, "L", l(226.0, 60.0)),
                key(PadButton.ZL, shoulder, "ZL", l(226.0, 116.0)),
                key(PadButton.MINUS, small, Symbol.MINUS, l(226.0, 176.0)),
                key(PadButton.CAPTURE, KeyShape.Square(30 * u), Symbol.DOT, r(236.0, 176.0)),
                action(PadAction.LOCK, 24 * u, Side.LEFT, r(236.0, 110.0)),
            ) else listOf(
                stick(Side.RIGHT, 64 * u, 33 * u, l(96.0, 100.0)),
                cluster("face", Cluster(StickRule.buttons(Side.RIGHT, PadMode.RIGHT), letters("Y", "X", "A", "B"), 50 * u, 29 * u, 10.0), Side.RIGHT, r(110.0, 100.0)),
                key(PadButton.RIGHT_SL, railKey, "SL", l(96.0, 220.0)),
                key(PadButton.RIGHT_SR, railKey, "SR", r(110.0, 220.0)),
                key(PadButton.R, shoulder, "R", r(236.0, 60.0)),
                key(PadButton.ZR, shoulder, "ZR", r(236.0, 116.0)),
                key(PadButton.PLUS, small, Symbol.PLUS, r(236.0, 176.0)),
                key(PadButton.HOME, small, Symbol.HOUSE, l(226.0, 176.0)),
                action(PadAction.LOCK, 24 * u, Side.RIGHT, l(226.0, 110.0)),
            )
            return PadLayout(layoutKey(mode, size, insets, scale), mode, listOf(body), controls + action(PadAction.MENU, 20.0, side, Pt(w / 2, bottom - 30)),
                             Pt(w / 2, h * 0.42), max(min(w - 2 * (ox + 300 * u), 220.0), 110.0), Pt(w / 2, top + 12), size, u, Pt(ox, bottom))
        }

        /**
         * One Joy-Con held upright, the phone standing in one hand: the rail on the side the Joy-Con has it, the stick and the face
         * buttons one above the other as on the real one (the right one's stick below, the left one's above), within a thumb's reach
         * from the bottom; the shoulders and SL and SR over them, and the status at the top. x counts from the middle, away from the rail.
         */
        private fun standing(mode: PadMode, size: Sz, insets: Insets, scale: Double): PadLayout {
            val right = mode == PadMode.RIGHT_UP
            val side = if (right) Side.RIGHT else Side.LEFT
            val w = size.w
            val h = size.h
            val edge = SHELL_MARGIN
            val rail = 8.0
            val shellTop = max(insets.top - 10, SHELL_MARGIN)   // clear of the camera
            val shellW = w - 2 * edge
            val shellH = h - shellTop - SHELL_MARGIN
            val outer = min(shellW * 0.3, 130.0)
            val inner = 40.0
            val body = BodyPiece("body", side, Box(edge, shellTop, shellW, shellH), if (right) listOf(18.0, inner, outer, outer) else listOf(outer, outer, inner, 18.0),
                                 Box(if (right) edge else edge + shellW - rail, shellTop, rail, shellH))
            val top = shellTop + 10
            val bottom = h - max(insets.bottom, 20.0) - 16
            val u = minOf(unit(w, scale), (shellW - rail - 16) / 352, (bottom - top) / 748)
            val away = if (right) 1 else -1
            val middle = w / 2 + away * rail / 2
            fun p(x: Double, up: Double) = Pt(middle + away * x * u, bottom - up * u)
            val shoulder = KeyShape.Capsule(150 * u, 46 * u)
            val railKey = KeyShape.Capsule(96 * u, 38 * u)
            val small = KeyShape.Circle(17 * u)
            fun face(caps: List<KeyCap>) = Cluster(StickRule.buttons(side, mode), caps, 50 * u, 29 * u, 10.0)
            val controls = if (right) listOf(
                stick(Side.RIGHT, 64 * u, 33 * u, p(0.0, 138.0)),
                cluster("face", face(letters("X", "A", "B", "Y")), Side.RIGHT, p(0.0, 302.0)),
                key(PadButton.R, shoulder, "R", p(-84.0, 418.0)),
                key(PadButton.ZR, shoulder, "ZR", p(84.0, 418.0)),
                key(PadButton.RIGHT_SL, railKey, "SL", p(-110.0, 474.0)),
                key(PadButton.RIGHT_SR, railKey, "SR", p(110.0, 474.0)),
                key(PadButton.PLUS, small, Symbol.PLUS, p(0.0, 474.0)),
                key(PadButton.HOME, small, Symbol.HOUSE, p(130.0, 26.0)),
            ) else listOf(
                stick(Side.LEFT, 64 * u, 33 * u, p(0.0, 317.0)),
                cluster("face", face(ARROWS), Side.LEFT, p(0.0, 153.0)),
                key(PadButton.L, shoulder, "L", p(-84.0, 418.0)),
                key(PadButton.ZL, shoulder, "ZL", p(84.0, 418.0)),
                key(PadButton.LEFT_SL, railKey, "SL", p(-110.0, 474.0)),
                key(PadButton.LEFT_SR, railKey, "SR", p(110.0, 474.0)),
                key(PadButton.MINUS, small, Symbol.MINUS, p(0.0, 474.0)),
                key(PadButton.CAPTURE, KeyShape.Square(30 * u), Symbol.DOT, p(130.0, 26.0)),
            )
            return PadLayout(layoutKey(mode, size, insets, scale), mode, listOf(body),
                             controls + action(PadAction.LOCK, 24 * u, side, p(-130.0, 26.0)) + action(PadAction.MENU, 20.0, side, p(0.0, 26.0)),
                             Pt(middle, (top + 24 + bottom - 505 * u) / 2), min(w - 80, 260.0), Pt(middle, top + 12), size, u, Pt(edge + 8, bottom))
        }
    }
}
