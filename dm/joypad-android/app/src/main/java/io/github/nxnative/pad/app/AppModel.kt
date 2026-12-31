package io.github.nxnative.pad.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.nxnative.pad.input.GyroMath
import io.github.nxnative.pad.input.KeyMapper
import io.github.nxnative.pad.input.MotionSource
import io.github.nxnative.pad.input.RumblePlayer
import io.github.nxnative.pad.input.apply
import io.github.nxnative.pad.link.Endpoint
import io.github.nxnative.pad.link.GameInfo
import io.github.nxnative.pad.link.HostBrowser
import io.github.nxnative.pad.link.LinkEvent
import io.github.nxnative.pad.link.LinkStatus
import io.github.nxnative.pad.link.PadLink
import io.github.nxnative.pad.link.PadSnapshot
import io.github.nxnative.pad.link.PairAttempt
import io.github.nxnative.pad.link.Vibration
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.PairStore
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.ProfileStore
import io.github.nxnative.pad.model.ProfileUse
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.StickRule
import io.github.nxnative.pad.model.Vec2
import io.github.nxnative.pad.model.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One open game the phone is linked to: its own UDP session, player and way of holding the phone. Several can be open at once (one per
 * game running on the Macs it is paired with); the one shown gets the touches and the motion, the others get a released controller and
 * keep their player.
 */
class GameSession(
    /** The game's Bonjour service name, or "address:<what was typed>". */
    val id: String, var endpoint: Endpoint, title: String, macName: String, macID: Long?,
    /** What the phone remembers the game by (PairStore.Game.id). */
    val gameKey: String, mode: PadMode, val link: PadLink,
) {
    var title by mutableStateOf(title)
    var macName by mutableStateOf(macName)
    var macID by mutableStateOf(macID)
    /** How the phone is held for it now. */
    var mode by mutableStateOf(mode)
    /** What the game takes and who plays; null until it says (an older host never does). */
    var info by mutableStateOf<GameInfo?>(null)
    var status by mutableStateOf<LinkStatus>(LinkStatus.Connecting)
    var player by mutableStateOf<Int?>(null)
    var lights by mutableStateOf(0)
    var latencyMs by mutableStateOf<Int?>(null)

    /** What the game gets from the phone held so: [mode], or a pair one Joy-Con stands for ([PadMode.played]). */
    var plays = mode
    /** The player picked a mode the game does not take now: kept until the game asks for other controllers. */
    var forced: PadMode? = null
    /** The game's host takes the touch screen area's fingers; null until it welcomes the phone. */
    var takesTouch: Boolean? = null
    var follow: Job? = null
    /** Read on the link's thread: only the game shown rumbles the phone. */
    @Volatile var shown = false
}

/** Pairing with a Mac, as the pairing screen shows it. */
sealed interface PairState {
    data object Idle : PairState
    data object Working : PairState
    data class Done(val mac: String, val game: String) : PairState
    data class Failed(val message: String) : PairState
}

/** The app's state: which screen shows, the games the phone is linked to, pairing, and what the fingers press. Main thread only. */
class AppModel(context: Context, private val phone: Phone, val updates: Updates = Updates(context)) {
    enum class Screen { CONNECT, CONTROLLER }

    var screen by mutableStateOf(Screen.CONNECT)
        private set
    var mode by mutableStateOf(PadMode.PAIR)
        private set
    /** The controller the layout editor has open, over whatever is behind it. */
    var editing by mutableStateOf<PadMode?>(null)
    /** The screen stands up: an upright Joy-Con is on it. */
    val upright get() = (editing ?: if (screen == Screen.CONTROLLER) mode else PadMode.PAIR).upright
    /**
     * The picture stays the way it is turned: the player has their fingers on it, and in a game played by moving the phone it would turn
     * over in the middle, with the sensors' sides, and take the held keys along. The menu lets it turn again.
     */
    var steady by mutableStateOf(false)
        private set
    /** Something was touched on the controller since it came up: the phone is held the way its picture is. */
    private var inHand = false
    /** The controller shows without a game, to try it out. */
    var offline by mutableStateOf(false)
        private set
    /** The game whose profile is tried out offline, if any. */
    private var offlineGame by mutableStateOf<ProfileScope>(ProfileScope.General)
    /** The motion test is open: the sensors run without a game. */
    private var testingMotion = false
    val sessions = mutableStateListOf<GameSession>()
    var activeID by mutableStateOf<String?>(null)
        private set
    /** What the touch surface reports, for drawing the pressed keys and the stick knobs. */
    var frame by mutableStateOf(InputFrame())
        private set
    /** A line the controller shows for a few seconds: another game opened, the one played closed. */
    var notice by mutableStateOf<String?>(null)
        private set
    /** A line the games screen shows: why the phone came back to it. */
    var connectNotice by mutableStateOf<String?>(null)
        private set
    /** The game on the screen is new to this phone: the player picks the controller for it. */
    var choosing by mutableStateOf<ProfileScope.Game?>(null)
        private set

