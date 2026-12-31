package io.github.nxnative.pad.model

import org.json.JSONArray
import org.json.JSONObject

// The controller's settings, one set for each game. The player picks one of three controllers for a game (ProfileUse): the
// default one, the game's built-in profile (dm/joypad/profiles/games.json, bundled by the iPhone and the Android app alike), or
// their own. Three layers, the first that says something wins: what the player changed for the game (kept on the phone), the
// built-in profile, and the general settings. The iPhone app's Profiles.swift, line for line: ParityTest.kt holds the two to the
// same results (dm/joypad/tools/vectors.sh).

/**
 * How a drawn control differs from where the layout puts it. Offsets are design units (the layout's own, times the Size
 * setting on the screen), x to the right and y down.
 */
data class ControlTweak(val dx: Double = 0.0, val dy: Double = 0.0, val scale: Double = 1.0, val hidden: Boolean = false) {
    val isDefault get() = this == ControlTweak()

    fun json() = JSONObject().put("dx", dx).put("dy", dy).put("scale", scale).put("hidden", hidden)

    companion object {
        fun of(o: JSONObject) = ControlTweak(o.optDouble("dx", 0.0), o.optDouble("dy", 0.0), o.optDouble("scale", 1.0), o.optBoolean("hidden"))
    }
}

/**
 * How a key differs from the Joy-Con's: the button the game gets instead of its own ([sends], a PadButton's id), a short name
 * under it, whether a tap holds it until the next one, whether it beats while held ([turbo]), and the buttons it presses besides
 * ([also]). A [shift] key, held, gives the other keys their [second] function (a PadButton's id, or NOTHING; null for the same as
 * ever), and sends no button of its own.
 */
data class ButtonTweak(
    val sends: String? = null, val label: String? = null, val latch: Boolean? = null, val turbo: Boolean? = null, val also: List<String>? = null,
    val shift: Boolean? = null, val second: String? = null,
) {
    val isDefault get() = this == ButtonTweak()

    fun json(): JSONObject = JSONObject().putOpt("sends", sends).putOpt("label", label).putOpt("latch", latch)
        .putOpt("turbo", turbo).putOpt("also", also?.let(::JSONArray)).putOpt("shift", shift).putOpt("second", second)

    companion object {
        /** A key's second function: to do nothing. */
        const val NOTHING = "none"

        fun of(o: JSONObject) = ButtonTweak(o.text("sends"), o.text("label"), o.flag("latch"), o.flag("turbo"), o.texts("also"), o.flag("shift"), o.text("second"))
    }
}

/**
 * A key a real Joy-Con does not have: a second place for a button, one that stays held, or a shake ([sends] null). It sits [x]
 * design units in from its side's edge of the controls and [up] from the bottom.
 */
data class ExtraKey(
    val id: String, val sends: String? = null, val shake: Boolean? = null, val label: String? = null, val latch: Boolean? = null,
    val turbo: Boolean? = null, val also: List<String>? = null, val shift: Boolean? = null, val second: String? = null,
    val side: String, val x: Double, val up: Double,
) {
    fun json(): JSONObject = JSONObject().put("id", id).putOpt("sends", sends).putOpt("shake", shake).putOpt("label", label)
        .putOpt("latch", latch).putOpt("turbo", turbo).putOpt("also", also?.let(::JSONArray))
        .putOpt("shift", shift).putOpt("second", second).put("side", side).put("x", x).put("up", up)

    companion object {
        fun of(o: JSONObject) = ExtraKey(o.getString("id"), o.text("sends"), o.flag("shake"), o.text("label"), o.flag("latch"),
                                         o.flag("turbo"), o.texts("also"), o.flag("shift"), o.text("second"), o.getString("side"), o.getDouble("x"), o.getDouble("up"))
    }
}

/**
 * [steady] is how much of a buzz that goes on is left once it has gone on for a moment (an engine), [hits] how hard sudden rises
 * tap (bumps, crashes); both 0 to 1.
 */
data class RumbleTuning(val steady: Double = 1.0, val hits: Double = 1.0)

/**
 * A stick the phone itself moves, for a game that reads no motion: turned like a steering wheel, or swept like a pointer. The thumb's
 * own tilt adds to it.
 */
