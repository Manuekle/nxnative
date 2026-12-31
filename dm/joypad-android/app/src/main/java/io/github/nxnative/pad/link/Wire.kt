package io.github.nxnative.pad.link

import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.Vec3
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.floor

/** The NXPD wire format: little-endian UDP datagrams between the phone and the game's host (dm/joypad/README.md, "Protocol"). */
object Wire {
    const val MAGIC = 0x4450584E   // "NXPD" in memory order
    const val VERSION = 2
    const val DEFAULT_PORT = 48620
    const val SERVICE_TYPE = "_nxpad._udp"
    const val MAX_MOTION_SAMPLES = 4
    const val MAX_TOUCHES = 10

    // Phone to host
    const val HELLO = 0x01
    const val INPUT = 0x02
    const val BYE = 0x03
    const val PING = 0x04
    const val PAIR = 0x05
    const val TOUCH = 0x06
    // Host to phone
    const val WELCOME = 0x81
    const val RUMBLE = 0x82
    const val LIGHTS = 0x83
    const val PONG = 0x84
    const val KICK = 0x85
    const val PAIRED = 0x86
    const val CHALLENGE = 0x87
    const val GAME = 0x88

    /** What the phone pretends to be: a Joy-Con. Joy-Con 2 (C button, mouse sensor) would be 2. */
    private const val JOY_CON = 1

    // HELLO's features
    const val HAS_MOTION = 1
    const val HAS_RUMBLE = 2
    /** In WELCOME's flags only: the host takes TOUCH. */
    const val TAKES_TOUCH = 4

    // KICK's reasons
    const val KICK_FULL = 1
    const val KICK_CLOSING = 2
    const val KICK_UNSUPPORTED = 3
    const val KICK_NOT_PAIRED = 4

    /** PAIR's method: the six digits typed, or the token of the QR code the Mac shows. */
    const val METHOD_CODE = 1
    const val METHOD_QR = 2

    /** PAIRED's result. */
    enum class PairResult {
        OK, WRONG,
        /** No pairing window is open in that game. */
        CLOSED,
        /** Too many wrong codes: the Mac shows a new one. */
        RENEWED,
    }

    sealed interface Incoming {
        data class Welcomed(val player: Int, val sides: Int, val lights: Int, val flags: Int, val title: String) : Incoming
        data class Rumble(val motors: List<Vibration>) : Incoming
        data class Lights(val lights: Int) : Incoming
        data class Pong(val sentNs: Long) : Incoming
        data class Kick(val reason: Int) : Incoming
        class Paired(val result: PairResult, val host: Long, val nonce: ByteArray, val confirm: ByteArray, val macName: String, val game: String) : Incoming
        class Challenge(val host: Long, val nonce: ByteArray) : Incoming
        data class Game(val info: GameInfo) : Incoming
    }

    // Phone to host

    /** HELLO; [auth] answers the host's CHALLENGE ([PairCrypto.helloAuth]). The first one goes without. */
    fun hello(seq: Int, clientID: Long, sides: Int, features: Int, name: String, auth: ByteArray?) = WireWriter(HELLO, seq).run {
        u64(clientID); u8(sides); u8(JOY_CON); u8(features); u8(0)
        string(name, 32)
        auth?.let { bytes(it) }
        data()
    }

    fun pair(seq: Int, clientID: Long, method: Int, nonce: ByteArray, proof: ByteArray, name: String) = WireWriter(PAIR, seq).run {
        u64(clientID); u8(method); u8(0); u16(0)
        bytes(nonce); bytes(proof)
        string(name, 32)
        data()
    }

    fun input(seq: Int, nowNs: Long, sides: Int, s: PadSnapshot, motion: List<MotionSample>) = WireWriter(INPUT, seq).run {
        u64(nowNs); u8(sides); u8(s.extras); u16(0)
        u32(s.leftButtons); u16(s.leftStick.x.toInt()); u16(s.leftStick.y.toInt())
        u32(s.rightButtons); u16(s.rightStick.x.toInt()); u16(s.rightStick.y.toInt())
        val samples = motion.takeLast(MAX_MOTION_SAMPLES)
        u8(samples.size); u8(0); u16(0)
        for (m in samples) {
            // How long before this packet the sample was taken; the host dates it from the packet's arrival.
            u32(((nowNs - m.timeNs) / 1000).coerceIn(0L, 0xFFFFFFFFL).toInt())
            f32(m.acc.x); f32(m.acc.y); f32(m.acc.z)
            f32(m.rot.x); f32(m.rot.y); f32(m.rot.z)
        }
        data()
    }

    /** The whole set of fingers on the touch screen area; none lifts them all. */
    fun touch(seq: Int, points: List<TouchPoint>) = WireWriter(TOUCH, seq).run {
        val sent = points.take(MAX_TOUCHES)
        u8(sent.size)
        for (p in sent) { u8(p.id); u16(p.x); u16(p.y) }
        data()
    }

    fun ping(seq: Int, nowNs: Long) = WireWriter(PING, seq).run { u64(nowNs); data() }