    // Pairing
    var showPairing by mutableStateOf(false)
        private set
    var pairState by mutableStateOf<PairState>(PairState.Idle)
        private set
    /** The Mac the pairing screen was opened for (a game that did not know this phone), if any. */
    var pairingFor by mutableStateOf<String?>(null)
        private set

    val browser = HostBrowser(context, phone::mayUseNetwork)
    val store = PairStore(context)
    val profiles = ProfileStore(context)
    val motion = MotionSource(context)
    private val rumble = RumblePlayer(context)
    private val scope0 = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mapper = KeyMapper()
    /** The keys under the fingers, before the profile's changes. */
    private var touched = InputFrame()
    /** What the sticks do besides tilting, by stick. */
    private var sticks: Map<String, StickRule> = emptyMap()
    /** The stick the phone moves, if the profile has one, and the wheel angle that is straight for it. */
    private var gyro: GyroStick? = null
    private var gyroCenter: Double? = null
    /** The menu lies over the controller: the phone in the hand steers nothing meanwhile. */
    private var covered = false
    /** Maps again sixty times a second while something changes without a touch: a stick the phone moves, a turbo key held. */
    private var beatJob: Job? = null
    private var toldNoTouch = false
    /** The phone is a pair of wings now (Wings), and what the player said about it: null leaves it to the game. */
    var flying by mutableStateOf(false)
        private set
    private var wantsFlying: Boolean? = null
    private var suspended = false
    private var offlineLights = 0
    /** Games the player left (Back to games): not joined by themselves again until they close and open again. */
    private val leftGames = mutableSetOf<String>()
    private var attempt: PairAttempt? = null
    private var waiting: Job? = null
    private var noticeJob: Job? = null
    private var sampleJob: Job? = null
    /** Linked games the network no longer lists, and since when: let go after 2 s (a browse that is starting over may list them a moment later). */
    private val missing = mutableMapOf<String, Long>()

    init {
        browser.onChange = ::hostsChanged
    }

    // What the screens read

    val active get() = sessions.firstOrNull { it.id == activeID }
    val status get() = active?.status ?: LinkStatus.Idle
    val player get() = active?.player
    val lights get() = if (offline) offlineLights else active?.lights ?: 0
    val latencyMs get() = active?.latencyMs
    val hostLabel get() = active?.macName.orEmpty()
    val gameTitle get() = if (offline) offlineGame.gameTitle else active?.title.orEmpty()
    val info get() = active?.info

    /** Whose settings the controller plays with. */
    val scope: ProfileScope get() = if (offline) offlineGame else active?.let { ProfileScope.Game(it.gameKey, it.title) } ?: ProfileScope.General
    val settings get() = profiles.settings(scope)
    val builtIn get() = scope.gameKey?.let { BuiltInProfile.named(it) }

    /** The players the game takes: what its built-in profile knows, or what it says. */
    private val playerLimit: Int? get() = builtIn?.players ?: info?.let { if (it.wanted > 1) it.wanted else it.slots.takeIf { n -> n > 0 } }

