package io.github.nxnative.pad

import io.github.nxnative.pad.input.GyroMath
import io.github.nxnative.pad.input.KeyMapper
import io.github.nxnative.pad.input.MotionFrame
import io.github.nxnative.pad.input.RumbleMixer
import io.github.nxnative.pad.input.Shaker
import io.github.nxnative.pad.input.Wings
import io.github.nxnative.pad.input.apply
import io.github.nxnative.pad.layout.Control
import io.github.nxnative.pad.layout.Insets
import io.github.nxnative.pad.layout.KeyCap
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.layout.Sz
import io.github.nxnative.pad.link.GameInfo
import io.github.nxnative.pad.link.MotionSample
import io.github.nxnative.pad.link.PadSnapshot
import io.github.nxnative.pad.link.PairCrypto
import io.github.nxnative.pad.link.StickValue
import io.github.nxnative.pad.link.Vibration
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.ButtonTweak
import io.github.nxnative.pad.model.ControlTweak
import io.github.nxnative.pad.model.ExtraKey
import io.github.nxnative.pad.model.GameProfile
import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.PadSettings
import io.github.nxnative.pad.model.ProfileUse
import io.github.nxnative.pad.model.RumbleTuning
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.Vec3
import io.github.nxnative.pad.model.objects
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The Kotlin code against the numbers the iPhone app's code gives (dm/joypad/profiles/vectors.json, written by
 * dm/joypad/tools/vectors.sh): the same layouts, profiles, keys, vibration, motion and packets, so the two are one controller.
 */
@RunWith(RobolectricTestRunner::class)
class ParityTest {
    private val vectors = JSONObject(File(System.getProperty("nxpad.vectors")!!).readText())
    private val games = BuiltInProfile.load(File(System.getProperty("nxpad.vectors")!!).resolveSibling("games.json").readText())
    private val mk8 = BuiltInProfile.named("0100152000022000", games)!!
    private val player = GameProfile.of(vectors.getJSONObject("player"))

    private fun JSONArray.doubles() = DoubleArray(length()) { getDouble(it) }
    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun near(what: String, expected: JSONArray, vararg actual: Double) = near(what, expected.doubles(), actual)
    private fun near(what: String, expected: DoubleArray, actual: DoubleArray, tolerance: Double = 0.0011) {
        assertEquals("$what: count", expected.size, actual.size)
        for (i in expected.indices) assertEquals("$what [$i]", expected[i], actual[i], tolerance)
    }
    private fun name(k: PadKey) = when (k) { is PadKey.Button -> k.button.id; is PadKey.Extra -> "extra." + k.id }