    fun bye(seq: Int) = WireWriter(BYE, seq).data()

    // Host to phone

    fun parse(data: ByteArray, length: Int = data.size): Incoming? {
        val b = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        if (length < 12 || b.getInt() != MAGIC || b.get().toInt() != VERSION) return null
        val kind = b.u8()
        b.position(12)
        return try {
            when (kind) {
                WELCOME -> Incoming.Welcomed(b.u8(), b.u8(), b.u8(), b.u8(), b.string())
                RUMBLE -> Incoming.Rumble(List(2) { Vibration(b.getFloat(), b.getFloat(), b.getFloat(), b.getFloat()) })
                LIGHTS -> Incoming.Lights(b.u8())
                PONG -> Incoming.Pong(b.getLong())
                KICK -> Incoming.Kick(if (b.hasRemaining()) b.u8() else 0)
                PAIRED -> {
                    val result = PairResult.entries.getOrNull(b.u8()) ?: return null
                    b.bytes(7)
                    Incoming.Paired(result, b.getLong(), b.bytes(16), b.bytes(32), b.string(), b.string())
                }
                CHALLENGE -> Incoming.Challenge(b.getLong(), b.bytes(16))
                GAME -> {
                    val slots = b.u8(); val wanted = b.u8(); val playing = b.u8(); val phones = b.u8(); val use = b.u8()
                    val hold = GameInfo.Hold.entries.getOrElse(b.u8()) { GameInfo.Hold.UNKNOWN }
                    b.bytes(2)
                    Incoming.Game(GameInfo(slots, wanted, playing, phones, GameInfo.Use.entries.getOrElse(use) { GameInfo.Use.UNUSED }, b.getInt().toLong() and 0xFFFFFFFFL, hold))
                }
                else -> null
            }
        } catch (_: java.nio.BufferUnderflowException) {
            null
        }
    }

    private fun ByteBuffer.u8() = get().toInt() and 0xFF
    private fun ByteBuffer.bytes(n: Int) = ByteArray(n).also { get(it) }

    /** A length byte and UTF-8; nothing when it is cut short. */
    private fun ByteBuffer.string(): String {
        if (!hasRemaining()) return ""
        val n = u8()
        return if (remaining() < n) "" else String(bytes(n), Charsets.UTF_8)
    }
}

/**
 * The pairing's HMAC-SHA256s, as dm/host/pad_net.h computes them: the label's bytes, the host's and the phone's IDs (8 bytes
 * each, little endian), then the rest.
 */
object PairCrypto {
    private fun mac(key: ByteArray, label: String, host: Long, client: Long, extra: ByteArray = ByteArray(0)): ByteArray {
        val ids = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(host).putLong(client).array()
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            update(label.toByteArray())
            update(ids)
            doFinal(extra)
        }
    }

    /** What PAIR proves; [secret] is the six digits as text, or the QR code's token. */
    fun proof(secret: ByteArray, host: Long, client: Long, nonce: ByteArray) = mac(secret, "NXPD pair", host, client, nonce)

    fun key(secret: ByteArray, host: Long, client: Long, phoneNonce: ByteArray, hostNonce: ByteArray) =
        mac(secret, "NXPD key", host, client, phoneNonce + hostNonce)

    fun confirm(key: ByteArray, host: Long, client: Long) = mac(key, "NXPD paired", host, client)

    fun helloAuth(key: ByteArray, host: Long, client: Long, challenge: ByteArray, sides: Int) =
        mac(key, "NXPD hello", host, client, challenge + sides.toByte())

    /** Compares in constant time. */
    fun equal(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    fun random(count: Int) = ByteArray(count).also { SecureRandom().nextBytes(it) }
}

/** A stick as the host takes it: -32767...32767, y up. */
data class StickValue(val x: Short = 0, val y: Short = 0) {
    constructor(v: Vec2) : this(quantize(v.x), quantize(v.y))

    private companion object {
        /** Rounded half away from zero, as Swift's rounded(). */
        fun quantize(f: Float): Short {
            val v = f.toDouble().coerceIn(-1.0, 1.0) * 32767
            return (if (v < 0) -floor(-v + 0.5) else floor(v + 0.5)).toInt().toShort()
        }
    }
}

