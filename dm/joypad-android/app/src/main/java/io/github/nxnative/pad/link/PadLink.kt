package io.github.nxnative.pad.link

import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.tr
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Where a game listens: a name or an address, resolved when the link opens. */
data class Endpoint(val host: String, val port: Int) {
    companion object {
        /** "192.168.1.20", "192.168.1.20:48620", "mac.local:48620" or "[fe80::1]:48620"; null when it is not an address. */
        fun of(text: String): Endpoint? {
            val t = text.trim()
            if (t.isEmpty()) return null
            var host = t
            var port: Int? = Wire.DEFAULT_PORT
            if (t.startsWith("[") && ']' in t) {
                host = t.substring(1, t.indexOf(']'))
                val rest = t.substring(t.indexOf(']') + 1)
                if (rest.isNotEmpty()) port = if (rest.startsWith(":")) rest.drop(1).toIntOrNull() else null
            } else if (t.count { it == ':' } == 1) {   // a bare IPv6 address has more colons and no port
                host = t.substringBefore(':')
                port = t.substringAfter(':').toIntOrNull()
            }
            if (host.isEmpty() || ' ' in host || port == null || port !in 1..65535) return null
            return Endpoint(host, port)
        }
    }
}

sealed interface LinkStatus {
    data object Idle : LinkStatus
    /** Resolving the game's address. */
    data object Connecting : LinkStatus
    /** HELLO sent, no WELCOME yet. */
    data object Waiting : LinkStatus
    data object Connected : LinkStatus
    /** The game went quiet; HELLO goes out again until it answers. */
    data object Lost : LinkStatus
    data class Failed(val message: String) : LinkStatus
}

sealed interface LinkEvent {
    data class Status(val status: LinkStatus) : LinkEvent
    data class Welcome(val message: Wire.Incoming.Welcomed) : LinkEvent
    data class Lights(val lights: Int) : LinkEvent
    data class Latency(val ms: Int) : LinkEvent
    data class Game(val info: GameInfo) : LinkEvent
    /** The game does not know this phone: it has to pair with the Mac (KICK, not paired). */
    data object NotPaired : LinkEvent
    /** The game's Mac challenged a HELLO and the session has no key for it (an address typed by hand): setKey answers. */
    data class NeedKey(val mac: Long) : LinkEvent
}

/** What a link takes the phone's motion from. */
fun interface MotionFeed {
    /** The samples since the last call, the newest [max] of them. */
    fun drain(max: Int): List<MotionSample>
}

/** What a link needs of the phone: its clock (the one its sensors stamp their samples with), its main thread and its Wi-Fi. */
class LinkPlatform(
    val now: () -> Long,
    val main: (() -> Unit) -> Unit,
    /** Sends a new socket's traffic over the Wi-Fi, whatever the phone uses for the internet. */
    val prepare: (DatagramSocket) -> Unit = {},
)

/**
 * The UDP session with one game: HELLO until it says WELCOME (answering its CHALLENGE with the Mac's pairing key), then the
 * controller's state at up to 120 Hz (right away on every change, repeated for a moment after it so a lost datagram costs nothing,
 * and at least every 100 ms as a heartbeat), the phone's motion samples as they come, and a PING a second. The iPhone app's
 * PadLink.swift. Everything mutable lives on [queue].
 */
class PadLink(private val clientID: Long, private val platform: LinkPlatform) {
    /** Status, welcome, player lights and latency, on the main thread. Set it once, before the first connect. */
    var onEvent: ((LinkEvent) -> Unit)? = null
    /** The game's rumble, on the link's thread. Set it once, before the first connect. */
    var onRumble: ((List<Vibration>) -> Unit)? = null

