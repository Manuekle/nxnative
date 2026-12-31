package io.github.nxnative.pad.model

import io.github.nxnative.pad.link.GameInfo

/** Which Joy-Con a control or a button belongs to. */
enum class Side(
    /** Its name in a profile (Profiles.kt, `sticks`). */
    val id: String,
) { LEFT("left"), RIGHT("right") }

/**
 * How the phone is held: both Joy-Cons at once, or one of them on its own, sideways across the phone or upright, the phone standing up
 * in one hand.
 */
enum class PadMode(val id: String, private val english: String) {
    PAIR("pair", "Pair"),
    LEFT("left", "Left Joy-Con"),
    RIGHT("right", "Right Joy-Con"),
    LEFT_UP("leftUp", "Left Joy-Con, upright"),
    RIGHT_UP("rightUp", "Right Joy-Con, upright");

    val title get() = tr(english)

    /** The Joy-Con that is on its own; null for a pair. */
    val side: Side? get() = when (this) { PAIR -> null; LEFT, LEFT_UP -> Side.LEFT; RIGHT, RIGHT_UP -> Side.RIGHT }

    /** One Joy-Con held upright: the screen stands up too, and the picture's frame is the Joy-Con's own. */
    val upright: Boolean get() = this == LEFT_UP || this == RIGHT_UP

    /** The same Joy-Con held upright or sideways; a pair stays one. */
    fun held(upright: Boolean) = when (side) {
        Side.LEFT -> if (upright) LEFT_UP else LEFT
        Side.RIGHT -> if (upright) RIGHT_UP else RIGHT
        null -> this
    }

    /** The Joy-Cons this mode stands for, as the host's dm_joy_attach counts them: bit 0 the left one, bit 1 the right one. */
    val sides: Int get() = when (side) { null -> 0b11; Side.LEFT -> 0b01; Side.RIGHT -> 0b10 }

    /** Whether the Joy-Con(s) of this mode have the button. */
    fun has(button: PadButton) = side == null || button.side == side

    /**
     * Which controllers a game takes, as nn::hid::NpadStyleTag bits: 0 Pro Controller, 1 Handheld, 2 a Joy-Con pair, 3 a left
     * Joy-Con alone, 4 a right one alone. The host gives a pair as either of the first and the third.
     */
    fun fits(styles: Long) = when (side) {
        null -> styles and 0b00101L != 0L
        Side.LEFT -> styles and 0b01000L != 0L
        Side.RIGHT -> styles and 0b10000L != 0L
    }

    /**
     * One Joy-Con in a game that takes a pair and none on its own: the phone is both halves then (PadSnapshot.asPair). Half a pair is no
     * controller to such a game, which asks for the other half without end.
     */
    fun standsForPair(styles: Long) = side != null && styles != 0L && !fits(styles) && PAIR.fits(styles)

    /** What a game that takes [styles] gets from the phone held as this. */
    fun played(styles: Long) = if (standsForPair(styles)) PAIR else this

    companion object {
        /** The ones to choose from; a single Joy-Con is upright or not by a switch of its own. */
        val choices = listOf(PAIR, LEFT, RIGHT)

        fun of(id: String?): PadMode? = entries.firstOrNull { it.id == id }

        /** A game that takes a pair and nothing smaller or bigger now: one with [BuiltInProfile.wings] is flying. */
        fun pairOnly(styles: Long) = styles and 0b00100L != 0L && styles and 0b11001L == 0L

        /**
         * How to hold the phone for a game that takes [styles] now (0: not known) and wants a Joy-Con on its own held as [hold] says:
         * as preferred while that fits. [oneHand]: the game's pair is played with one hand too ([BuiltInProfile.oneHand]), so the preferred
         * Joy-Con stays and stands for it, upright as a pair's are.
         */
        fun following(preferred: PadMode, styles: Long, hold: GameInfo.Hold, oneHand: Boolean = false): PadMode {
            if (oneHand && preferred.standsForPair(styles)) return preferred.held(upright = true)
            val fits = if (styles == 0L || preferred.fits(styles)) preferred else listOf(PAIR, RIGHT, LEFT).firstOrNull { it.fits(styles) } ?: preferred
            return if (hold == GameInfo.Hold.UNKNOWN) fits else fits.held(upright = hold == GameInfo.Hold.UPRIGHT)
        }
    }
}

