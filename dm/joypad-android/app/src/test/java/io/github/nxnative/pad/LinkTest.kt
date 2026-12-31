package io.github.nxnative.pad

import io.github.nxnative.pad.link.Endpoint
import io.github.nxnative.pad.link.GameInfo
import io.github.nxnative.pad.link.LinkEvent
import io.github.nxnative.pad.link.LinkPlatform
import io.github.nxnative.pad.link.LinkStatus
import io.github.nxnative.pad.link.MotionSample
import io.github.nxnative.pad.link.PadLink
import io.github.nxnative.pad.link.PadSnapshot
import io.github.nxnative.pad.link.PairAttempt
import io.github.nxnative.pad.link.Vibration
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.Vec3
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.util.concurrent.CopyOnWriteArrayList

/** The phone's side of the protocol against the repository's stand-in game (dm/joypad/tools/pad_listen.py), over the Mac's own network. */
class LinkTest {
    private val python = File("/usr/bin/python3")
    private val tool = File(System.getProperty("nxpad.vectors")!!).resolve("../../tools/pad_listen.py").canonicalFile
    private val platform = LinkPlatform({ System.nanoTime() }, { it() }, {})
    private val port = DatagramSocket(0).use { it.localPort }
    private val state = File.createTempFile("nxpad", ".state").apply { delete() }
    private val said = StringBuffer()
    private var game: Process? = null

    private fun start(vararg options: String, port: Int = this.port) {
        val p = ProcessBuilder(listOf(python.path, "-u", tool.path, "--port", "$port", "--state", state.path, "--hidden") + options).redirectErrorStream(true).start()
        game = p
        Thread { p.inputStream.reader().use { r -> while (true) { val c = r.read(); if (c < 0) break; said.append(c.toChar()) } } }.apply { isDaemon = true }.start()
        val runs = Regex("listening on").findAll(said).count()
        until("the stand-in game to listen") { Regex("listening on[^\n]*\\s+pairing code \\d{3} \\d{3} .*m=[0-9a-f]{16}").findAll(said).count() > runs }
    }