/** The state one input packet carries: each Joy-Con's NpadButtons and stick, in the upright Joy-Con's frame. [extras]: bit 0 Home, bit 1 Capture. */
data class PadSnapshot(
    val leftButtons: Int = 0, val rightButtons: Int = 0, val leftStick: StickValue = StickValue(), val rightStick: StickValue = StickValue(), val extras: Int = 0,
) {
    companion object {
        /**
         * What the keys send, as the Joy-Cons report it: each one's NpadButtons, and its stick in the upright Joy-Con's frame. A
         * Joy-Con drawn sideways has its stick turned back a quarter (dm/host/pad_jc1.h's jc1_sideways_stick, undone).
         */
        fun of(buttons: Set<PadButton>, left: Vec2, right: Vec2, mode: PadMode): PadSnapshot {
            fun bits(side: Side) = buttons.filter { it.side == side }.fold(0) { all, b -> b.bit?.let { all or (1 shl it) } ?: all }
            return PadSnapshot(
                bits(Side.LEFT), bits(Side.RIGHT),
                when (mode) { PadMode.PAIR, PadMode.LEFT_UP -> StickValue(left); PadMode.LEFT -> StickValue(Vec2(left.y, -left.x)); else -> StickValue() },
                when (mode) { PadMode.PAIR, PadMode.RIGHT_UP -> StickValue(right); PadMode.RIGHT -> StickValue(Vec2(-right.y, right.x)); else -> StickValue() },
                buttons.fold(0) { all, b -> b.extra?.let { all or (1 shl it) } ?: all },
            )
        }

        /**
         * One Joy-Con that stands for a pair ([PadMode.standsForPair]): its stick, L or R and ZL or ZR are both halves', and its four
         * face keys are X, A, B and Y by where they lie. A pair is held upright, so the stick is as the picture has it.
         */
        fun asPair(buttons: Set<PadButton>, stick: Vec2, mode: PadMode): PadSnapshot {
            val side = mode.side ?: return of(buttons, stick, stick, mode)
            val face = StickRule.buttons(side, mode).zip(StickRule.buttons(Side.RIGHT, PadMode.PAIR)).toMap()
            val both = buttons.flatMapTo(mutableSetOf()) { b ->
                when (b) {
                    PadButton.L, PadButton.R -> listOf(PadButton.L, PadButton.R)
                    PadButton.ZL, PadButton.ZR -> listOf(PadButton.ZL, PadButton.ZR)
                    PadButton.MINUS -> listOf(PadButton.PLUS)   // the one button for the game's menu that a left Joy-Con has
                    else -> listOf(face[b] ?: b)
                }
            }
            return of(both, stick, stick, PadMode.PAIR)
        }
    }
}

/** What the game takes and who plays (GAME): sent after WELCOME, on every change and every 2 s. A host from before it never does. */
data class GameInfo(
    /** Players the game supports, 0 while it has not said. */
    val slots: Int = 0,
    /** Players its controller screen last asked for, 0 for none. */
    val wanted: Int = 0,
    /** Players the game sees now. */
    val playing: Int = 0,
    /** Phones linked to this game. */
    val phones: Int = 0,
    val use: Use = Use.PLAYS,
    /** The controllers it takes now, nn::hid::NpadStyleTag bits; 0 while it has not said. */
    val styles: Long = 0,
    val hold: Hold = Hold.UNKNOWN,
) {
    /** How the game wants a Joy-Con on its own held (nn::hid::SetNpadJoyHoldType); unknown: it has not said, or its host is from before hosts told. */
    enum class Hold { UNKNOWN, UPRIGHT, SIDEWAYS }

    enum class Use {
        /** The game has no place for this phone's player. */
        UNUSED, PLAYS,
        /** The game takes one player, and this phone plays as that one too. */
        FEEDS_FIRST,
    }
}

/**
 * One six-axis sample in the upright frame of the Joy-Con(s) the phone stands for: x the short axis (right), y the long axis
 * (toward the top), z out of the face. Acceleration is the gravity direction in G ((0, 0, -1) face up), rotation in rad/s.
 */
data class MotionSample(val timeNs: Long, val acc: Vec3, val rot: Vec3)

/** One HD Rumble actuator's state, as the host's dm_vibration. Of two, the first is the left Joy-Con's. */
data class Vibration(val ampLow: Float = 0f, val freqLow: Float = 160f, val ampHigh: Float = 0f, val freqHigh: Float = 320f) {
    val isSilent get() = !(ampLow > 0.001f) && !(ampHigh > 0.001f)

    companion object { val SILENT = listOf(Vibration(), Vibration()) }
}

class WireWriter(kind: Int, seq: Int) {
    private val out = ByteArrayOutputStream(160)

    init { u32(Wire.MAGIC); u8(Wire.VERSION); u8(kind); u16(0); u32(seq) }

    fun u8(v: Int) = out.write(v)
    fun u16(v: Int) { u8(v); u8(v shr 8) }
    fun u32(v: Int) { u16(v); u16(v shr 16) }
    fun u64(v: Long) { u32(v.toInt()); u32((v shr 32).toInt()) }
    fun f32(v: Float) = u32(v.toRawBits())
    fun bytes(b: ByteArray) = out.write(b, 0, b.size)

    /** A length byte and UTF-8, cut at a character boundary. */
    fun string(s: String, maxBytes: Int) {
        var end = 0
        var size = 0
        while (end < s.length) {
            val next = s.offsetByCodePoints(end, 1)
            val n = s.substring(end, next).toByteArray().size
            if (size + n > maxBytes) break
            size += n
            end = next
        }
        u8(size)
        bytes(s.substring(0, end).toByteArray())
    }

    fun data(): ByteArray = out.toByteArray()
}