/**
 * A Joy-Con (Switch 1) button. Each one belongs to one Joy-Con, the way the hardware reports it. [bit] is the
 * nn::hid::NpadButton bit (dm/host/dm_input.h, DM_BTN_*); Home and Capture are not NpadButtons, and have [extra] instead.
 */
enum class PadButton(val id: String, val side: Side, private val english: String, val bit: Int? = null, val extra: Int? = null) {
    A("a", Side.RIGHT, "A", 0), B("b", Side.RIGHT, "B", 1), X("x", Side.RIGHT, "X", 2), Y("y", Side.RIGHT, "Y", 3),
    LS("ls", Side.LEFT, "Left stick", 4), RS("rs", Side.RIGHT, "Right stick", 5),
    L("l", Side.LEFT, "L", 6), R("r", Side.RIGHT, "R", 7), ZL("zl", Side.LEFT, "ZL", 8), ZR("zr", Side.RIGHT, "ZR", 9),
    PLUS("plus", Side.RIGHT, "+", 10), MINUS("minus", Side.LEFT, "−", 11),
    LEFT("left", Side.LEFT, "Left", 12), UP("up", Side.LEFT, "Up", 13), RIGHT("right", Side.LEFT, "Right", 14), DOWN("down", Side.LEFT, "Down", 15),
    LEFT_SL("leftSL", Side.LEFT, "SL (left)", 24), LEFT_SR("leftSR", Side.LEFT, "SR (left)", 25),
    RIGHT_SL("rightSL", Side.RIGHT, "SL (right)", 26), RIGHT_SR("rightSR", Side.RIGHT, "SR (right)", 27),
    HOME("home", Side.RIGHT, "Home", extra = 0), CAPTURE("capture", Side.LEFT, "Capture", extra = 1);

    /** Its name, as the Joy-Con prints it. */
    val label get() = tr(english)

    companion object {
        fun of(id: String?): PadButton? = entries.firstOrNull { it.id == id }
    }
}

/** A key on the screen: one of the Joy-Con's, or one added to it (Profiles.kt, ExtraKey). */
sealed interface PadKey {
    data class Button(val button: PadButton) : PadKey
    data class Extra(val id: String) : PadKey

    companion object {
        /** The keys that flap one wing (Wings), on the controller while the phone flies. */
        fun wing(side: Side): PadKey = Extra("wing." + side.id)
    }
}

data class Vec2(val x: Float = 0f, val y: Float = 0f) {
    companion object { val ZERO = Vec2() }
}

data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
}

/**
 * What the fingers on the screen hold right now, in the frame of the picture the phone draws: sticks run from -1 to 1 with y
 * up. In a single-Joy-Con mode that frame is the sideways Joy-Con's.
 */
data class InputFrame(
    val keys: Set<PadKey> = emptySet(), val leftStick: Vec2 = Vec2.ZERO, val rightStick: Vec2 = Vec2.ZERO,
    /** The fingers on the touch screen area, if the layout has it. */
    val touches: List<TouchPoint> = emptyList(),
    /** A shift key is held: the keys that have a second function do that now. */
    val shifted: Boolean = false,
    /** The keys that stay held with no finger on them. */
    val locked: Set<PadKey> = emptySet(),
    /** The lock key was tapped: the next key pressed is locked. */
    val arming: Boolean = false,
) {
    operator fun get(side: Side) = if (side == Side.LEFT) leftStick else rightStick
    fun with(side: Side, stick: Vec2) = if (side == Side.LEFT) copy(leftStick = stick) else copy(rightStick = stick)
}

/** A finger on the Switch's touch screen: its slot, and its place in 65536ths of the screen's width and height from the top left. */
data class TouchPoint(val id: Int, val x: Int, val y: Int) {
    companion object {
        /** [x] and [y] run from 0 to 1 over the area; a finger that slides off its edge stays on the screen's. */
        fun of(id: Int, x: Double, y: Double): TouchPoint {
            fun whole(v: Double) = (v * 65536).coerceIn(0.0, 65535.0).toInt()
            return TouchPoint(id, whole(x), whole(y))
        }
    }
}