    @Test fun layouts() {
        val all = vectors.getJSONArray("layouts").objects()
        assertEquals(80, all.size)
        for (v in all) {
            val profile = v.getString("profile")
            val settings = PadSettings.resolve(PadSettings(), if (profile == "plain") null else mk8, if (profile == "mk8 mine") player else null)
            val mode = PadMode.of(v.getString("mode"))!!
            val what = "$profile ${mode.id} ${v.getDouble("width")}"
            val layout = PadLayout.make(mode, Sz(v.getDouble("width"), v.getDouble("height")), Insets(v.getDouble("top"), v.getDouble("leading"), v.getDouble("bottom"), v.getDouble("trailing")),
                                        settings.scale, profile == "plain", settings.custom(mode), v.getBoolean("editing"))
            assertEquals(what, v.getDouble("unit"), layout.unit, 0.001)
            near("$what status", v.getJSONArray("status"), layout.statusCenter.x, layout.statusCenter.y, layout.statusWidth)
            near("$what lights", v.getJSONArray("lights"), layout.lightsCenter.x, layout.lightsCenter.y)
            val bodies = v.getJSONArray("bodies")
            assertEquals(what, bodies.length(), layout.bodies.size)
            layout.bodies.forEachIndexed { i, b ->
                near("$what ${b.id}", bodies.getJSONArray(i).doubles(), doubleArrayOf(b.rect.x, b.rect.y, b.rect.w, b.rect.h, b.rail.x, b.rail.w) + b.radii)
            }
            near("$what free place", v.getJSONArray("free").doubles(), layout.freePlace()?.let { doubleArrayOf(if (it.side == "left") 0.0 else 1.0, it.x, it.up) } ?: doubleArrayOf())
            val controls = v.getJSONArray("controls").objects()
            assertEquals(what, controls.map { it.getString("id") }, layout.controls.map { it.id })
            for ((e, c) in controls zip layout.controls) {
                near("$what ${c.id}", doubleArrayOf(e.getDouble("x"), e.getDouble("y"), e.getDouble("w"), e.getDouble("h")), doubleArrayOf(c.center.x, c.center.y, c.halfSize.w, c.halfSize.h))
                assertEquals("$what ${c.id}", e.getBoolean("hidden") to e.getString("caption"), c.hidden to c.caption.orEmpty())
                val (keys, caps) = when (val k = c.kind) {
                    is Control.Kind.Key -> listOf(name(k.key)) to listOf(k.cap)
                    is Control.Kind.Keys -> k.cluster.keys.map { it.id } to k.cluster.caps
                    else -> emptyList<String>() to emptyList<KeyCap>()
                }
                assertEquals("$what ${c.id}", e.optJSONArray("keys")?.strings().orEmpty(), keys)
                assertEquals("$what ${c.id}", e.optJSONArray("caps")?.objects().orEmpty().map { listOf(it.getString("caption"), it.getBoolean("latch"), it.getBoolean("turbo"), it.getString("second")) },
                             caps.map { listOf(it.caption ?: "", it.latch, it.turbo, it.second ?: "") })
            }
            val hits = v.getJSONArray("hits").objects().associate { Pt(it.getDouble("x"), it.getDouble("y")) to (it.getJSONArray("keys").strings() to it.getString("control")) }
            var x = 20.0
            while (x < layout.size.w) {
                var y = 15.0
                while (y < layout.size.h) {
                    val p = Pt(x, y)
                    assertEquals("$what at $p", hits[p] ?: (emptyList<String>() to ""), layout.keys(p, emptySet()).map(::name).sorted() to (layout.control(p)?.id ?: ""))
                    y += 41
                }
                x += 47
            }
        }
    }

    @Test fun flights() {
        val settings = PadSettings.resolve(PadSettings(), BuiltInProfile.named("0100965017338000", games), null)
        for (v in vectors.getJSONArray("flights").objects()) {
            val what = "flying ${v.getBoolean("flying")} ${v.getDouble("width")}"
            val layout = PadLayout.make(PadMode.PAIR, Sz(v.getDouble("width"), v.getDouble("height")), Insets(v.getDouble("top"), v.getDouble("leading"), v.getDouble("bottom"), v.getDouble("trailing")),
                                        custom = settings.custom(PadMode.PAIR), flying = v.getBoolean("flying"))
            val controls = v.getJSONArray("controls").objects()
            assertEquals(what, controls.map { it.getString("id") }, layout.controls.map { it.id })
            for ((e, c) in controls zip layout.controls)
                near("$what ${c.id}", doubleArrayOf(e.getDouble("x"), e.getDouble("y"), e.getDouble("w"), e.getDouble("h")), doubleArrayOf(c.center.x, c.center.y, c.halfSize.w, c.halfSize.h))
        }
        for (styles in 0L until 64L) assertEquals("styles $styles", styles in vectors.getJSONArray("pairOnly").doubles().map { it.toLong() }, PadMode.pairOnly(styles))
    }

    @Test fun wings() {
        val wings = Wings()
        val steps = vectors.getJSONArray("wings")
        for (i in 0 until steps.length()) {
            val v = steps.getJSONArray(i).doubles()
            val time = 50 + i / 100.0
            val gravity = Vec3(v[0].toFloat(), v[1].toFloat(), v[2].toFloat())
            val push = v[3].toFloat()
            wings.set(v[4] == 1.0, v[5] == 1.0, time)
            val acc = Vec3(gravity.x + gravity.x * push, gravity.y + gravity.y * push, gravity.z + gravity.z * push)
            val (a, r) = wings.next(acc, gravity, time)
            // The file has the way in to three places
            near("wings at $i", v.copyOfRange(6, 12), doubleArrayOf(a.x.toDouble(), a.y.toDouble(), a.z.toDouble(), r.x.toDouble(), r.y.toDouble(), r.z.toDouble()), 0.02)
        }
    }