data class GyroStick(
    val style: Style = Style.WHEEL,
    /** A pair's right stick; a Joy-Con on its own has one. */
    val right: Boolean = false,
    /** 0.5 to 3. */
    val sensitivity: Double = 1.0,
    val flipX: Boolean = false, val flipY: Boolean = false,
    /** Only while this button is held (a PadButton's id). */
    val hold: String? = null,
) {
    enum class Style(val id: String) { WHEEL("wheel"), AIM("aim") }

    fun side(mode: PadMode) = mode.side ?: if (right) Side.RIGHT else Side.LEFT

    fun json(): JSONObject = JSONObject().put("style", style.id).put("right", right).put("sensitivity", sensitivity).put("flipX", flipX).put("flipY", flipY).putOpt("hold", hold)

    companion object {
        fun of(o: JSONObject) = GyroStick(Style.entries.firstOrNull { it.id == o.text("style") } ?: Style.WHEEL, o.optBoolean("right"), o.optDouble("sensitivity", 1.0),
                                          o.optBoolean("flipX"), o.optBoolean("flipY"), o.text("hold"))
    }
}

/** What a stick does besides tilting. Directions are the picture's: up is away from the player, however the phone is held. */
data class StickRule(
    /** The only way the game sees it go: side to side (X) or up and down (Y); null for every way. */
    val axis: Axis? = null,
    /** A button (a PadButton's id) held while it is tilted that way; the game does not see the stick go that way then. */
    val up: String? = null, val down: String? = null, val left: String? = null, val right: String? = null,
    /** A button held while it is tilted all the way, whichever way that is. */
    val full: String? = null,
    /** One direction at a time, the one it leans to most. */
    val four: Boolean = false,
    /** How far it has to go for a direction's button, 0.2 to 0.9 of its way. */
    val reach: Double = 0.45,
    /** It keeps its tilt when the thumb lifts, until a tap lets it go. */
    val keep: Boolean = false,
) {
    enum class Axis(val id: String) { X("x"), Y("y") }

    val isDefault get() = this == StickRule()
    val pressesDirections get() = up != null || down != null || left != null || right != null

    fun json(): JSONObject = JSONObject().putOpt("axis", axis?.id).putOpt("up", up).putOpt("down", down).putOpt("left", left).putOpt("right", right)
        .putOpt("full", full).put("four", four).put("reach", reach).put("keep", keep)

    companion object {
        fun of(o: JSONObject) = StickRule(Axis.entries.firstOrNull { it.id == o.text("axis") }, o.text("up"), o.text("down"), o.text("left"), o.text("right"),
                                          o.text("full"), o.optBoolean("four"), o.optDouble("reach", 0.45), o.optBoolean("keep"))

        /** The buttons a stick stands in for, as they lie on the controller: north, east, south, west. */
        fun buttons(side: Side, mode: PadMode): List<PadButton> = when {
            mode == PadMode.LEFT -> listOf(PadButton.RIGHT, PadButton.DOWN, PadButton.LEFT, PadButton.UP)
            mode == PadMode.RIGHT -> listOf(PadButton.Y, PadButton.X, PadButton.A, PadButton.B)
            side == Side.LEFT -> listOf(PadButton.UP, PadButton.RIGHT, PadButton.DOWN, PadButton.LEFT)
            else -> listOf(PadButton.X, PadButton.A, PadButton.B, PadButton.Y)
        }
    }
}

/** An area that steers a stick from wherever a finger lands on it, for looking around. */
data class CameraArea(
    /** A pair's left stick; a Joy-Con on its own has one. */
    val left: Boolean = false,
    /** 0.5 to 3. */
    val sensitivity: Double = 1.0,
    val flipX: Boolean = false, val flipY: Boolean = false,
) {
    fun side(mode: PadMode) = mode.side ?: if (left) Side.LEFT else Side.RIGHT

    /** How far a finger goes for a full tilt is 80 % of this, in dp, as with a stick's ring. */
    val ring get() = 90 / sensitivity.coerceIn(0.5, 3.0)

    fun json(): JSONObject = JSONObject().put("left", left).put("sensitivity", sensitivity).put("flipX", flipX).put("flipY", flipY)

    companion object {
        fun of(o: JSONObject) = CameraArea(o.optBoolean("left"), o.optDouble("sensitivity", 1.0), o.optBoolean("flipX"), o.optBoolean("flipY"))
    }
}

/** Which controller a game is played with. */
enum class ProfileUse(val id: String) {
    /** The plain one, as the general settings have it. */
    STANDARD("default"),
    /** The one NX Pad comes with for the game. */
    GAME("game"),
    /** The player's own. */
    CUSTOM("custom");

    companion object {
        fun of(id: String?): ProfileUse? = entries.firstOrNull { it.id == id }

        /**
         * The controller a game is played with: the player's pick; without one, theirs if they changed something (before there was a
         * pick), else the game's own, else the default one.
         */
        fun of(player: GameProfile?, builtIn: BuiltInProfile?): ProfileUse {
            player?.use?.let { if (it != GAME || builtIn != null) return it }
            if (player?.hasOwn == true) return CUSTOM
            return if (builtIn == null) STANDARD else GAME
        }
    }
}