    private fun until(what: String, seconds: Int = 8, f: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!f()) {
            assertTrue("waited for $what; the game said:\n${said.takeLast(1500)}", System.nanoTime() < end)
            Thread.sleep(10)
        }
    }

    @Before fun tools() = assumeTrue("needs the Mac's own python3", python.canExecute())

    @After fun stop() {
        kill()
        state.delete()
    }

    /** Without a goodbye to the phone. */
    private fun kill() {
        val p = game ?: return
        game = null
        p.destroy()
        p.waitFor()
    }

    @Test fun pairsPlaysAndComesBack() {
        start("--title", "Test Game", "--tid", "0100152000022000", "--players", "4", "--styles", "0x1f,0x1a", "--holds", "2,1", "--every", "2", "--rumble")
        val outcomes = CopyOnWriteArrayList<PairAttempt.Outcome>()
        val here = Endpoint("127.0.0.1", port)
        val host = java.lang.Long.parseUnsignedLong(Regex("m=([0-9a-f]{16})").find(said)!!.groupValues[1], 16)
        val code = Regex("pairing code (\\d{3}) (\\d{3})").find(said)!!.destructured.let { (a, b) -> a + b }
        val wrong = if (code == "000000") "000001" else "000000"
        PairAttempt(PairAttempt.Secret.Code(wrong), listOf(PairAttempt.Target(here, host)), "Test phone", CLIENT, platform) { outcomes += it }.start()
        until("a wrong code's answer") { outcomes.isNotEmpty() }
        assertTrue("${outcomes[0]}", outcomes[0] is PairAttempt.Outcome.Wrong)
        PairAttempt(PairAttempt.Secret.Code(code), listOf(PairAttempt.Target(here, host)), "Test phone", CLIENT, platform) { outcomes += it }.start()
        until("the pairing") { outcomes.size > 1 }
        val paired = outcomes[1] as PairAttempt.Outcome.Paired
        assertEquals("Test Game", paired.game)

        val events = CopyOnWriteArrayList<LinkEvent>()
        val rumble = CopyOnWriteArrayList<List<Vibration>>()
        val link = PadLink(CLIENT, platform)
        link.onEvent = { events += it }
        link.onRumble = { rumble += it }
        link.setMotion { listOf(MotionSample(System.nanoTime(), Vec3(0f, 0f, -1f), Vec3(0.5f, 0f, 0f))) }
        link.connect(here, host, paired.key, PadMode.PAIR.sides, "Test phone", Wire.HAS_MOTION or Wire.HAS_RUMBLE)
        until("the welcome") { events.any { it is LinkEvent.Welcome } }
        assertEquals("Test Game", events.firstNotNullOf { (it as? LinkEvent.Welcome)?.message }.title)
        until("what the game takes") { events.any { it is LinkEvent.Game } }
        val info = events.firstNotNullOf { (it as? LinkEvent.Game)?.info }
        assertEquals(0x1fL, info.styles)
        assertEquals(GameInfo.Hold.SIDEWAYS, info.hold)
        assertEquals(GameInfo.Use.PLAYS, info.use)
        link.push(PadSnapshot.of(setOf(PadButton.A, PadButton.ZL), Vec2(0.5f, 0f), Vec2.ZERO, PadMode.PAIR))
        until("the latency") { events.any { it is LinkEvent.Latency } }
        until("vibration") { rumble.any { m -> m.any { !it.isSilent } } }
        until("the game to change its mind") { events.any { it is LinkEvent.Game && it.info.styles == 0x1aL && it.info.hold == GameInfo.Hold.UPRIGHT } }
        until("the keys in the game's own words") { "L[ZL]" in said && "R[A]" in said }
        link.pushTouches(listOf(TouchPoint.of(0, 0.5, 0.25), TouchPoint.of(1, 1.0, 1.0)))
        until("the fingers") { "touch 2: 0:(32768,16384) 1:(65535,65535)" in said }
        link.pushTouches(emptyList())
        until("the fingers lifted") { "touch: lifted" in said }

        // The game goes away and comes back: the phone is told, and joins again by itself
        kill()
        until("the lost link") { events.last { it is LinkEvent.Status } != LinkEvent.Status(LinkStatus.Connected) }
        val before = events.count { it is LinkEvent.Welcome }
        start("--title", "Test Game", "--tid", "0100152000022000", "--players", "4", "--styles", "0x1f")
        until("the second welcome", 12) { events.count { it is LinkEvent.Welcome } > before }
        until("the game's word again") { events.indexOfLast { it is LinkEvent.Game } > events.indexOfLast { it is LinkEvent.Status && it.status == LinkStatus.Lost } }
        link.disconnect()
    }

    /** The state file of a game that already knows this phone. */
    private fun known(key: ByteArray) = state.writeText("host\t%016x\n%016x\t%s\tTest phone\n".format(HOST, CLIENT, key.joinToString("") { "%02x".format(it) }))

    @Test fun aGameThatOpensAgainElsewhereIsJoinedAtOnce() {
        val key = ByteArray(32) { it.toByte() }
        known(key)
        start("--title", "Test Game")
        val events = CopyOnWriteArrayList<LinkEvent>()
        val link = PadLink(CLIENT, platform)
        link.onEvent = { events += it }
        fun welcomes() = events.count { it is LinkEvent.Welcome }
        link.connect(Endpoint("127.0.0.1", port), HOST, key, PadMode.PAIR.sides, "Test phone", 0)
        until("the welcome") { welcomes() == 1 }
        // Off the network for a moment and back, while it still answers: nothing to do
        until("the latency") { events.any { it is LinkEvent.Latency } }
        link.reconnect(Endpoint("127.0.0.1", port))
        Thread.sleep(300)
        assertEquals(1, welcomes())
        kill()
        val other = DatagramSocket(0).use { it.localPort }
        start("--title", "Test Game", port = other)
        until("the ping to go unanswered") { events.last { it is LinkEvent.Status } == LinkEvent.Status(LinkStatus.Lost) }
        link.reconnect(Endpoint("127.0.0.1", other))
        until("the welcome at the other port", 2) { welcomes() == 2 }
        assertTrue("$events", LinkEvent.Status(LinkStatus.Connecting) !in events.drop(events.indexOfFirst { it is LinkEvent.Welcome }))
        link.disconnect()
    }

    @Test fun aGameThatSaysGoodbyeIsWaitedFor() {
        val key = ByteArray(32) { it.toByte() }
        known(key)
        start("--title", "Test Game")
        val events = CopyOnWriteArrayList<LinkEvent>()
        val link = PadLink(CLIENT, platform)
        link.onEvent = { events += it }
        link.connect(Endpoint("127.0.0.1", port), HOST, key, PadMode.PAIR.sides, "Test phone", 0)
        until("the welcome") { events.any { it is LinkEvent.Welcome } }
        val pid = Process::class.java.getMethod("pid").invoke(game)   // not in Android's own Process
        ProcessBuilder("/bin/kill", "-INT", "$pid").start().waitFor()
        until("the goodbye") { events.last { it is LinkEvent.Status } == LinkEvent.Status(LinkStatus.Failed("The game closed")) }
        game!!.waitFor()
        Thread.sleep(3500)   // longer than a connection waits for a word
        assertEquals("$events", LinkEvent.Status(LinkStatus.Failed("The game closed")), events.last { it is LinkEvent.Status })
        start("--title", "Test Game")
        until("the second welcome", 5) { events.count { it is LinkEvent.Welcome } == 2 }
        assertEquals(LinkEvent.Status(LinkStatus.Connected), events.last { it is LinkEvent.Status })
        link.disconnect()
    }

    @Test fun anotherKeyIsRefusedAFewTimesThenToldToPair() {
        known(ByteArray(32) { 1 })
        start("--title", "Test Game")
        val events = CopyOnWriteArrayList<LinkEvent>()
        val link = PadLink(CLIENT, platform)
        link.onEvent = { events += it }
        link.connect(Endpoint("127.0.0.1", port), HOST, ByteArray(32) { 2 }, PadMode.PAIR.sides, "Test phone", 0)
        until("the phone to give up") { LinkEvent.NotPaired in events }
        assertTrue("${events.last { it is LinkEvent.Status }}", (events.last { it is LinkEvent.Status } as LinkEvent.Status).status is LinkStatus.Failed)
        assertTrue(events.none { it is LinkEvent.Welcome })
        link.disconnect()
    }

    @Test fun oneCodeForTwoWaysToAMacIsOneTry() {
        start("--title", "Test Game")
        val host = java.lang.Long.parseUnsignedLong(Regex("m=([0-9a-f]{16})").find(said)!!.groupValues[1], 16)
        val code = Regex("pairing code (\\d{3}) (\\d{3})").find(said)!!.destructured.let { (a, b) -> a + b }
        val outcomes = CopyOnWriteArrayList<PairAttempt.Outcome>()
        val ways = listOf("127.0.0.1", "::1").map { PairAttempt.Target(Endpoint(it, port), host) }
        PairAttempt(PairAttempt.Secret.Code(if (code == "000000") "000001" else "000000"), ways, "Test phone", CLIENT, platform) { outcomes += it }.start()
        until("the wrong code's answer") { outcomes.isNotEmpty() }
        assertEquals(PairAttempt.Outcome.Wrong(false), outcomes[0])
        assertEquals("$said", 1, Regex("wrong code").findAll(said).count())
    }

    @Test fun unknownPhoneIsToldToPair() {
        start("--title", "Test Game")
        val events = CopyOnWriteArrayList<LinkEvent>()
        val link = PadLink(CLIENT, platform)
        link.onEvent = { events += it }
        link.connect(Endpoint("127.0.0.1", port), null, null, PadMode.PAIR.sides, "Test phone", 0)
        until("the game to ask for a key") { events.any { it is LinkEvent.NeedKey || it is LinkEvent.NotPaired } }
        link.disconnect()
    }

    private companion object {
        const val CLIENT = 0x1122_3344_5566_7788L
        const val HOST = 0x0102_0304_0506_0708L
    }
}