    @Test fun profiles() {
        assertEquals(player, GameProfile.of(JSONObject(player.json().toString())))
        for (v in vectors.getJSONArray("resolved").objects()) {
            val g = BuiltInProfile.named(v.getString("id"), games)!!
            val s = PadSettings.resolve(PadSettings(), g, null)
            assertEquals(v.getString("mode"), s.mode.id)
            assertEquals(v.getDouble("steady"), s.tuning.steady, 1e-9)
            assertEquals(v.getDouble("hits"), s.tuning.hits, 1e-9)
            assertEquals(v.getInt("players"), g.players ?: 0)
            assertEquals(v.getBoolean("oneHand"), s.oneHand)
            assertEquals(v.getJSONArray("wings").strings(), PadMode.entries.filter { s.custom(it).wings }.map { it.id })
        }
        val spanish = BuiltInProfile.load(File(System.getProperty("nxpad.vectors")!!).resolveSibling("games.json").readText(), "es")
        for (v in vectors.getJSONArray("spanish").objects()) {
            val g = BuiltInProfile.named(v.getString("id"), spanish)!!
            assertEquals(v.getString("tip"), g.tip.orEmpty())
            assertEquals(v.getJSONObject("labels").toString().toSortedSet(), JSONObject(g.labels).toString().toSortedSet())
            for ((mode, keys) in g.extras) assertEquals(v.getJSONObject("extras").getJSONArray(mode).strings(), keys.map { it.label.orEmpty() })
        }
        for (v in vectors.getJSONArray("picks").objects()) {
            var p = GameProfile(use = ProfileUse.of(v.getString("use")), plain = if (v.getBoolean("plain")) true else null, mode = PadMode.LEFT)
            if (v.getBoolean("changed")) p = p.copy(scale = 1.1, buttons = mapOf("pair" to mapOf("a" to ButtonTweak(label = "Mine"))), lock = mapOf("pair" to "b"))
            val g = mk8.takeIf { v.getBoolean("known") }
            val s = PadSettings.resolve(PadSettings(), g, p)
            val c = s.custom(PadMode.PAIR)
            assertEquals("$v", listOf(v.getBoolean("own"), v.getString("is"), v.getString("mode"), v.getDouble("scale")), listOf(p.hasOwn, ProfileUse.of(p, g).id, s.mode.id, s.scale))
            assertEquals("$v", listOf(v.getString("a"), v.getString("b"), v.getString("lock")), listOf(c.buttons["a"]?.label.orEmpty(), c.buttons["b"]?.label.orEmpty(), c.lock?.id.orEmpty()))
        }
        val auto = ExtraKey("auto", sends = "x", label = "Auto", latch = true, side = "left", x = 226.0, up = 110.0)
        val old = GameProfile(
            extras = mapOf("right" to listOf(auto, ExtraKey("key1", sends = "zr", side = "left", x = 100.0, up = 60.0)), "left" to listOf(auto), "pair" to emptyList()),
            layout = mapOf("right" to mapOf("extra.auto" to ControlTweak(scale = 1.2), "key.r" to ControlTweak(scale = 1.1)), "left" to mapOf("extra.auto" to ControlTweak(scale = 1.2))),
        ).upToDate
        fun lists(o: JSONObject) = o.keys().asSequence().associateWith { o.getJSONArray(it).strings() }
        assertEquals(lists(vectors.getJSONObject("upToDate").getJSONObject("extras")), old.extras.mapValues { e -> e.value.map { it.id } })
        assertEquals(lists(vectors.getJSONObject("upToDate").getJSONObject("layout")), old.layout.mapValues { it.value.keys.sorted() })
        for (v in vectors.getJSONArray("following").objects()) {
            val preferred = PadMode.of(v.getString("preferred"))!!
            val hold = GameInfo.Hold.entries[v.getInt("hold")]
            assertEquals(v.toString(), v.getString("mode"), PadMode.following(preferred, v.getLong("styles"), hold).id)
            assertEquals(v.toString(), v.getString("oneHand"), PadMode.following(preferred, v.getLong("styles"), hold, oneHand = true).id)
            assertEquals(v.toString(), v.getString("played"), preferred.played(v.getLong("styles")).id)
        }
    }