/** A game's built-in profile, from games.json. */
data class BuiltInProfile(
    val id: String, val title: String,
    /** Players on one console. */
    val players: Int?,
    val mode: PadMode?, val tip: String?, val rumble: RumbleTuning?,
    /** Mode, then button, then what it does. */
    val labels: Map<String, Map<String, String>>, val extras: Map<String, List<ExtraKey>>,
    /** Mode, then control, then where it goes and how big it is. */
    val layout: Map<String, Map<String, ControlTweak>> = emptyMap(),
    /** Mode, then the button the lock key holds. */
    val lock: Map<String, String> = emptyMap(),
    /** Part of the game is flown with a Joy-Con in each hand, the arms out as wings: a pair gets the key for it (Wings). */
    val wings: Boolean = false,
    /** What the game plays with a pair is played with one hand too: a Joy-Con on its own stays when the game takes only pairs. */
    val oneHand: Boolean = false,
) {
    companion object {
        /** The app's own, from its assets (set once, at launch). */
        var all: List<BuiltInProfile> = emptyList()

        /** [language] is the phone's ("es"): the tips and the names of the keys in it, where the file has them. */
        fun load(text: String, language: String = "en"): List<BuiltInProfile> {
            val file = JSONObject(text)
            if (file.optInt("format") != 1) return emptyList()
            val words = file.optJSONObject("words")?.optJSONObject(language)
            fun said(english: String) = words?.text(english) ?: english
            return file.getJSONArray("games").objects().map { g ->
                BuiltInProfile(
                    id = g.getString("id"), title = g.getString("title"), players = if (g.has("players")) g.getInt("players") else null,
                    mode = PadMode.of(g.text("mode")), tip = g.text("tip")?.let(::said),
                    rumble = g.optJSONObject("rumble")?.let { RumbleTuning(it.optDouble("steady", 1.0), it.optDouble("hits", 1.0)) },
                    labels = g.optJSONObject("labels").mapObjects { m -> m.keys().asSequence().associateWith { said(m.getString(it)) } },
                    extras = g.optJSONObject("extras").mapArrays { a -> a.objects().map(ExtraKey::of).map { it.copy(label = it.label?.let(::said)) } },
                    layout = g.optJSONObject("layout").mapObjects { m -> m.mapObjects(ControlTweak::of) },
                    lock = g.optJSONObject("lock").strings(),
                    wings = g.optBoolean("wings"), oneHand = g.optBoolean("oneHand"),
                )
            }
        }

        /** [key] is what the phone remembers a game by: its title ID, or its name when it advertises none. */
        fun named(key: String, list: List<BuiltInProfile> = all) = list.firstOrNull { it.id.equals(key, ignoreCase = true) || it.title == key }
    }
}