    private val queue: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "nxpad.link").apply { priority = Thread.MAX_PRIORITY; isDaemon = true }
    }

    private var endpoint: Endpoint? = null
    /** The Mac's ID (from the game's TXT record) and the key its pairing left, which every HELLO answers the challenge with. */
    private var hostID: Long? = null
    private var key: ByteArray? = null
    private var challenge: ByteArray? = null
    /**
     * The challenge the last HELLO answered, whether that answer still waits for its verdict, and how many in a row were refused (the
     * same challenge came back).
     */
    private var answered: ByteArray? = null
    private var verdictDue = false
    private var refused = 0
    /** The connection starts over while the game is away: the status stays what it was until the game answers. */
    private var keepsStatus = false
    private var socket: DatagramSocket? = null
    private var timer: ScheduledFuture<*>? = null
    private var retry: ScheduledFuture<*>? = null
    private var motion: MotionFeed? = null
    private var sides = 0b11
    private var name = "NX Pad"
    private var features = 0
    private var seq = 0
    private var welcomed = false
    private var status: LinkStatus = LinkStatus.Idle
    private var snapshot = PadSnapshot()
    private var sent: PadSnapshot? = null
    private var lastHello = 0L
    /** Since when HELLO goes out without a WELCOME. */
    private var helloSince = 0L
    private var lastSend = 0L
    private var lastHeard = 0L
    private var lastPing = 0L
    private var hotUntil = 0L
    private var rumbleAt = 0L
    private var rumbling = false
    private var gameInfo: GameInfo? = null
    /** The fingers on the touch screen area, and whether the host takes them (its WELCOME says so). */
    private var touches: List<TouchPoint> = emptyList()
    private var sentTouches: List<TouchPoint> = emptyList()
    private var takesTouch = false
    private var touchHotUntil = 0L
    private var lastTouch = 0L

    // Called from the main thread

    fun connect(to: Endpoint, hostID: Long?, key: ByteArray?, sides: Int, name: String, features: Int) = queue.execute {
        stop(sayBye = true)
        endpoint = to
        this.hostID = hostID
        this.key = key
        challenge = null
        forgetAnswers()
        this.sides = sides
        this.name = name
        this.features = features
        open()
    }

    /** For good: the link's thread ends too. */
    fun disconnect() {
        queue.execute {
            stop(sayBye = true)
            endpoint = null
            motion = null
            set(LinkStatus.Idle)
        }
        queue.shutdown()
    }

    /** The app went to the background: say goodbye, but keep the game's address for [resume]. */
    fun suspend() = queue.execute { stop(sayBye = true) }

    fun resume() = queue.execute { if (endpoint != null && socket == null) open() }

    /**
     * The game went off the network and came back, at [to]: connected again now, not once HELLO has gone unanswered a while. A game that
     * still answers its pings never closed, whatever the network lost sight of.
     */
    fun reconnect(to: Endpoint) = queue.execute {
        if (endpoint == null) return@execute
        endpoint = to
        if (socket == null && retry == null || welcomed && platform.now() - lastHeard < PING_EVERY_NS * 3 / 2) return@execute
        startOver(keepStatus = status != LinkStatus.Connected)
    }

    /** Another mode: the game is told with a new HELLO, and attaches the new Joy-Cons when it answers. */
    fun setSides(newSides: Int) = queue.execute {
        if (newSides == sides) return@execute
        sides = newSides
        snapshot = PadSnapshot()
        sent = null
        touches = emptyList()
        if (socket == null) return@execute
        welcomed = false
        helloSince = platform.now()
        set(LinkStatus.Waiting)
        sendHello(helloSince)
    }

    /** The motion while this session is the one played; null while another game has the phone. */
    fun setMotion(feed: MotionFeed?) = queue.execute { motion = feed }

    /** A new key for this Mac (the phone paired again): the next HELLO answers with it. */
    fun setKey(newKey: ByteArray?, host: Long?) = queue.execute {
        key = newKey
        if (host != null) hostID = host
        forgetAnswers()
        if (socket != null && !welcomed) sendHello(platform.now())
    }

    fun push(new: PadSnapshot) = queue.execute {
        if (new == snapshot) return@execute
        snapshot = new
        if (welcomed) sendInput(platform.now(), emptyList())   // now, not at the next tick
    }

    /** The fingers on the touch screen area, all of them. */
    fun pushTouches(new: List<TouchPoint>) = queue.execute {
        if (new == touches) return@execute
        touches = new
        if (welcomed && takesTouch) sendTouches(platform.now())
    }

    // The connection

    private fun open(keepStatus: Boolean = false) {
        val to = endpoint ?: return
        welcomed = false
        helloSince = platform.now()
        keepsStatus = keepStatus
        if (!keepStatus) set(LinkStatus.Connecting)
        val s = try {
            DatagramSocket().apply {
                platform.prepare(this)
                runCatching { trafficClass = 0xB8 }   // Wi-Fi's voice queue: the lowest latency there is
                connect(InetSocketAddress(to.host, to.port).also { if (it.isUnresolved) throw IOException(tr("%@ was not found", to.host)) })
            }
        } catch (e: Exception) {
            if (!keepStatus) set(LinkStatus.Failed(e.message ?: tr("No network")))
            reopenLater()
            return
        }
        socket = s
        Thread({ receive(s) }, "nxpad.receive").apply { priority = Thread.MAX_PRIORITY; isDaemon = true }.start()
        if (!keepStatus) set(LinkStatus.Waiting)
        sendHello(helloSince)
        timer = queue.scheduleAtFixedRate(::tick, TICK_NS, TICK_NS, TimeUnit.NANOSECONDS)
    }

    private fun startOver(keepStatus: Boolean) {
        retry?.cancel(false)
        retry = null
        closeSocket(sayBye = false)
        timer?.cancel(false)
        open(keepStatus)
    }

    private fun reopenLater() {
        retry?.cancel(false)
        retry = queue.schedule({ if (endpoint != null) startOver(keepsStatus) }, 1500, TimeUnit.MILLISECONDS)
    }

    /** On its own thread, until the socket closes. */
    private fun receive(s: DatagramSocket) {
        val packet = DatagramPacket(ByteArray(2048), 2048)
        while (!s.isClosed) {
            try {
                packet.length = packet.data.size
                s.receive(packet)
                val message = Wire.parse(packet.data, packet.length) ?: continue
                queue.execute { if (s === socket) handle(message) }
            } catch (_: IOException) {
                // Nobody listening yet (port unreachable) and the like: keep listening a little later.
                if (!s.isClosed) Thread.sleep(250)
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                return   // disconnected meanwhile
            }
        }
    }

    private fun handle(message: Wire.Incoming) {
        val t = platform.now()
        lastHeard = t
        when (message) {
            is Wire.Incoming.Challenge -> {
                // Answered at once, and with every HELLO after it until WELCOME; a challenge from another Mac than the one this
                // game advertised is not answered. The one just answered, back again, is the Mac's refusal: answered at once too,
                // HELLO and CHALLENGE would bounce as fast as the network goes, so the next HELLO waits its turn.
                if (hostID != null && message.host != hostID) return
                hostID = message.host
                challenge = message.nonce
                if (key == null) return post(LinkEvent.NeedKey(message.host))
                if (welcomed) return
                if (!message.nonce.contentEquals(answered)) {
                    refused = 0
                    return sendHello(t)
                }
                if (!verdictDue) return   // another answer to a HELLO sent before
                verdictDue = false
                if (++refused >= REFUSALS) giveUp(tr("Pair this phone with the Mac first"), notPaired = true)
            }
            is Wire.Incoming.Welcomed -> {
                val first = !welcomed
                welcomed = true
                keepsStatus = false
                challenge = null
                forgetAnswers()
                takesTouch = message.flags and Wire.TAKES_TOUCH != 0
                set(LinkStatus.Connected)
                post(LinkEvent.Welcome(message))
                if (first) {
                    sent = null
                    sendInput(t, emptyList())
                }
            }
            is Wire.Incoming.Rumble -> {
                rumbleAt = t
                rumbling = message.motors.any { !it.isSilent }
                onRumble?.invoke(message.motors)
            }
            is Wire.Incoming.Lights -> post(LinkEvent.Lights(message.lights))
            is Wire.Incoming.Game -> if (message.info != gameInfo) {   // it comes again every 2 s
                gameInfo = message.info
                post(LinkEvent.Game(message.info))
            }
            is Wire.Incoming.Pong -> if (t - message.sentNs in 1..<5_000_000_000) post(LinkEvent.Latency(((t - message.sentNs) / 1_000_000).toInt()))
            is Wire.Incoming.Kick -> {
                val text = when (message.reason) {
                    Wire.KICK_FULL -> tr("The game has no free player")
                    Wire.KICK_CLOSING -> tr("The game closed")
                    Wire.KICK_NOT_PAIRED -> tr("Pair this phone with the Mac first")
                    else -> tr("The game refused the controller")
                }
                if (message.reason != Wire.KICK_CLOSING) return giveUp(text, message.reason == Wire.KICK_NOT_PAIRED)
                // It may open again in a moment: HELLO goes on for as long as the app keeps the session, which lets go once the game
                // is off the network
                welcomed = false
                gameInfo = null
                set(LinkStatus.Failed(text))
                closeSocket(sayBye = false)
                keepsStatus = true
                reopenLater()
            }
            is Wire.Incoming.Paired -> Unit
        }
    }

    private fun giveUp(text: String, notPaired: Boolean) {
        stop(sayBye = false)
        endpoint = null
        set(LinkStatus.Failed(text))
        if (notPaired) post(LinkEvent.NotPaired)
    }

    private fun forgetAnswers() {
        answered = null
        verdictDue = false
        refused = 0
    }

    // Sending

    private fun tick() {
        val t = platform.now()
        val samples = motion?.drain(Wire.MAX_MOTION_SAMPLES).orEmpty()
        if (rumbling && t - rumbleAt > RUMBLE_STALE_NS) {
            // The host repeats a rumble that goes on; one that stopped coming must not shake forever.
            rumbling = false
            onRumble?.invoke(Vibration.SILENT)
        }
        if (!welcomed) {
            // Not a word: the connection starts over
            if (t - maxOf(helloSince, lastHeard) >= REOPEN_AFTER_NS) startOver(keepStatus = true) else if (t - lastHello >= HELLO_EVERY_NS) sendHello(t)
            return
        }
        if (t - lastHeard > LOST_AFTER_NS) {
            welcomed = false
            helloSince = t
            gameInfo = null   // told again when it answers
            set(LinkStatus.Lost)
            sendHello(t)
            return
        }
        if (samples.isNotEmpty() || t < hotUntil || t - lastSend >= HEARTBEAT_NS) sendInput(t, samples)
        // As INPUT: again for a moment after a change, so no finger stays down on the game's screen, and while one is down
        if (takesTouch && (touches != sentTouches || t < touchHotUntil || touches.isNotEmpty() && t - lastTouch >= HEARTBEAT_NS)) sendTouches(t)
        if (t - lastPing >= PING_EVERY_NS) {
            lastPing = t
            send(Wire.ping(++seq, t))
        }
    }

    private fun sendHello(t: Long) {
        lastHello = t
        val k = key
        val h = hostID
        val c = challenge
        val auth = if (k != null && h != null && c != null) PairCrypto.helloAuth(k, h, clientID, c, sides) else null
        if (auth != null) {
            answered = c
            verdictDue = true
        }
        send(Wire.hello(++seq, clientID, sides, features, name, auth))
    }

    private fun sendInput(t: Long, samples: List<MotionSample>) {
        if (snapshot != sent) hotUntil = t + REPEAT_AFTER_CHANGE_NS
        send(Wire.input(++seq, t, sides, snapshot, samples))
        sent = snapshot
        lastSend = t
    }

    private fun sendTouches(t: Long) {
        if (touches != sentTouches) touchHotUntil = t + REPEAT_AFTER_CHANGE_NS
        send(Wire.touch(++seq, touches))
        sentTouches = touches
        lastTouch = t
    }

    private fun send(data: ByteArray) {
        val s = socket ?: return
        try {
            s.send(DatagramPacket(data, data.size))
        } catch (_: java.net.PortUnreachableException) {
            // Nobody listening yet: the next HELLO tries again
        } catch (e: IOException) {   // the Wi-Fi went away
            closeSocket(sayBye = false)
            timer?.cancel(false)
            welcomed = false
            if (!keepsStatus) set(LinkStatus.Failed(e.message ?: tr("No network")))
            reopenLater()
        }
    }

    // Teardown

    private fun stop(sayBye: Boolean) {
        retry?.cancel(false)
        retry = null
        closeSocket(sayBye)
        timer?.cancel(false)
        timer = null
        welcomed = false
        sent = null
        gameInfo = null
        snapshot = PadSnapshot()
        touches = emptyList()
        sentTouches = emptyList()
        takesTouch = false
        if (rumbling) {
            rumbling = false
            onRumble?.invoke(Vibration.SILENT)
        }
    }

    private fun closeSocket(sayBye: Boolean) {
        val s = socket ?: return
        socket = null
        if (sayBye) runCatching { Wire.bye(++seq).let { s.send(DatagramPacket(it, it.size)) } }
        s.close()
    }

    private fun set(new: LinkStatus) {
        if (new == status) return
        status = new
        post(LinkEvent.Status(new))
    }

    private fun post(event: LinkEvent) = platform.main { onEvent?.invoke(event) }

    private companion object {
        const val TICK_NS = 8_333_333L   // 120 Hz
        const val HELLO_EVERY_NS = 500_000_000L
        const val HEARTBEAT_NS = 100_000_000L
        const val REPEAT_AFTER_CHANGE_NS = 120_000_000L
        const val PING_EVERY_NS = 1_000_000_000L
        const val LOST_AFTER_NS = 3_000_000_000L
        /** HELLO unanswered this long: the connection starts over. */
        const val REOPEN_AFTER_NS = 3_000_000_000L
        /** So many answers refused in a row: the Mac holds another key for this phone. */
        const val REFUSALS = 3
        const val RUMBLE_STALE_NS = 500_000_000L
    }
}