    /** A line about the players, under the phone's own. */
    val playersText: String? get() {
        if (offline || active == null) return null
        if (info?.use == GameInfo.Use.UNUSED) return tr("This game has no place for another player now. NX Pad stays ready.")
        val parts = listOfNotNull(
            info?.phones?.takeIf { it > 1 }?.let { tr("%lld phones", it) },
            playerLimit?.let { if (it == 1) tr("one-player game") else tr("up to %lld players", it) },
        )
        return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }.ifEmpty { null }
    }

    val statusText: String get() = if (offline) tr("Offline test") else when (val s = status) {
        LinkStatus.Idle -> tr("Not connected")
        LinkStatus.Connecting -> tr("Connecting…")
        LinkStatus.Waiting -> tr("Waiting for the game…")
        LinkStatus.Connected -> player?.let { tr("Player %lld", it + 1) } ?: tr("Press a button to play")
        LinkStatus.Lost -> tr("Reconnecting…")
        is LinkStatus.Failed -> s.message
    }

    /** Whether this game's Mac knows this phone. */
    fun isPaired(host: HostBrowser.Host) = host.macID?.let { store.key(it) } != null

    fun session(host: HostBrowser.Host) = sessions.firstOrNull { it.id == host.id }

    // Connecting

    /** The player picked a game: linked and shown, or the pairing screen when its Mac does not know this phone. */
    fun open(host: HostBrowser.Host) {
        connectNotice = null
        leftGames -= host.id
        if (!isPaired(host)) {
            pairingFor = host.macName ?: host.displayTitle
            pairState = PairState.Idle
            showPairing = true
            return
        }
        activate((session(host) ?: startSession(host)).id)
        enterController()
    }

    /** "192.168.1.20", "192.168.1.20:48620", "mac.local:48620" or "[fe80::1]:48620". False when it is not an address. */
    fun connect(address: String): Boolean {
        val endpoint = Endpoint.of(address) ?: return false
        val text = address.trim()
        val id = "address:$text"
        connectNotice = null
        if (sessions.none { it.id == id }) {
            start(GameSession(id, endpoint, text, text, null, text, profiles.settings(text).mode, PadLink(store.clientID, phone.platform)))
        }
        activate(id)
        enterController()
        return true
    }

    /** The controller without a game: as the general settings have it, or as a game's profile does. */
    fun startOffline(scope: ProfileScope = ProfileScope.General) {
        endAllSessions()
        offline = true
        offlineGame = scope
        choosing = null
        offlineLights = defaultLights(0)
        hold(profiles.settings(scope).mode)
        enterController()
    }

    /** Back to the games: every game is let go, and none is joined by itself again until it closes and opens again. */
    fun leave() {
        sessions.mapTo(leftGames) { it.id }
        endAllSessions()
        offline = false
        offlineGame = ProfileScope.General
        clearInput()
        screen = Screen.CONNECT
        rumble.stop()
        updateMotion()
        updateSteady()
    }

    /** The next open game, in the order they were linked. */
    fun switchToNextGame() {
        val i = sessions.indexOfFirst { it.id == activeID }
        if (sessions.size < 2 || i < 0) return
        val next = sessions[(i + 1) % sessions.size]
        activate(next.id)
        rumble.press()
        showNotice(tr("Now playing %@", next.title))
    }

    fun switchTo(id: String) {
        if (id != activeID && sessions.any { it.id == id }) activate(id)
    }

    // Pairing

    fun openPairing() {
        resetPairing()
        showPairing = true
    }

    fun closePairing() {
        resetPairing()
        showPairing = false
    }

    /** The six digits a Mac's Pair Phone… window shows: sent to every game on the network. */
    fun pair(code: String) {
        val digits = code.filter { it in '0'..'9' }
        if (digits.length != 6) return
        pairState = PairState.Working
        startPairing(PairAttempt.Secret.Code(digits), emptyList(), null)
    }

    /** An nxpad://pair link (the Mac's QR code, scanned in the app or by the phone's camera). False when it is not one. */
    fun pair(url: Uri): Boolean {
        if (!url.scheme.equals("nxpad", ignoreCase = true) || !url.host.equals("pair", ignoreCase = true)) return false
        fun item(name: String) = runCatching { url.getQueryParameter(name) }.getOrNull()
        val mac = item("m")?.let { runCatching { java.lang.Long.parseUnsignedLong(it, 16) }.getOrNull() } ?: return false
        val token = item("k")?.let(::unhex)?.takeIf { it.size == 16 } ?: return false
        val address = item("a")
        val port = item("p")?.toIntOrNull()?.takeIf { it in 1..65535 }
        val fixed = if (address != null && port != null) listOf(PairAttempt.Target(Endpoint(address, port), mac)) else emptyList()
        pairingFor = item("n")
        pairState = PairState.Working
        showPairing = true
        startPairing(PairAttempt.Secret.Token(token), fixed, mac)
        return true
    }

    fun forgetMac(id: Long) {
        store.forget(id)
        sessions.filter { it.macID == id }.forEach { endSession(it.id, null) }
    }

    private fun resetPairing() {
        waiting?.cancel()
        attempt?.cancel()
        attempt = null
        pairState = PairState.Idle
        pairingFor = null
    }

    private fun startPairing(secret: PairAttempt.Secret, fixed: List<PairAttempt.Target>, macID: Long?) {
        attempt?.cancel()
        waiting?.cancel()
        waiting = scope0.launch {
            fun targets() = fixed + browser.hosts.filter { it.macID != null && (macID == null || it.macID == macID) }.map { PairAttempt.Target(it.endpoint, it.macID!!) }
            // A Mac that never paired a phone starts listening when its Pair Phone… window opens: its game may take a moment to show up
            var tries = 0
            while (targets().isEmpty() && tries++ < 4) delay(1000)
            attempt = PairAttempt(secret, targets().distinct(), phone.name, store.clientID, phone.platform, ::pairingDone).also { it.start() }
        }
    }

    private fun pairingDone(outcome: PairAttempt.Outcome) {
        attempt = null
        pairState = when (outcome) {
            is PairAttempt.Outcome.Paired -> {
                store.add(outcome.host, outcome.macName, outcome.key)
                sessions.filter { it.macID == outcome.host }.forEach { it.link.setKey(outcome.key, outcome.host) }
                hostsChanged(browser.hosts)   // its games join now
                waiting = scope0.launch {
                    delay(1400)
                    closePairing()
                }
                PairState.Done(outcome.macName, outcome.game)
            }
            is PairAttempt.Outcome.Wrong -> PairState.Failed(
                if (outcome.renewed) tr("Wrong code. After too many tries the Mac shows a new one: type that one.") else tr("Wrong code. Check the numbers on the Mac."))
            PairAttempt.Outcome.Closed -> PairState.Failed(tr("No pairing window is open. In the game on your Mac, choose Controllers > Pair Phone…, then type the code it shows."))
            PairAttempt.Outcome.NoAnswer -> PairState.Failed(tr("No Mac answered. Open a game on your Mac and its Controllers > Pair Phone… window, on the same Wi-Fi as this phone."))
        }
        rumble.press()
    }

    // While playing

    fun update(new: InputFrame) {
        if (settings.pressHaptics && (new.keys - touched.keys).isNotEmpty()) rumble.press()
        if (!inHand && new != InputFrame()) {
            inHand = true
            updateSteady()
        }
        touched = new
        send()
    }

    /** The lock key: a key stays held without the finger, until it is tapped again or the lock key is. */
    fun toggleLock() {
        mapper.lock(settings.custom(mode).lock?.let { PadKey.Button(it) })
        rumble.press()
        if (mapper.arming) showNotice(tr("Tap the button to lock"))
        send()
    }

    /** What the fingers hold and the phone's own motion, to the screen and the game. */
    private fun send() {
        val out = mapper.map(touched.keys, SystemClock.elapsedRealtimeNanos() / 1e9)
        var new = touched.copy(keys = out.shown, shifted = out.shifted, locked = out.locked, arming = mapper.arming)
        var sent = new   // the screen draws the thumb's own tilt, the game gets what the stick's rule makes of it
        val pressed = mutableSetOf<PadButton>()
        for (side in Side.entries) {
            val (stick, buttons) = sticks[side.id]?.apply(new[side], mode) ?: continue
            sent = sent.with(side, stick)
            pressed += buttons
        }
        val rule = gyro
        val tilt = rule?.let { tilt(it, out.held + pressed) }
        if (tilt != null) {
            val side = rule.side(mode)
            new = new.with(side, GyroMath.add(new[side], tilt))
            sent = sent.with(side, GyroMath.add(sent[side], tilt))
        }
        frame = new
        motion.setShake(out.shake)
        motion.setWings(PadKey.wing(Side.LEFT) in out.shown, PadKey.wing(Side.RIGHT) in out.shown)
        beat(screen == Screen.CONTROLLER && !suspended && (out.beats || rule != null && !covered))
        val to = active
        if (offline || to == null) return
        val side = mode.side
        to.link.push(if (to.plays == PadMode.PAIR && side != null) PadSnapshot.asPair(out.buttons + pressed, sent[side], mode)
                     else PadSnapshot.of(out.buttons + pressed, sent.leftStick, sent.rightStick, mode))
        to.link.pushTouches(new.touches)
    }

    /**
     * The tilt the phone gives a stick now; null while it gives none. A wheel is straight when level, or where the phone is as the
     * button it waits for goes down.
     */
    private fun tilt(rule: GyroStick, held: Set<PadButton>): Vec2? {
        val button = PadButton.of(rule.hold)
        if (covered || button != null && button !in held) {
            gyroCenter = null
            return null
        }
        val now = motion.reading()
        val center = gyroCenter ?: (if (button == null) 0.0 else GyroMath.wheelAngle(now.gravity)).also { gyroCenter = it }
        return GyroMath.tilt(rule, now.gravity, now.rot, center)
    }

    /** The wings key: the phone flies, or is a controller again, until the game takes other controllers. */
    fun toggleFlying() {
        wantsFlying = !flying
        rumble.press()
        updateFlying()
        if (!flying) showNotice(tr("The phone is a controller again"))
    }

    /** By itself the phone flies while the game takes nothing but a pair, as it does in the air alone. */
    private fun updateFlying() {
        val on = settings.custom(mode).wings && (wantsFlying ?: (!offline && PadMode.pairOnly(active?.info?.styles ?: 0)))
        if (on == flying) return
        flying = on
        clearInput()
        motion.setFlying(on)
        if (on) showNotice(tr("Wings: turn the phone to steer, lean it to climb or dive, lift and drop it to flap"))
    }

    private fun beat(on: Boolean) {
        if (!on) {
            beatJob?.cancel()
            beatJob = null
        } else if (beatJob == null) beatJob = scope0.launch {
            while (true) {
                delay(16)
                send()
            }
        }
    }

    /** A page opened over the controller, or closed. */
    fun setCovered(on: Boolean) {
        covered = on
        updateSteady()
        if (screen == Screen.CONTROLLER) send()
    }

    private fun updateSteady() {
        if (screen != Screen.CONTROLLER || covered || suspended) inHand = false
        steady = inHand || testingMotion
    }

    /** A touch screen area for a game whose host takes none: say why it does nothing, once. */
    private fun checkTouch() {
        val none = settings.custom(mode).touchScreen && !offline && active?.takesTouch == false
        if (none && !toldNoTouch) showNotice(tr("This game's app was built before the touch screen area, and takes no touches from it"))
        toldNoTouch = none
    }

    /** The player chose how to hold the phone: kept for this game, whatever the others have. */
    fun choose(picked: PadMode) {
        val to = active.takeIf { !offline }
        val info = to?.info ?: GameInfo()
        val both = picked.standsForPair(info.styles)
        val new = if (both && to?.mode == PadMode.PAIR) picked.held(upright = true) else picked   // as a pair's are; sideways is a switch away
        profiles.setMode(if (info.hold == GameInfo.Hold.UPRIGHT) new.held(upright = false) else new, scope)   // upright is the game's wish for now, not the player's
        if (to == null) return hold(new)
        to.forced = if (PadMode.following(new, info.styles, info.hold, settings.oneHand) == new) null else new
        change(new, to)
        if (both) showNotice(tr("The game takes a pair now: this Joy-Con plays as both"))
    }

    private fun change(new: PadMode, of: GameSession) {
        if (new == of.mode) return
        of.mode = new
        of.plays = new.played(of.info?.styles ?: 0)
        if (of.id == activeID) hold(new, of.plays)
        of.link.setSides(of.plays.sides)
    }

    /** The game takes other controllers, and gets another one from the phone held as it is: at once, as it may be asking for it. */
    private fun present(s: GameSession) {
        val new = s.mode.played(s.info?.styles ?: 0)
        if (new == s.plays) return
        s.plays = new
        if (s.id == activeID && !offline) {
            motion.setMode(new)
            rumble.setMode(new)
        }
        s.link.setSides(new.sides)
        if (s.id == activeID && !offline) send()   // what the fingers hold goes on: the link starts from nothing
    }

    /** The controller on the screen as [new], its sensors and its buzz as what the game gets from it. */
    private fun hold(new: PadMode, plays: PadMode = new) {
        if (new.upright != mode.upright) inHand = false   // the picture turns with it first
        mode = new
        wantsFlying = null
        clearInput()
        updateSteady()
        motion.setMode(plays)
        rumble.setMode(plays)
        applySettings()
    }

    private fun clearInput() {
        mapper.release()
        touched = InputFrame()
        frame = InputFrame()
        gyroCenter = null
        motion.setShake(false)
        motion.setWings(left = false, right = false)
    }

    /** The settings of the game on the screen changed, or another game is on it. */
    fun applySettings() {
        val s = settings
        mapper.configure(s.custom(mode), mode)
        sticks = s.custom(mode).sticks
        if (gyro != s.custom(mode).gyro) {
            gyro = s.custom(mode).gyro
            gyroCenter = null
        }
        rumble.configure(s.rumble, s.rumbleStrength, s.tuning)
        updateFlying()
        updateMotion()
        checkTouch()
        if (screen == Screen.CONTROLLER) send()
    }

    /** The motion test opened or closed. */
    fun setTestingMotion(on: Boolean) {
        testingMotion = on
        updateMotion()
        updateSteady()
    }

    /** Something to feel, with the settings of [scope]; the game's own come back once it is over. */
    fun testRumble(sample: RumblePlayer.Sample, scope: ProfileScope) {
        val s = profiles.settings(scope)
        rumble.configure(true, s.rumbleStrength, s.tuning)
        rumble.play(sample)
        sampleJob?.cancel()
        sampleJob = scope0.launch {
            delay(1800)
            applySettings()
        }
    }

    val canRumble get() = rumble.supported

    /** The app is on the screen, or no longer. */
    fun setVisible(visible: Boolean) {
        if (visible) {
            missing.clear()
            browser.start()
            if (suspended) {
                suspended = false
                sessions.forEach { it.link.resume() }
                if (screen == Screen.CONTROLLER) send()
            }
        } else {
            suspended = true
            clearInput()   // nothing stays locked while the phone is away
            sessions.forEach { it.link.suspend() }
            rumble.stop()
            browser.stop()
        }
        updateMotion()
        updateSteady()
    }

    // Sessions

    /**
     * The games on the network changed: remember the paired Macs' games, let go of the games that closed, and join the paired ones that
     * opened (showing the controller when the phone was waiting on the games screen).
     */
    private fun hostsChanged(hosts: List<HostBrowser.Host>) {
        if (suspended) return   // the list of a stopped browser is empty: no game closed, and those left stay left
        val ids = hosts.map { it.id }.toSet()
        leftGames.retainAll(ids)
        for (h in hosts) h.macID?.let { store.saw(h.gameKey, h.displayTitle, it, h.macName) }
        for (s in sessions) if (!s.id.startsWith("address:")) {
            val host = hosts.firstOrNull { it.id == s.id }
            if (host == null) {
                if (s.id !in missing) missing[s.id] = SystemClock.elapsedRealtimeNanos()
                continue
            }
            // Gone and back, or at another port: it opened again
            if (missing.remove(s.id) != null || host.endpoint != s.endpoint) {
                s.endpoint = host.endpoint
                s.link.reconnect(host.endpoint)
            }
        }
        if (missing.isNotEmpty()) dropMissingSoon()
        if (!profiles.autoJoin || offline) return
        val wasEmpty = sessions.isEmpty()
        val joined = hosts.filter { isPaired(it) && session(it) == null && it.id !in leftGames }.map(::startSession)
        val first = joined.firstOrNull() ?: return
        if (wasEmpty) {
            activate(first.id)
            if (screen == Screen.CONNECT) {
                connectNotice = null
                enterController()
            }
        } else if (screen == Screen.CONTROLLER) {
            showNotice(if (joined.size == 1) tr("%@ is open: ⇄ switches to it", first.title) else tr("More games are open: ⇄ switches between them"))
        }
    }

    private fun dropMissingSoon() = scope0.launch {
        delay(2200)
        dropMissing()
    }

    /**
     * Games off the network for 2 s are let go, but for one that still answers: a phone can lose sight of a game's advertisement
     * while the game is there. That one stays until it is silent too (its status, in [handle]).
     */
    private fun dropMissing() {
        if (suspended) return
        val now = SystemClock.elapsedRealtimeNanos()
        for ((id, since) in missing.toMap()) if (now - since >= 2_000_000_000) {
            if (sessions.any { it.id == id && it.status == LinkStatus.Connected }) continue
            missing -= id
            sessions.firstOrNull { it.id == id }?.let { endSession(id, tr("%@ closed", it.title)) }
        }
    }

    private fun startSession(host: HostBrowser.Host): GameSession {
        val mode = profiles.settings(host.gameKey).mode   // the player's for this game, or its built-in profile's
        val s = GameSession(host.id, host.endpoint, host.displayTitle, host.macName ?: host.name, host.macID, host.gameKey, mode, PadLink(store.clientID, phone.platform))
        host.macID?.let { store.saw(host.gameKey, host.displayTitle, it, host.macName) }
        start(s)
        return s
    }

    private fun start(s: GameSession) {
        sessions += s
        s.link.onEvent = { handle(it, s) }
        s.link.onRumble = { if (s.shown) rumble.play(it) }
        val features = (if (motion.isAvailable) Wire.HAS_MOTION else 0) or (if (rumble.supported) Wire.HAS_RUMBLE else 0)
        s.link.connect(s.endpoint, s.macID, s.macID?.let(store::key), s.plays.sides, phone.name, features)
    }

    /** The game the touches and the motion go to; the one shown before gets a released controller and keeps its player. */
    private fun activate(id: String) {
        val s = sessions.firstOrNull { it.id == id } ?: return
        active?.takeIf { it.id != id }?.let { old ->
            old.link.push(PadSnapshot())
            old.link.pushTouches(emptyList())
            old.link.setMotion(null)
            old.shown = false
            rumble.play(Vibration.SILENT)
        }
        activeID = id
        offline = false
        offlineGame = ProfileScope.General
        s.shown = true
        s.link.setMotion(motion)
        hold(s.mode, s.plays)
        choosing = (scope as? ProfileScope.Game)?.takeIf { !id.startsWith("address:") && profiles.isNew(it.key) }
    }

    /** The player picked a controller for a game, or closed the question ([use] null): what it plays with now is the pick. */
    fun pick(use: ProfileUse?, scope: ProfileScope.Game) {
        profiles.setUse(use ?: profiles.use(scope.key), scope)
        refreshMode(scope)
    }

    /** The controller of a game changed: the phone is held as it says, when that game is on the screen. */
    fun refreshMode(scope: ProfileScope) {
        if (choosing == scope) choosing = null
        if (scope != this.scope) return
        val to = active
        if (to != null && !offline) change(wantedMode(to) ?: settings.mode, to) else if (mode != settings.mode) hold(settings.mode)
        applySettings()
    }

    private fun endSession(id: String, notice: String?) {
        val s = sessions.firstOrNull { it.id == id } ?: return
        sessions -= s
        missing -= id
        close(s)
        if (id != activeID) return
        activeID = null
        rumble.play(Vibration.SILENT)
        val next = sessions.firstOrNull()
        if (next != null) {
            activate(next.id)
            if (notice != null) showNotice(notice)
        } else if (screen == Screen.CONTROLLER && !offline) {
            connectNotice = notice
            screen = Screen.CONNECT
            rumble.stop()
            updateMotion()
            updateSteady()
        }
    }

    private fun endAllSessions() {
        sessions.forEach(::close)
        sessions.clear()
        activeID = null
    }

    private fun close(s: GameSession) {
        s.shown = false
        s.follow?.cancel()
        s.link.disconnect()
    }

    private fun enterController() {
        screen = Screen.CONTROLLER
        updateMotion()
    }

    private fun updateMotion() {
        // Only a game on the other end reads the phone's motion, the motion test, or a stick the phone moves.
        val s = settings
        motion.setSending(s.motion)
        val game = s.motion && !offline && active != null
        if (!suspended && (testingMotion || screen == Screen.CONTROLLER && (game || gyro != null))) motion.start() else motion.stop()
    }

    private fun showNotice(text: String) {
        notice = text
        noticeJob?.cancel()
        noticeJob = scope0.launch {
            delay(3500)
            notice = null
        }
    }

    private fun handle(event: LinkEvent, s: GameSession) {
        if (s !in sessions) return
        when (event) {
            is LinkEvent.Status -> {
                s.status = event.status
                if (event.status != LinkStatus.Connected) s.latencyMs = null
                if (event.status == LinkStatus.Lost || event.status == LinkStatus.Connecting) s.info = null
                if (event.status != LinkStatus.Connected && s.id in missing) {   // off the network, and silent now: 2 s to come back
                    missing[s.id] = SystemClock.elapsedRealtimeNanos()
                    dropMissingSoon()
                }
            }
            is LinkEvent.Welcome -> {
                val w = event.message
                s.player = w.player.takeIf { it < 8 }   // 255: the game takes a controller at its first button press (Press a button to join)
                s.lights = if (w.lights != 0) w.lights else s.player?.let(::defaultLights) ?: 0
                if (w.title.isNotEmpty()) s.title = w.title
                s.takesTouch = w.flags and Wire.TAKES_TOUCH != 0
                if (s.id == activeID) checkTouch()
            }
            is LinkEvent.Lights -> s.lights = event.lights
            is LinkEvent.Latency -> s.latencyMs = event.ms
            is LinkEvent.Game -> {
                val other = s.info?.styles != event.info.styles
                if (other || s.info?.hold != event.info.hold) s.forced = null
                s.info = event.info
                if (other && s.id == activeID) {
                    wantsFlying = null
                    updateFlying()
                }
                present(s)
                followGame(s)
            }
            is LinkEvent.NeedKey -> {
                val key = store.key(event.mac)
                if (key != null) {
                    s.macID = event.mac
                    s.link.setKey(key, event.mac)
                } else notPaired(s, event.mac)
            }
            LinkEvent.NotPaired -> {
                // The Mac forgot this phone (Forget on the Mac, or its paired phones' file went): this phone forgets it too
                s.macID?.let(store::forget)
                notPaired(s, s.macID)
            }
        }
    }

    /**
     * The game says which controllers it takes: hold the phone as one of them, as the player prefers when that is one. A moment later, as
     * games change their mind a few times while a screen opens.
     */
    private fun followGame(s: GameSession) {
        s.follow?.cancel()
        s.follow = null
        if ((wantedMode(s) ?: return) == s.mode) return
        s.follow = scope0.launch {
            delay(400)
            val new = wantedMode(s)
            if (new == null || new == s.mode) return@launch
            change(new, s)
            if (s.id == activeID && !flying) showNotice(when (new) {
                PadMode.PAIR -> tr("The game takes a Joy-Con pair now")
                PadMode.LEFT -> tr("The game takes one Joy-Con now: the left one, held sideways")
                PadMode.RIGHT -> tr("The game takes one Joy-Con now: the right one, held sideways")
                PadMode.LEFT_UP, PadMode.RIGHT_UP -> tr("The game wants the Joy-Con upright: stand the phone up")
            })
        }
    }

    private fun wantedMode(s: GameSession): PadMode? {
        val settings = profiles.settings(s.gameKey)
        val info = s.info
        return if (!settings.follow || s.forced != null || info == null) null else PadMode.following(settings.mode, info.styles, info.hold, settings.oneHand)
    }

    private fun notPaired(s: GameSession, mac: Long?) {
        val name = s.macName
        endSession(s.id, null)
        if (mac != null) sessions.filter { it.macID == mac }.forEach { endSession(it.id, null) }
        pairingFor = name
        pairState = PairState.Failed(tr("This Mac does not know this phone (any more). Pair it again with the code the Mac shows."))
        showPairing = true
    }

    companion object {
        /** The Switch's player light patterns, players 1 to 8. */
        fun defaultLights(player: Int) = intArrayOf(0b0001, 0b0011, 0b0111, 0b1111, 0b1001, 0b0101, 0b1101, 0b0110)[player.coerceIn(0, 7)]

        fun unhex(text: String): ByteArray? {
            if (text.length % 2 != 0 || text.any { it.digitToIntOrNull(16) == null }) return null
            return ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        }
    }
}