/** What the player chose and changed for one game; null or empty where nothing was. */
data class GameProfile(
    val title: String? = null, val mode: PadMode? = null, val follow: Boolean? = null, val theme: String? = null,
    val scale: Double? = null, val deadzone: Double? = null, val floatingSticks: Boolean? = null, val pressHaptics: Boolean? = null,
    val motion: Boolean? = null, val rumble: Boolean? = null, val rumbleStrength: Double? = null, val steady: Double? = null, val hits: Double? = null,
    /** Mode, then control, then its tweak. */
    val layout: Map<String, Map<String, ControlTweak>> = emptyMap(),
    /** Mode, then button, then its tweak. */
    val buttons: Map<String, Map<String, ButtonTweak>> = emptyMap(),
    /** Mode, then all of its extra keys (they replace the built-in ones). */
    val extras: Map<String, List<ExtraKey>> = emptyMap(),
    /** Mode, then whether the Switch's touch screen is on the controller. */
    val touchScreen: Map<String, Boolean> = emptyMap(),
    /** Mode, then the stick the phone moves. */
    val gyro: Map<String, GyroStick> = emptyMap(),
    /** Mode, then stick (left, right), then its rule. */
    val sticks: Map<String, Map<String, StickRule>> = emptyMap(),
    /** Mode, then the area that steers a stick. */
    val camera: Map<String, CameraArea> = emptyMap(),
    /** Mode, then the button the lock key holds; empty for the one the player presses. */
    val lock: Map<String, String> = emptyMap(),
    /** The controller the player picked; null until they do (`ProfileUse.of`). */
    val use: ProfileUse? = null,
    /** The player's own controller starts from the default one, not from the game's built-in profile. */
    val plain: Boolean? = null,
) {
    /** Whether the player chose or changed anything (the title alone is no change). */
    val isDefault get() = copy(title = null) == GameProfile()

    /**
     * The player's own controller alone: without which one is picked and how the phone is held, which are the game's whatever the
     * controller.
     */
    val own get() = copy(title = null, use = null, plain = null, mode = null, follow = null)

    /**
     * Without the keys NX Pad once brought and no longer does, which a controller changed then still has: Auto, that held Go in Mario
     * Kart, where the lock key is now.
     */
    val upToDate get() = copy(
        extras = extras.mapValues { (_, keys) -> keys.filter { it.id !in RETIRED } }.filter { (mode, keys) -> keys.isNotEmpty() || extras[mode]!!.isEmpty() },
        layout = layout.mapValues { (_, tweaks) -> tweaks - RETIRED.map { "extra.$it" }.toSet() }.filterValues { it.isNotEmpty() },
    )

    /** The player has a controller of their own for the game. */
    val hasOwn get() = use == ProfileUse.CUSTOM || own != GameProfile()

    fun json(): JSONObject = JSONObject().putOpt("title", title).putOpt("mode", mode?.id).putOpt("follow", follow).putOpt("theme", theme)
        .putOpt("scale", scale).putOpt("deadzone", deadzone).putOpt("floatingSticks", floatingSticks).putOpt("pressHaptics", pressHaptics)
        .putOpt("motion", motion).putOpt("rumble", rumble).putOpt("rumbleStrength", rumbleStrength).putOpt("steady", steady).putOpt("hits", hits)
        .put("layout", layout.json { it.json { t -> t.json() } })
        .put("buttons", buttons.json { it.json { t -> t.json() } })
        .put("extras", extras.json { list -> JSONArray(list.map { it.json() }) })
        .put("touchScreen", touchScreen.json { it })
        .put("gyro", gyro.json { it.json() })
        .put("sticks", sticks.json { it.json { r -> r.json() } })
        .put("camera", camera.json { it.json() })
        .put("lock", lock.json { it }).putOpt("use", use?.id).putOpt("plain", plain)

    companion object {
        private val RETIRED = setOf("auto")

        fun of(o: JSONObject) = GameProfile(
            o.text("title"), PadMode.of(o.text("mode")), o.flag("follow"), o.text("theme"), o.number("scale"), o.number("deadzone"),
            o.flag("floatingSticks"), o.flag("pressHaptics"), o.flag("motion"), o.flag("rumble"), o.number("rumbleStrength"), o.number("steady"), o.number("hits"),
            layout = o.optJSONObject("layout").mapObjects { m -> m.mapObjects(ControlTweak::of) },
            buttons = o.optJSONObject("buttons").mapObjects { m -> m.mapObjects(ButtonTweak::of) },
            extras = o.optJSONObject("extras").mapArrays { it.objects().map(ExtraKey::of) },
            touchScreen = o.optJSONObject("touchScreen")?.let { m -> m.keys().asSequence().associateWith { m.optBoolean(it) } }.orEmpty(),
            gyro = o.optJSONObject("gyro").mapObjects(GyroStick::of),
            sticks = o.optJSONObject("sticks").mapObjects { m -> m.mapObjects(StickRule::of) },
            camera = o.optJSONObject("camera").mapObjects(CameraArea::of),
            lock = o.optJSONObject("lock").strings(), use = ProfileUse.of(o.text("use")), plain = o.flag("plain"),
        )
    }
}

