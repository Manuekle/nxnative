package io.github.nxnative.pad.link

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * One pairing (dm/joypad/README.md, "Pairing"): PAIR to each game that may be showing the code, until one answers PAIRED with a
 * confirmation that proves it holds the same key. A typed code goes to every game of every Mac on the network (only the one whose
 * Pair Phone… window is open takes it); a scanned QR code goes to its Mac's address and to that Mac's games. Every way to one Mac gets
 * the same PAIR. The iPhone app's PairAttempt.swift.
 */
class PairAttempt(
    private val secret: Secret, private val targets: List<Target>, private val name: String, private val clientID: Long,
    private val platform: LinkPlatform, private val completion: (Outcome) -> Unit,
) {
    sealed class Secret(val data: ByteArray, val method: Int) {
        class Code(digits: String) : Secret(digits.toByteArray(), Wire.METHOD_CODE)
        class Token(token: ByteArray) : Secret(token, Wire.METHOD_QR)
    }

    /** [host] is the Mac's ID, from the game's TXT record or the QR code: a PAIRED from any other Mac is not taken. */
    data class Target(val endpoint: Endpoint, val host: Long)

    sealed interface Outcome {
        class Paired(val host: Long, val macName: String, val game: String, val key: ByteArray) : Outcome
        /** A wrong code; [renewed]: too many, the Mac shows a new one. */
        data class Wrong(val renewed: Boolean) : Outcome
        /** Games answered, none with its pairing window open. */
        data object Closed : Outcome
        data object NoAnswer : Outcome
    }

    private class Leg(val target: Target, val socket: DatagramSocket, val nonce: ByteArray, val packet: ByteArray) {
        var answered = false
        fun send() = runCatching { socket.send(DatagramPacket(packet, packet.size)) }
    }

    private val queue = Executors.newSingleThreadScheduledExecutor { Thread(it, "nxpad.pair").apply { isDaemon = true } }
    private val legs = mutableListOf<Leg>()
    private var best: Outcome = Outcome.NoAnswer
    private var finished = false
    private var started = 0L

    fun start() = queue.execute {
        started = platform.now()
        // The QR code's address and the network service are often the same game: it takes the second PAIR as the first sent again, and
        // gives the same answer, instead of counting another try
        val pairs = mutableMapOf<Long, Pair<ByteArray, ByteArray>>()
        for (target in targets) {
            val (nonce, packet) = pairs.getOrPut(target.host) {
                val nonce = PairCrypto.random(16)
                val proof = PairCrypto.proof(secret.data, target.host, clientID, nonce)
                nonce to Wire.pair(Random.nextInt(1, Int.MAX_VALUE), clientID, secret.method, nonce, proof, name)
            }
            val socket = try {
                DatagramSocket().apply {
                    platform.prepare(this)
                    connect(InetSocketAddress(target.endpoint.host, target.endpoint.port))
                }
            } catch (_: Exception) {
                continue
            }
            val leg = Leg(target, socket, nonce, packet)
            legs += leg
            Thread({ receive(leg) }, "nxpad.pair.receive").apply { isDaemon = true }.start()
            leg.send()
        }
        if (legs.isEmpty()) finish(Outcome.NoAnswer) else queue.scheduleAtFixedRate(::tick, 400, 400, TimeUnit.MILLISECONDS)
    }

    fun cancel() = runCatching { queue.execute { if (!finished) close() } }

    private fun tick() {
        if (finished) return
        if (platform.now() - started >= GIVE_UP_AFTER_NS || legs.all { it.answered }) return finish(best)
        // A datagram may be lost: again to every game that has not answered (one that did would count a wrong code twice)
        for (leg in legs) if (!leg.answered) leg.send()
    }

    private fun receive(leg: Leg) {
        val packet = DatagramPacket(ByteArray(2048), 2048)
        while (!leg.socket.isClosed) {
            try {
                packet.length = packet.data.size
                leg.socket.receive(packet)
                val reply = Wire.parse(packet.data, packet.length) as? Wire.Incoming.Paired ?: continue
                queue.execute { if (!finished) handle(reply, leg) }
            } catch (_: IOException) {
                if (!leg.socket.isClosed) Thread.sleep(100)
            } catch (_: RejectedExecutionException) {
                return
            }
        }
    }

    private fun handle(reply: Wire.Incoming.Paired, leg: Leg) {
        if (reply.host != leg.target.host || leg.answered) return
        leg.answered = true
        when (reply.result) {
            Wire.PairResult.OK -> {
                val key = PairCrypto.key(secret.data, reply.host, clientID, leg.nonce, reply.nonce)
                if (!PairCrypto.equal(PairCrypto.confirm(key, reply.host, clientID), reply.confirm)) return
                return finish(Outcome.Paired(reply.host, reply.macName, reply.game, key))
            }
            Wire.PairResult.WRONG -> if (best != Outcome.Wrong(true)) best = Outcome.Wrong(false)
            Wire.PairResult.RENEWED -> best = Outcome.Wrong(true)
            Wire.PairResult.CLOSED -> if (best == Outcome.NoAnswer) best = Outcome.Closed
        }
        if (legs.all { it.answered }) finish(best)
    }

    private fun finish(outcome: Outcome) {
        if (finished) return
        close()
        platform.main { completion(outcome) }
    }

    private fun close() {
        finished = true
        legs.forEach { it.socket.close() }
        queue.shutdown()
    }

    private companion object {
        const val GIVE_UP_AFTER_NS = 4_000_000_000L
    }
}