    @Test fun keys() {
        for (v in vectors.getJSONArray("mapping").objects()) {
            val mode = PadMode.of(v.getString("mode"))!!
            val custom = PadSettings.resolve(PadSettings(), mk8, if (v.getBoolean("mine")) player else null).custom(mode)
            val mapper = KeyMapper()
            mapper.configure(custom.copy(extras = custom.extras + ExtraKey("s", shake = true, side = "left", x = 0.0, up = 0.0)), mode)
            for (step in v.getJSONArray("steps").objects()) {
                val pressed = step.getJSONArray("keys").strings()
                if ("lock" in pressed) mapper.lock(custom.lock?.let { PadKey.Button(it) })
                val out = mapper.map((pressed - "lock").mapTo(mutableSetOf()) { if (it.startsWith("extra.")) PadKey.Extra(it.drop(6)) else PadKey.Button(PadButton.of(it)!!) }, step.getDouble("time"))
                assertEquals("$step", step.getJSONArray("shown").strings(), out.shown.map(::name).sorted())
                assertEquals("$step", step.getJSONArray("buttons").strings(), out.buttons.map { it.id }.sorted())
                assertEquals("$step", step.getJSONArray("held").strings(), out.held.map { it.id }.sorted())
                assertEquals("$step", listOf(step.getBoolean("shake"), step.getBoolean("beats"), step.getBoolean("shifted")), listOf(out.shake, out.beats, out.shifted))
                assertEquals("$step", step.getJSONArray("locked").strings() to step.getBoolean("arming"), out.locked.map(::name).sorted() to mapper.arming)
            }
        }
    }

    @Test fun stickRules() {
        val tilts = vectors.getJSONArray("tilts").let { a -> List(a.length()) { i -> a.getJSONArray(i).doubles().let { Vec2(it[0].toFloat(), it[1].toFloat()) } } }
        for (v in vectors.getJSONArray("stickRules").objects()) {
            val rule = StickRule.of(v.getJSONObject("rule"))
            assertEquals(rule, StickRule.of(rule.json()))
            v.getJSONArray("out").objects().forEachIndexed { i, o ->
                val (stick, buttons) = rule.apply(tilts[i], PadMode.of(v.getString("mode"))!!)
                near("$rule at ${tilts[i]}", doubleArrayOf(o.getDouble("x"), o.getDouble("y")), doubleArrayOf(stick.x.toDouble(), stick.y.toDouble()), 1e-5)
                assertEquals("$rule at ${tilts[i]}", o.getJSONArray("buttons").strings(), buttons.map { it.id }.sorted())
            }
        }
    }

    @Test fun rumble() {
        fun number(v: Double) = if (v == -1.0) Float.NaN else v.toFloat()
        val frames = vectors.getJSONArray("rumbleFrames").let { a -> List(a.length()) { a.getJSONArray(it).doubles() } }
        for (v in vectors.getJSONArray("rumble").objects()) {
            val mixer = RumbleMixer().apply { tuning = RumbleTuning(v.getDouble("steady"), v.getDouble("hits")); strength = v.getDouble("strength") }
            frames.forEachIndexed { i, f ->
                val motors = List(2) { m -> Vibration(number(f[1 + 4 * m]), number(f[2 + 4 * m]), number(f[3 + 4 * m]), number(f[4 + 4 * m])) }
                val o = mixer.mix(motors, PadMode.of(v.getString("mode"))!!, f[0])
                near("${v.getString("mode")} frame $i", v.getJSONArray("out").getJSONArray(i).doubles(), doubleArrayOf(o.low, o.high, o.lowSharpness, o.highSharpness, o.hit, o.hitSharpness), 1e-4)
            }
        }
    }

    @Test fun motion() {
        val shakes = vectors.getJSONArray("shake")
        for (i in 0 until shakes.length()) {
            val v = shakes.getJSONArray(i).doubles()
            val s = Shaker()
            s.set(true, 0.0)
            if (v[0] >= 0.2) s.set(false, 0.2)
            val (acc, rot) = s.offset(v[0])
            near("shake at ${v[0]}", v, doubleArrayOf(v[0], acc.toDouble(), rot.toDouble()), 1e-5)
        }
        for (v in vectors.getJSONArray("motion").objects()) {
            val o = MotionFrame.pictureToJoyCon(MotionFrame.phoneToPicture(Vec3(1f, 2f, 3f), v.getInt("rotation")), PadMode.of(v.getString("mode"))!!)
            near("$v", v.getJSONArray("out"), o.x.toDouble(), o.y.toDouble(), o.z.toDouble())
        }
    }