/** The settings a controller plays with: nothing left open. */
data class PadSettings(
    val mode: PadMode = PadMode.PAIR,
    /** Change how the phone is held when the game takes other Joy-Cons. */
    val follow: Boolean = true,
    val theme: String = "wii", val scale: Double = 1.0, val deadzone: Double = 0.12, val floatingSticks: Boolean = false,
    val pressHaptics: Boolean = true, val motion: Boolean = true, val rumble: Boolean = true, val rumbleStrength: Double = 1.0,
    val tuning: RumbleTuning = RumbleTuning(), val custom: Map<PadMode, PadCustom> = emptyMap(),
    /** A Joy-Con on its own stays when the game takes only pairs (BuiltInProfile.oneHand). */
    val oneHand: Boolean = false,
) {
    fun custom(mode: PadMode) = custom[mode] ?: PadCustom()

    companion object {
        fun resolve(general: PadSettings, known: BuiltInProfile?, chosen: GameProfile?): PadSettings {
            val use = ProfileUse.of(chosen, known)
            val plain = use == ProfileUse.STANDARD || use == ProfileUse.CUSTOM && chosen?.plain == true
            return merge(general, chosen, known.takeUnless { plain }, chosen.takeIf { use == ProfileUse.CUSTOM }, known?.wings == true)
                .copy(oneHand = known?.oneHand == true)   // the game's too, whichever controller it is played with
        }

        private fun merge(general: PadSettings, chosen: GameProfile?, builtIn: BuiltInProfile?, player: GameProfile?, wings: Boolean) = general.copy(
            mode = chosen?.mode ?: builtIn?.mode ?: general.mode,
            follow = chosen?.follow ?: general.follow,
            theme = player?.theme ?: general.theme,
            scale = player?.scale ?: general.scale,
            deadzone = player?.deadzone ?: general.deadzone,
            floatingSticks = player?.floatingSticks ?: general.floatingSticks,
            pressHaptics = player?.pressHaptics ?: general.pressHaptics,
            motion = player?.motion ?: general.motion,
            rumble = player?.rumble ?: general.rumble,
            rumbleStrength = player?.rumbleStrength ?: general.rumbleStrength,
            tuning = RumbleTuning(player?.steady ?: builtIn?.rumble?.steady ?: general.tuning.steady, player?.hits ?: builtIn?.rumble?.hits ?: general.tuning.hits),
            custom = PadMode.entries.associateWith { mode ->
                val labels = builtIn?.labels?.get(mode.id).orEmpty()
                val buttons = labels.mapValues { ButtonTweak(label = it.value) }.toMutableMap()
                for ((button, tweak) in player?.buttons?.get(mode.id).orEmpty()) {
                    var t = buttons[button] ?: ButtonTweak()
                    // A key that sends another button does what that button does, unless the player named it
                    if (tweak.sends != null) t = t.copy(sends = tweak.sends, label = labels[tweak.sends])
                    if (tweak.label != null) t = t.copy(label = tweak.label)
                    if (tweak.latch != null) t = t.copy(latch = tweak.latch)
                    if (tweak.turbo != null) t = t.copy(turbo = tweak.turbo)
                    if (tweak.also != null) t = t.copy(also = tweak.also)
                    if (tweak.shift != null) t = t.copy(shift = tweak.shift)
                    if (tweak.second != null) t = t.copy(second = tweak.second)
                    buttons[button] = t
                }
                PadCustom(builtIn?.layout?.get(mode.id).orEmpty() + player?.layout?.get(mode.id).orEmpty(), buttons, player?.extras?.get(mode.id) ?: builtIn?.extras?.get(mode.id).orEmpty(),
                          player?.touchScreen?.get(mode.id) ?: false, player?.gyro?.get(mode.id), player?.sticks?.get(mode.id).orEmpty(), player?.camera?.get(mode.id),
                          PadButton.of(player?.lock?.get(mode.id) ?: builtIn?.lock?.get(mode.id))?.takeIf(mode::has),
                          wings = wings && mode == PadMode.PAIR)   // the game's need, whichever controller it is played with
            },
        )
    }
}

/** One mode's changes to the controller, resolved. */
data class PadCustom(
    val layout: Map<String, ControlTweak> = emptyMap(), val buttons: Map<String, ButtonTweak> = emptyMap(), val extras: List<ExtraKey> = emptyList(),
    val touchScreen: Boolean = false, val gyro: GyroStick? = null,
    /** By stick (left, right). */
    val sticks: Map<String, StickRule> = emptyMap(), val camera: CameraArea? = null,
    /** The button the lock key holds; null for the one the player presses. */
    val lock: PadButton? = null,
    /** It has the key that makes the phone a pair of wings. */
    val wings: Boolean = false,
)

// JSON

fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key)
fun JSONObject.flag(key: String): Boolean? = if (isNull(key)) null else optBoolean(key)
fun JSONObject.number(key: String): Double? = if (isNull(key)) null else optDouble(key)
fun JSONObject.texts(key: String): List<String>? = optJSONArray(key)?.let { a -> List(a.length(), a::getString) }
fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)

private fun JSONObject?.strings(): Map<String, String> = this?.keys()?.asSequence()?.associateWith { getString(it) }.orEmpty()

private fun <T> JSONObject?.mapObjects(f: (JSONObject) -> T): Map<String, T> =
    this?.keys()?.asSequence()?.associateWith { f(getJSONObject(it)) }.orEmpty()

private fun <T> JSONObject?.mapArrays(f: (JSONArray) -> T): Map<String, T> =
    this?.keys()?.asSequence()?.associateWith { f(getJSONArray(it)) }.orEmpty()

private fun <T> Map<String, T>.json(f: (T) -> Any): JSONObject = JSONObject().also { o -> forEach { (k, v) -> o.put(k, f(v)) } }
