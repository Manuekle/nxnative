package io.github.nxnative.pad.model

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONObject

/** Which settings a screen shows and changes: the general ones, or one game's. */
sealed interface ProfileScope {
    data object General : ProfileScope
    /** The game's key (PairStore.Game.id) and its name. */
    data class Game(val key: String, val title: String) : ProfileScope

    val gameKey: String? get() = (this as? Game)?.key
    val gameTitle: String get() = (this as? Game)?.title.orEmpty()
}

/** The settings on this phone: the general ones, and each game's own on top of its built-in profile (Profiles.kt). */
class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // The general settings are kept as a game's profile is: everything said, the keys and the layout aside
    var general by mutableStateOf(load())
        private set
    var games by mutableStateOf(loadGames())
        private set

    /** Join the open games of the paired Macs by themselves. */
    var autoJoin by mutableStateOf(prefs.getBoolean("autoJoin", true))
        private set
    var lastAddress by mutableStateOf(prefs.getString("lastAddress", "").orEmpty())
        private set

    fun changeAutoJoin(on: Boolean) {
        autoJoin = on
        prefs.edit { putBoolean("autoJoin", on) }
    }

    fun changeLastAddress(text: String) {
        lastAddress = text
        prefs.edit { putString("lastAddress", text) }
    }

    fun settings(key: String?): PadSettings =
        if (key == null) general else PadSettings.resolve(general, BuiltInProfile.named(key), games[key])

    fun settings(scope: ProfileScope) = settings(scope.gameKey)

    /** The controller the game is played with. */
    fun use(key: String) = ProfileUse.of(games[key], BuiltInProfile.named(key))

    /** The player has a controller of their own for the game, whichever they play with. */
    fun hasOwn(key: String) = games[key]?.hasOwn == true

    /** The player never picked a controller for the game, nor changed anything for it. */
    fun isNew(key: String) = games[key]?.let { it.use == null && !it.hasOwn } ?: true

    /** What the player's own controller starts from: null for the default one. */
    private fun base(key: String) = if (games[key]?.plain == true) null else BuiltInProfile.named(key)

    /** Another controller for the game; the player's own is kept as it is. */
    fun setUse(use: ProfileUse, scope: ProfileScope.Game) = set(scope, { it }) { it.copy(use = use) }

    /** The player's own controller, made anew from another ([from]): what theirs had is gone. */
    fun startOwn(from: ProfileUse, scope: ProfileScope.Game) = set(scope, { it }) {
        GameProfile(it.title, it.mode, it.follow, use = ProfileUse.CUSTOM, plain = if (from == ProfileUse.STANDARD) true else null)
    }

    /** Without a controller of the player's own: the game's built-in one again, or the default one. */
    fun deleteOwn(scope: ProfileScope.Game) = set(scope, { it }) {
        GameProfile(it.title, it.mode, it.follow, use = ProfileUse.of(null, BuiltInProfile.named(scope.key)))
    }

    /** A change of one setting: the general one, or the game's own. */
    fun set(scope: ProfileScope, general: (PadSettings) -> PadSettings, game: (GameProfile) -> GameProfile) {
        when (scope) {
            ProfileScope.General -> {
                this.general = general(this.general)
                save()
            }
            is ProfileScope.Game -> {
                val old = games[scope.key] ?: GameProfile()
                var p = game(old)
                if (p.own != old.own && p.own != GameProfile()) p = p.copy(use = ProfileUse.CUSTOM)   // a change is one to the player's own controller
                if (scope.title.isNotEmpty()) p = p.copy(title = scope.title)
                games = if (p.isDefault) games - scope.key else games + (scope.key to p)
                saveGames()
            }
        }
    }

    fun setMode(mode: PadMode, scope: ProfileScope) = set(scope, { it.copy(mode = mode) }, { it.copy(mode = mode) })

    // The layout editor and the keys (a game's; the general settings have none)

    fun setTweak(scope: ProfileScope.Game, mode: PadMode, control: String, tweak: ControlTweak) =
        set(scope, { it }) { it.copy(layout = it.layout.with(mode.id, control, tweak.takeUnless { t -> t == (base(scope.key)?.layout?.get(mode.id)?.get(control) ?: ControlTweak()) })) }

    fun setButton(scope: ProfileScope.Game, mode: PadMode, button: PadButton, tweak: ButtonTweak) =
        set(scope, { it }) { it.copy(buttons = it.buttons.with(mode.id, button.id, tweak.takeUnless { t -> t.isDefault })) }

    fun setExtras(scope: ProfileScope.Game, mode: PadMode, extras: List<ExtraKey>) = set(scope, { it }) {
        val builtIn = base(scope.key)?.extras?.get(mode.id).orEmpty()
        it.copy(extras = if (extras == builtIn) it.extras - mode.id else it.extras + (mode.id to extras))
    }

    fun setTouchScreen(scope: ProfileScope.Game, mode: PadMode, on: Boolean) =
        set(scope, { it }) { it.copy(touchScreen = if (on) it.touchScreen + (mode.id to true) else it.touchScreen - mode.id) }

    fun setGyro(scope: ProfileScope.Game, mode: PadMode, gyro: GyroStick?) =
        set(scope, { it }) { it.copy(gyro = if (gyro == null) it.gyro - mode.id else it.gyro + (mode.id to gyro)) }

    fun setStick(scope: ProfileScope.Game, mode: PadMode, side: Side, rule: StickRule) =
        set(scope, { it }) { it.copy(sticks = it.sticks.with(mode.id, side.id, rule.takeUnless { r -> r.isDefault })) }

    fun setCamera(scope: ProfileScope.Game, mode: PadMode, camera: CameraArea?) =
        set(scope, { it }) { it.copy(camera = if (camera == null) it.camera - mode.id else it.camera + (mode.id to camera)) }

    /** The button the lock key holds; null for the one the player presses. */
    fun setLock(scope: ProfileScope.Game, mode: PadMode, button: PadButton?) = set(scope, { it }) {
        val name = button?.id.orEmpty()
        it.copy(lock = if (name == base(scope.key)?.lock?.get(mode.id).orEmpty()) it.lock - mode.id else it.lock + (mode.id to name))
    }

    fun resetLayout(scope: ProfileScope.Game, mode: PadMode) = set(scope, { it }) {
        it.copy(layout = it.layout - mode.id, buttons = it.buttons - mode.id, extras = it.extras - mode.id, touchScreen = it.touchScreen - mode.id, gyro = it.gyro - mode.id,
                sticks = it.sticks - mode.id, camera = it.camera - mode.id, lock = it.lock - mode.id)
    }

    private fun <T : Any> Map<String, Map<String, T>>.with(mode: String, key: String, value: T?): Map<String, Map<String, T>> {
        val inner = get(mode).orEmpty().let { if (value == null) it - key else it + (key to value) }
        return if (inner.isEmpty()) this - mode else this + (mode to inner)
    }

    private fun load(): PadSettings {
        val p = prefs.getString("general", null)?.let { runCatching { GameProfile.of(JSONObject(it)) }.getOrNull() }
        return PadSettings.resolve(PadSettings(), null, p).copy(custom = emptyMap())
    }

    private fun loadGames(): Map<String, GameProfile> = runCatching {
        val o = JSONObject(prefs.getString("games", "{}")!!)
        o.keys().asSequence().associateWith { GameProfile.of(o.getJSONObject(it)).upToDate }
    }.getOrDefault(emptyMap())

    private fun save() {
        val g = general
        val p = GameProfile(null, g.mode, g.follow, g.theme, g.scale, g.deadzone, g.floatingSticks, g.pressHaptics, g.motion, g.rumble, g.rumbleStrength, g.tuning.steady, g.tuning.hits)
        prefs.edit { putString("general", p.json().toString()) }
    }

    private fun saveGames() = prefs.edit { putString("games", JSONObject().also { o -> games.forEach { (k, p) -> o.put(k, p.json()) } }.toString()) }
}