    @Test fun gyroStick() {
        fun vectors(name: String) = vectors.getJSONObject("gyroIn").getJSONArray(name).let { a -> List(a.length()) { i -> a.getJSONArray(i).doubles().let { Vec3(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) } } }
        val ways = vectors("gravity").flatMap { g -> vectors("rate").map { g to it } }
        for (v in vectors.getJSONArray("gyro").objects()) ways.forEachIndexed { i, (gravity, rate) ->
            val tilt = GyroMath.tilt(GyroStick.of(v.getJSONObject("rule")), gravity, rate, v.getDouble("center"))
            val sum = GyroMath.add(tilt, Vec2(0.6f, -0.7f))
            near("${v.getJSONObject("rule")} at $gravity turning $rate", v.getJSONArray("out").getJSONArray(i).doubles(),
                 doubleArrayOf(tilt.x.toDouble(), tilt.y.toDouble(), sum.x.toDouble(), sum.y.toDouble()), 1e-5)
        }
    }

    @Test fun wire() {
        val w = vectors.getJSONObject("wire")
        fun same(name: String, bytes: ByteArray) = assertEquals(name, w.getString(name), bytes.joinToString("") { "%02x".format(it) })
        val nonce = ByteArray(16) { it.toByte() }
        val hostNonce = ByteArray(16) { (16 + it).toByte() }
        val challenge = ByteArray(16) { (32 + it).toByte() }
        val host = 0x0102_0304_0506_0708L
        val client = 0x1122_3344_5566_7788L
        val secret = "123456".toByteArray()
        val key = PairCrypto.key(secret, host, client, nonce, hostNonce)
        val auth = PairCrypto.helloAuth(key, host, client, challenge, 3)
        val proof = PairCrypto.proof(secret, host, client, nonce)
        same("key", key)
        same("proof", proof)
        same("confirm", PairCrypto.confirm(key, host, client))
        same("auth", auth)
        same("hello", Wire.hello(7, client, 3, Wire.HAS_MOTION or Wire.HAS_RUMBLE, "Phone é", auth))
        same("pair", Wire.pair(8, client, Wire.METHOD_CODE, nonce, proof, "Phone"))
        val snapshot = PadSnapshot(0x1234, 0x0800_0001, StickValue(Vec2(0.5f, -1f)), StickValue(Vec2(-0.25f, 2f)), 2)
        same("input", Wire.input(9, 1_000_000, 3, snapshot, listOf(MotionSample(900_000, Vec3(0f, 0.5f, -1f), Vec3(1f, -2f, 3f)))))
        same("touch", Wire.touch(12, listOf(TouchPoint.of(0, 0.5, 0.25), TouchPoint.of(3, -0.1, 1.2), TouchPoint.of(9, 0.123, 0.999))))
        same("lifted", Wire.touch(13, emptyList()))
        same("ping", Wire.ping(10, 123_456_789))
        same("bye", Wire.bye(11))
        for (v in vectors.getJSONArray("sticks").objects()) {
            val s = PadSnapshot.of(setOf(PadButton.A, PadButton.LEFT_SL, PadButton.HOME, PadButton.ZL), Vec2(0.5f, 0.25f), Vec2(-0.75f, 1f), PadMode.of(v.getString("mode"))!!)
            near("$v", v.getJSONArray("left"), s.leftStick.x.toDouble(), s.leftStick.y.toDouble())
            near("$v", v.getJSONArray("right"), s.rightStick.x.toDouble(), s.rightStick.y.toDouble())
            assertEquals("$v", listOf(v.getInt("leftButtons"), v.getInt("rightButtons"), v.getInt("extras")), listOf(s.leftButtons, s.rightButtons, s.extras))
        }
        for (v in vectors.getJSONArray("asPair").objects()) {
            val s = PadSnapshot.asPair(setOf(PadButton.of(v.getString("button"))!!), Vec2(0.5f, -0.25f), PadMode.of(v.getString("mode"))!!)
            near("$v", v.getJSONArray("left"), s.leftStick.x.toDouble(), s.leftStick.y.toDouble())
            near("$v", v.getJSONArray("right"), s.rightStick.x.toDouble(), s.rightStick.y.toDouble())
            assertEquals("$v", listOf(v.getInt("leftButtons"), v.getInt("rightButtons"), v.getInt("extras")), listOf(s.leftButtons, s.rightButtons, s.extras))
        }
    }
}
