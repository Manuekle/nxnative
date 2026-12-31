import Network
import Observation
import os
import SwiftUI
import UIKit

/// One open game the phone is linked to: its own UDP session, player and way of holding the phone. Several can be open at
/// once (one per game running on the Macs it is paired with); the one shown gets the touches and the motion, the others
/// get a released controller and keep their player.
@MainActor
@Observable
final class GameSession: Identifiable {
    /// The game's Bonjour service name, or "address:<what was typed>".
    let id: String
    let endpoint: NWEndpoint
    var title: String
    var macName: String
    var macID: UInt64?
    /// What the phone remembers the game by (PairStore.Game.id).
    let gameKey: String
    /// How the phone is held for it now.
    var mode: PadMode
    /// What the game gets from the phone held so: `mode`, or a pair one Joy-Con stands for (PadMode.played).
    @ObservationIgnored var plays: PadMode
    /// What the game takes and who plays; nil until it says (an older host never does).
    var info: GameInfo?
    /// The game's host takes the touch screen area's fingers; nil until it welcomes the phone.
    var takesTouch: Bool?
    /// The player picked a mode the game does not take now: kept until the game asks for other controllers.
    @ObservationIgnored var forced: PadMode?
    @ObservationIgnored var follow: Task<Void, Never>?
    var status: LinkStatus = .connecting
    var player: Int?
    var lights: UInt8 = 0
    var latencyMs: Int?

    @ObservationIgnored let link = PadLink()
    /// Read on the link's queue: only the game shown rumbles the phone.
    @ObservationIgnored let shown = OSAllocatedUnfairLock(initialState: false)

    init(id: String, endpoint: NWEndpoint, title: String, macName: String, macID: UInt64?, gameKey: String, mode: PadMode) {
        self.id = id
        self.endpoint = endpoint
        self.title = title
        self.macName = macName
        self.macID = macID
        self.gameKey = gameKey
        self.mode = mode
        self.plays = mode
    }
}

/// Pairing with a Mac, as the pairing sheet shows it.
enum PairState: Equatable {
    case idle
    case working
    case done(mac: String, game: String)
    case failed(String)
}

/// The app's state: which screen shows, the games the phone is linked to, pairing, and what the fingers press.
@MainActor
@Observable
final class AppModel {
    enum Screen: Equatable {
        case connect
        case controller
    }

    private(set) var screen: Screen = .connect
    private(set) var mode: PadMode = .pair
    /// The controller the layout editor has open, over whatever is behind it.
    var editing: PadMode?
    /// The screen stands up: an upright Joy-Con is on it.
    var upright: Bool { (editing ?? (screen == .controller ? mode : .pair)).upright }
    /// The picture stays the way it is turned: the player has their fingers on it, and in a game played by moving the phone it would
    /// turn over in the middle, with the sensors' sides, and take the held keys along. The menu lets it turn again.
    private(set) var steady = false
    /// Something was touched on the controller since it came up: the phone is held the way its picture is.
    @ObservationIgnored private var inHand = false
    /// The controller shows without a game, to try it out.
    private(set) var offline = false
    /// The game whose profile is tried out offline, if any: its key and name.
    private(set) var offlineGame: ProfileScope = .general
    /// The motion test is open: the sensors run without a game.
    private(set) var testingMotion = false
    private(set) var sessions: [GameSession] = []
    private(set) var activeID: String?
    /// What the touch surface reports, for drawing the pressed keys and the stick knobs.
    private(set) var frame = InputFrame()
    /// A line the controller shows for a few seconds: another game opened, the one played closed.
    private(set) var notice: String?
    /// A line the games screen shows: why the phone came back to it.
    private(set) var connectNotice: String?
    /// The game on the screen is new to this phone: the player picks the controller for it.
    var choosing: ProfileScope?

    // Pairing
    var showPairing = false
    private(set) var pairState: PairState = .idle
    /// The Mac the pairing sheet was opened for (a game that did not know this phone), if any.
    private(set) var pairingFor: String?

    let browser = HostBrowser()
    let store = PairStore()
    let profiles = ProfileStore()
    let motion = MotionSource()
    private let rumble = RumblePlayer()
    @ObservationIgnored private var mapper = KeyMapper()
    /// The keys under the fingers, before the profile's changes.
    @ObservationIgnored private var touched = InputFrame()
    /// What the sticks do besides tilting, by stick.
    @ObservationIgnored private var sticks: [String: StickRule] = [:]
    /// The stick the phone moves, if the profile has one, and the wheel angle that is straight for it.
    @ObservationIgnored private var gyro: GyroStick?
    @ObservationIgnored private var gyroCenter: Double?
    /// The menu lies over the controller: the phone in the hand steers nothing meanwhile.
    @ObservationIgnored private var covered = false
    /// Maps again sixty times a second while something changes without a touch: a stick the phone moves, a turbo key held.
    @ObservationIgnored private var beatTask: Task<Void, Never>?
    @ObservationIgnored private var toldNoTouch = false
    /// The phone is a pair of wings now (Wings), and what the player said about it: nil leaves it to the game.
    private(set) var flying = false
    @ObservationIgnored private var wantsFlying: Bool?
    @ObservationIgnored private var suspended = false
    @ObservationIgnored private var offlineLights: UInt8 = 0
    /// Games the player left (Back to games): not joined by themselves again until they close and open again.
    @ObservationIgnored private var leftGames: Set<String> = []
    @ObservationIgnored private var attempt: PairAttempt?
    @ObservationIgnored private var noticeTask: Task<Void, Never>?
    @ObservationIgnored private var sampleTask: Task<Void, Never>?
    /// Linked games the network no longer lists, and since when: let go after 2 s (a browse that is starting over may
    /// list them a moment later).
    @ObservationIgnored private var missing: [String: Date] = [:]

    init() {
        for old in store.takeOldModes() where profiles.games[old.gameID]?.mode == nil {
            profiles.setMode(old.mode, .game(old.gameID, old.title))
        }
        browser.onChange = { [weak self] hosts in self?.hostsChanged(hosts) }
        browser.start()
    }

    // MARK: What the screens read

    var active: GameSession? { sessions.first { $0.id == activeID } }
    var status: LinkStatus { active?.status ?? .idle }
    var player: Int? { active?.player }
    var lights: UInt8 { offline ? offlineLights : active?.lights ?? 0 }
    var latencyMs: Int? { active?.latencyMs }
    var hostLabel: String { active?.macName ?? "" }
    var gameTitle: String {
        if offline, case .game(_, let title) = offlineGame { return title }
        return active?.title ?? ""
    }
    var info: GameInfo? { active?.info }

    /// Whose settings the controller plays with.
    var scope: ProfileScope {
        if offline { return offlineGame }
        return active.map { .game($0.gameKey, $0.title) } ?? .general
    }
    var settings: PadSettings { profiles.settings(scope) }
    var builtIn: BuiltInProfile? { scope.gameKey.flatMap { BuiltInProfile.named($0) } }

    /// The players the game takes: what it says, or what its built-in profile knows.
    var playerLimit: Int? {
        if let known = builtIn?.players { return known }
        guard let info else { return nil }
        return info.wanted > 1 ? info.wanted : info.slots > 0 ? info.slots : nil
    }

    /// A line about the players, under the phone's own.
    var playersText: String? {
        guard !offline, active != nil else { return nil }
        if let info, info.use == .unused {
            return String(localized: "This game has no place for another player now. NX Pad stays ready.")
        }
        var parts: [String] = []
        if let phones = info?.phones, phones > 1 { parts.append(String(localized: "\(phones) phones")) }
        if let limit = playerLimit { parts.append(limit == 1 ? String(localized: "one-player game") : String(localized: "up to \(limit) players")) }
        guard !parts.isEmpty else { return nil }
        let text = parts.joined(separator: " · ")
        return text.prefix(1).uppercased() + text.dropFirst()
    }

    var statusText: String {
        if offline { return String(localized: "Offline test") }
        switch status {
        case .idle: return String(localized: "Not connected")
        case .connecting: return String(localized: "Connecting…")
        case .waiting: return String(localized: "Waiting for the game…")
        case .connected:
            guard let player else { return String(localized: "Press a button to play") }
            return String(localized: "Player \(player + 1)")
        case .lost: return String(localized: "Reconnecting…")
        case .failed(let message): return message
        }
    }

    /// Whether this game's Mac knows this phone (a game of protocol 1, without a Mac ID, is taken as it comes).
    func isPaired(_ host: HostBrowser.Host) -> Bool {
        guard let mac = host.macID else { return false }
        return store.key(for: mac) != nil
    }

    func session(for host: HostBrowser.Host) -> GameSession? { sessions.first { $0.id == host.id } }

    // MARK: Connecting

    /// The player picked a game: linked and shown, or the pairing sheet when its Mac does not know this phone.
    func open(_ host: HostBrowser.Host) {
        connectNotice = nil
        leftGames.remove(host.id)
        guard isPaired(host) else {
            pairingFor = host.macName ?? host.displayTitle
            pairState = .idle
            showPairing = true
            return
        }
        let s = session(for: host) ?? startSession(host)
        activate(s.id)
        enterController()
    }

    /// "192.168.1.20", "192.168.1.20:48620", "mac.local:48620" or "[fe80::1]:48620". False when it is not an address.
    @discardableResult
    func connect(address: String) -> Bool {
        guard let endpoint = Self.endpoint(from: address) else { return false }
        let text = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let id = "address:\(text)"
        connectNotice = nil
        if sessions.first(where: { $0.id == id }) == nil {
            let s = GameSession(id: id, endpoint: endpoint, title: text, macName: text, macID: nil, gameKey: text, mode: profiles.settings(text).mode)
            sessions.append(s)
            start(s)
        }
        activate(id)
        enterController()
        return true
    }

    /// The controller without a game: as the general settings have it, or as a game's profile does.
    func startOffline(_ scope: ProfileScope = .general) {
        endAllSessions()
        offline = true
        offlineGame = scope
        choosing = nil
        offlineLights = Self.defaultLights(0)
        hold(profiles.settings(scope).mode)
        enterController()
    }

    /// Back to the games: every game is let go, and none is joined by itself again until it closes and opens again.
    func leave() {
        for s in sessions { leftGames.insert(s.id) }
        endAllSessions()
        offline = false
        offlineGame = .general
        suspended = false
        clearInput()
        screen = .connect
        updateSteady()
        motion.stop()
        rumble.stop()
        UIApplication.shared.isIdleTimerDisabled = false
    }

    /// The next open game, in the order they were linked.
    func switchToNextGame() {
        guard sessions.count > 1, let i = sessions.firstIndex(where: { $0.id == activeID }) else { return }
        let next = sessions[(i + 1) % sessions.count]
        activate(next.id)
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        showNotice(String(localized: "Now playing \(next.title)"))
    }

    func switchTo(_ id: String) {
        guard id != activeID, sessions.contains(where: { $0.id == id }) else { return }
        activate(id)
    }

    // MARK: Pairing

    /// The six digits a Mac's Pair Phone… window shows: sent to every game on the network.
    func pair(code: String) {
        let digits = code.filter(\.isNumber)
        guard digits.count == 6 else { return }
        pairState = .working
        startPairing(.code(digits), fixed: [], macID: nil, waited: 0)
    }

    /// An nxpad://pair link (the Mac's QR code, scanned in the app or by the Camera). False when it is not one.
    @discardableResult
    func pair(url: URL) -> Bool {
        guard url.scheme?.lowercased() == "nxpad", url.host?.lowercased() == "pair",
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems else { return false }
        func item(_ name: String) -> String? { items.first { $0.name == name }?.value }
        guard let mac = item("m").flatMap({ UInt64($0, radix: 16) }), let token = item("k").flatMap(Self.unhex), token.count == 16 else { return false }
        var fixed: [PairAttempt.Target] = []
        if let a = item("a"), let p = item("p").flatMap(UInt16.init), let port = NWEndpoint.Port(rawValue: p) {
            fixed.append(PairAttempt.Target(endpoint: .hostPort(host: NWEndpoint.Host(a), port: port), host: mac))
        }
        pairingFor = item("n")
        pairState = .working
        showPairing = true
        startPairing(.token(token), fixed: fixed, macID: mac, waited: 0)
        return true
    }

    func cancelPairing() {
        attempt?.cancel()
        attempt = nil
        if pairState == .working { pairState = .idle }
    }

    func resetPairing() {
        cancelPairing()
        pairState = .idle
        pairingFor = nil
    }

    func forgetMac(_ id: UInt64) {
        store.forget(id)
        for s in sessions where s.macID == id { endSession(s.id, notice: nil) }
    }

    private func startPairing(_ secret: PairAttempt.Secret, fixed: [PairAttempt.Target], macID: UInt64?, waited: Int) {
        attempt?.cancel()
        var targets = fixed
        for h in browser.hosts {
            guard let mac = h.macID, macID == nil || mac == macID else { continue }
            targets.append(PairAttempt.Target(endpoint: h.endpoint, host: mac))
        }
        // A Mac that never paired a phone starts listening when its Pair Phone… window opens: its game may take a moment to show up
        if targets.isEmpty, waited < 4 {
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard let self, self.pairState == .working else { return }
                self.startPairing(secret, fixed: fixed, macID: macID, waited: waited + 1)
            }
            return
        }
        let a = PairAttempt(secret: secret, targets: targets, name: UIDevice.current.name) { [weak self] outcome in
            self?.pairingDone(outcome)
        }
        attempt = a
        a.start()
    }

    private func pairingDone(_ outcome: PairAttempt.Outcome) {
        attempt = nil
        switch outcome {
        case let .paired(host, macName, game, key):
            store.add(id: host, name: macName, key: key)
            pairState = .done(mac: macName, game: game)
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            for s in sessions where s.macID == host { s.link.setKey(key, hostID: host) }
            hostsChanged(browser.hosts)   // its games join now
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: 1_400_000_000)
                guard let self, case .done = self.pairState else { return }
                self.showPairing = false
                self.pairState = .idle
                self.pairingFor = nil
            }
        case .wrong(let renewed):
            UINotificationFeedbackGenerator().notificationOccurred(.error)
            pairState = .failed(renewed ? String(localized: "Wrong code. After too many tries the Mac shows a new one: type that one.")
                                        : String(localized: "Wrong code. Check the numbers on the Mac."))
        case .closed:
            pairState = .failed(String(localized: "No pairing window is open. In the game on your Mac, choose Controllers > Pair Phone…, then type the code it shows."))
        case .noAnswer:
            pairState = .failed(String(localized: "No Mac answered. Open a game on your Mac and its Controllers > Pair Phone… window, on the same Wi-Fi as this phone."))
        }
    }

    // MARK: While playing

    func update(_ newFrame: InputFrame) {
        touched = newFrame
        if !inHand, newFrame != InputFrame() {
            inHand = true
            updateSteady()
        }
        send()
    }

    /// What the fingers hold and the phone's own motion, to the screen and the game.
    private func send() {
        let out = mapper.map(touched.keys, time: ProcessInfo.processInfo.systemUptime)
        var new = InputFrame(keys: out.shown, leftStick: touched.leftStick, rightStick: touched.rightStick, touches: touched.touches, shifted: out.shifted,
                             locked: out.locked, arming: mapper.arming)
        var sent = new   // the screen draws the thumb's own tilt, the game gets what the stick's rule makes of it
        var pressed: Set<PadButton> = []
        for side in Side.allCases {
            guard let rule = sticks[side.id] else { continue }
            let (stick, buttons) = rule.apply(new[side], mode: mode)
            sent[side] = stick
            pressed.formUnion(buttons)
        }
        if let gyro, let tilt = tilt(gyro, held: out.held.union(pressed)) {
            let side = gyro.side(mode)
            new[side] = GyroMath.add(new[side], tilt)
            sent[side] = GyroMath.add(sent[side], tilt)
        }
        if new != frame { frame = new }
        motion.setShake(out.shake)
        motion.setWings(left: out.shown.contains(.wing(.left)), right: out.shown.contains(.wing(.right)))
        beat(while: screen == .controller && !suspended && (out.beats || (gyro != nil && !covered)))
        guard !offline, let active else { return }
        let buttons = out.buttons.union(pressed)
        if active.plays == .pair, let side = mode.side {
            active.link.push(PadSnapshot(asPair: buttons, stick: sent[side], mode: mode))
        } else {
            active.link.push(PadSnapshot(buttons: buttons, leftStick: sent.leftStick, rightStick: sent.rightStick, mode: mode))
        }
        active.link.push(touches: new.touches)
    }

    /// The tilt the phone gives a stick now; nil while it gives none. A wheel is straight when level, or where the phone is as the
    /// button it waits for goes down.
    private func tilt(_ gyro: GyroStick, held: Set<PadButton>) -> CGVector? {
        let button = gyro.hold.flatMap(PadButton.init(rawValue:))
        guard !covered, button.map(held.contains) ?? true else {
            gyroCenter = nil
            return nil
        }
        let now = motion.reading()
        let center = gyroCenter ?? (button == nil ? 0 : GyroMath.wheelAngle(gravity: now.gravity))
        gyroCenter = center
        return GyroMath.tilt(gyro, gravity: now.gravity, rate: now.rot, center: center)
    }

    /// The lock key: a key stays held without the finger, until it is tapped again or the lock key is.
    func toggleLock() {
        mapper.lock(settings.custom(mode).lock.map { .button($0) })
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        if mapper.arming { showNotice(String(localized: "Tap the button to lock")) }
        send()
    }

    /// The wings key: the phone flies, or is a controller again, until the game takes other controllers.
    func toggleFlying() {
        wantsFlying = !flying
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        updateFlying()
        if !flying { showNotice(String(localized: "The phone is a controller again")) }
    }

    /// By itself the phone flies while the game takes nothing but a pair, as it does in the air alone.
    private func updateFlying() {
        let can = settings.custom(mode).wings
        let on = can && (wantsFlying ?? (!offline && PadMode.pairOnly(active?.info?.styles ?? 0)))
        guard on != flying else { return }
        flying = on
        clearInput()
        motion.setFlying(on)
        if on { showNotice(String(localized: "Wings: turn the phone to steer, lean it to climb or dive, lift and drop it to flap")) }
    }

    private func beat(while on: Bool) {
        if !on {
            beatTask?.cancel()
            beatTask = nil
        } else if beatTask == nil {
            beatTask = Task { [weak self] in
                while true {
                    try? await Task.sleep(nanoseconds: 16_000_000)
                    guard !Task.isCancelled, let self else { return }
                    self.send()
                }
            }
        }
    }

    /// The menu or the layout editor opened over the controller, or closed.
    func setCovered(_ on: Bool) {
        covered = on
        updateSteady()
        if screen == .controller { send() }
    }

    private func updateSteady() {
        if screen != .controller || covered || suspended { inHand = false }
        let on = inHand || testingMotion
        if on != steady { steady = on }
    }

    /// A touch screen area for a game whose host takes none: say why it does nothing, once.
    private func checkTouch() {
        let none = settings.custom(mode).touchScreen && !offline && active?.takesTouch == false
        if none, !toldNoTouch { showNotice(String(localized: "This game's app was built before the touch screen area, and takes no touches from it")) }
        toldNoTouch = none
    }

    /// The player chose how to hold the phone: kept for this game, whatever the others have.
    func setMode(_ picked: PadMode) {
        let styles = offline ? 0 : active?.info?.styles ?? 0
        let both = picked.standsForPair(styles)
        let newMode = both && active?.mode == .pair ? picked.held(upright: true) : picked   // as a pair's are; sideways is a switch away
        let asksUpright = !offline && active?.info?.hold == .upright   // upright is the game's wish for now, not the player's
        profiles.setMode(asksUpright ? newMode.held(upright: false) : newMode, scope)
        guard let active, !offline else { return hold(newMode) }
        let asked = PadMode.following(newMode, styles: styles, hold: active.info?.hold ?? .unknown, oneHand: settings.oneHand)
        active.forced = asked == newMode ? nil : newMode
        setMode(newMode, of: active)
        if both { showNotice(String(localized: "The game takes a pair now: this Joy-Con plays as both")) }
    }

    private func setMode(_ newMode: PadMode, of s: GameSession) {
        guard newMode != s.mode else { return }
        s.mode = newMode
        s.plays = newMode.played(s.info?.styles ?? 0)
        if s.id == activeID { hold(newMode, plays: s.plays) }
        s.link.setSides(s.plays.sides)
    }

    /// The game takes other controllers, and gets another one from the phone held as it is: at once, as it may be asking for it.
    private func present(_ s: GameSession) {
        let new = s.mode.played(s.info?.styles ?? 0)
        guard new != s.plays else { return }
        s.plays = new
        if s.id == activeID, !offline {
            motion.setMode(new)
            rumble.setMode(new)
        }
        s.link.setSides(new.sides)
        if s.id == activeID, !offline { send() }   // what the fingers hold goes on: the link starts from nothing
    }

    /// The controller on the screen as `newMode`, its sensors and its buzz as what the game gets from it.
    private func hold(_ newMode: PadMode, plays: PadMode? = nil) {
        if newMode.upright != mode.upright { inHand = false }   // the picture turns with it first
        mode = newMode
        wantsFlying = nil
        clearInput()
        updateSteady()
        motion.setMode(plays ?? newMode)
        rumble.setMode(plays ?? newMode)
        applySettings()
    }

    private func clearInput() {
        mapper.release()
        touched = InputFrame()
        frame = InputFrame()
        gyroCenter = nil
        motion.setShake(false)
        motion.setWings(left: false, right: false)
    }

    /// The settings of the game on the screen changed, or another game is on it.
    func applySettings() {
        let s = settings
        mapper.configure(s.custom(mode), mode: mode)
        sticks = s.custom(mode).sticks
        if gyro != s.custom(mode).gyro {
            gyro = s.custom(mode).gyro
            gyroCenter = nil
        }
        rumble.configure(enabled: s.rumble, strength: s.rumbleStrength, tuning: s.tuning)
        updateFlying()
        updateMotion()
        checkTouch()
        if screen == .controller { send() }
    }

    func setOrientation(_ orientation: UIInterfaceOrientation) {
        motion.setOrientation(orientation)
    }

    func setTestingMotion(_ on: Bool) {
        testingMotion = on
        updateMotion()
        updateSteady()
    }

    /// Something to feel, with the settings of `scope`.
    func testRumble(_ sample: RumblePlayer.Sample, _ scope: ProfileScope) {
        let s = profiles.settings(scope)
        rumble.configure(enabled: true, strength: s.rumbleStrength, tuning: s.tuning)
        rumble.play(sample)
        sampleTask?.cancel()
        sampleTask = Task { [weak self] in   // then the game's own again, once the longest sample is over
            try? await Task.sleep(nanoseconds: 1_800_000_000)
            guard !Task.isCancelled else { return }
            self?.applySettings()
        }
    }

    var canRumble: Bool { rumble.supported }

    func scenePhaseChanged(_ phase: ScenePhase) {
        switch phase {
        case .background:
            if !suspended {
                suspended = true
                clearInput()   // nothing stays locked while the phone is away
                for s in sessions { s.link.suspend() }
                motion.stop()
                rumble.stop()
                updateSteady()
            }
            browser.stop()
        case .active:
            missing.removeAll()
            browser.start()
            guard suspended else { return }
            suspended = false
            for s in sessions { s.link.resume() }
            updateMotion()
            if screen == .controller { send() }
        default:
            break
        }
    }

    // MARK: Sessions

    private var autoJoin: Bool {
        UserDefaults.standard.object(forKey: SettingsKey.autoJoin) as? Bool ?? true
    }

    /// The games on the network changed: remember the paired Macs' games, let go of the games that closed, and join the
    /// paired ones that opened (showing the controller when the phone was waiting on the games screen).
    private func hostsChanged(_ hosts: [HostBrowser.Host]) {
        guard browser.isBrowsing else { return }   // the list of a stopped browser is empty: no game closed, and those left stay left
        let ids = Set(hosts.map(\.id))
        leftGames.formIntersection(ids)
        for h in hosts {
            if let mac = h.macID, store.mac(mac) != nil { store.saw(gameID: h.gameKey, title: h.displayTitle, on: mac, macName: h.macName) }
        }
        for s in sessions where !s.id.hasPrefix("address:") {
            if ids.contains(s.id) {
                // Gone and back: it opened again, perhaps on another port
                if missing.removeValue(forKey: s.id) != nil { s.link.reconnect() }
            } else if missing[s.id] == nil {
                missing[s.id] = Date()
            }
        }
        if !missing.isEmpty { dropMissingSoon() }
        guard autoJoin, !offline, !suspended else { return }
        let wasEmpty = sessions.isEmpty
        var joined: [GameSession] = []
        for h in hosts where isPaired(h) && session(for: h) == nil && !leftGames.contains(h.id) {
            joined.append(startSession(h))
        }
        guard let first = joined.first else { return }
        if wasEmpty {
            activate(first.id)
            if screen == .connect { connectNotice = nil; enterController() }
        } else if screen == .controller {
            showNotice(joined.count == 1 ? String(localized: "\(first.title) is open: ⇄ switches to it")
                                         : String(localized: "More games are open: ⇄ switches between them"))
        }
    }

    private func dropMissingSoon() {
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_200_000_000)
            self?.dropMissing()
        }
    }

    /// Games off the network for 2 s are let go, but for one that still answers: a phone can lose sight of a game's advertisement
    /// while the game is there. That one stays until it is silent too (its status, in `handle`).
    private func dropMissing() {
        guard !suspended else { return }
        let now = Date()
        for (id, since) in missing where now.timeIntervalSince(since) >= 2 {
            if sessions.contains(where: { $0.id == id && $0.status == .connected }) { continue }
            missing[id] = nil
            if let s = sessions.first(where: { $0.id == id }) { endSession(id, notice: String(localized: "\(s.title) closed")) }
        }
    }

    @discardableResult
    private func startSession(_ host: HostBrowser.Host) -> GameSession {
        let mode = profiles.settings(host.gameKey).mode   // the player's for this game, or its built-in profile's
        let s = GameSession(id: host.id, endpoint: host.endpoint, title: host.displayTitle, macName: host.macName ?? host.name,
                            macID: host.macID, gameKey: host.gameKey, mode: mode)
        sessions.append(s)
        if let mac = host.macID { store.saw(gameID: host.gameKey, title: host.displayTitle, on: mac, macName: host.macName) }
        start(s)
        return s
    }

    private func start(_ s: GameSession) {
        s.link.onEvent = { [weak self, weak s] event in
            guard let self, let s else { return }
            self.handle(event, from: s)
        }
        let rumble = self.rumble
        let shown = s.shown
        s.link.onRumble = { frame in
            if shown.withLock({ $0 }) { rumble.play(frame) }
        }
        var features: Wire.Features = []
        if motion.isAvailable { features.insert(.motion) }
        if rumble.supported { features.insert(.rumble) }
        let key = s.macID.flatMap { store.key(for: $0) }
        s.link.connect(to: s.endpoint, hostID: s.macID, key: key, sides: s.plays.sides, name: UIDevice.current.name, features: features, motion: nil)
    }

    /// The game the touches and the motion go to; the one shown before gets a released controller and keeps its player.
    private func activate(_ id: String) {
        guard let s = sessions.first(where: { $0.id == id }) else { return }
        if let old = active, old.id != id {
            old.link.push(PadSnapshot())
            old.link.push(touches: [])
            old.link.setMotion(nil)
            old.shown.withLock { $0 = false }
            rumble.play(.silent)
        }
        activeID = id
        offline = false
        offlineGame = .general
        s.shown.withLock { $0 = true }
        s.link.setMotion(motion)
        hold(s.mode, plays: s.plays)
        choosing = id.hasPrefix("address:") || !profiles.isNew(s.gameKey) ? nil : scope
    }

    /// The player picked a controller for a game, or closed the question: what it plays with now is the pick.
    func choose(_ use: ProfileUse?, for scope: ProfileScope) {
        if let key = scope.gameKey { profiles.setUse(use ?? profiles.use(key), scope) }
        refreshMode(scope)
    }

    /// The controller of a game changed: the phone is held as it says, when that game is on the screen.
    func refreshMode(_ scope: ProfileScope) {
        guard scope == self.scope else { return }
        if let active, !offline {
            setMode(wantedMode(active) ?? settings.mode, of: active)
        } else if mode != settings.mode {
            hold(settings.mode)
        }
        applySettings()
    }

    private func endSession(_ id: String, notice: String?) {
        guard let i = sessions.firstIndex(where: { $0.id == id }) else { return }
        let s = sessions.remove(at: i)
        missing[id] = nil
        s.shown.withLock { $0 = false }
        s.follow?.cancel()
        s.link.disconnect()
        guard id == activeID else { return }
        activeID = nil
        rumble.play(.silent)
        if let next = sessions.first {
            activate(next.id)
            if let notice { showNotice(notice) }
        } else if screen == .controller, !offline {
            connectNotice = notice
            screen = .connect
            updateSteady()
            motion.stop()
            rumble.stop()
            UIApplication.shared.isIdleTimerDisabled = false
        }
    }

    private func endAllSessions() {
        for s in sessions {
            s.shown.withLock { $0 = false }
            s.follow?.cancel()
            s.link.disconnect()
        }
        sessions.removeAll()
        activeID = nil
    }

    private func enterController() {
        screen = .controller
        UIApplication.shared.isIdleTimerDisabled = true
        updateMotion()
    }

    private func updateMotion() {
        // Only a game on the other end reads the phone's motion, the motion test, or a stick the phone moves.
        motion.setSending(settings.motion)
        let game = settings.motion && !offline && active != nil
        if !suspended, testingMotion || (screen == .controller && (game || gyro != nil)) {
            motion.start()
        } else {
            motion.stop()
        }
    }

    private func showNotice(_ text: String) {
        notice = text
        noticeTask?.cancel()
        noticeTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            guard !Task.isCancelled else { return }
            self?.notice = nil
        }
    }

    private func handle(_ event: LinkEvent, from s: GameSession) {
        switch event {
        case .status(let newStatus):
            s.status = newStatus
            if newStatus != .connected { s.latencyMs = nil }
            if newStatus == .lost || newStatus == .connecting { s.info = nil }
            if newStatus != .connected, missing[s.id] != nil {   // off the network, and silent now: 2 s to come back
                missing[s.id] = Date()
                dropMissingSoon()
            }
        case .welcome(let welcome):
            // 255: the game takes a controller at its first button press (Press a button to join)
            s.player = welcome.player < 8 ? welcome.player : nil
            s.lights = welcome.lights != 0 ? welcome.lights : (s.player.map { Self.defaultLights($0) } ?? 0)
            if !welcome.title.isEmpty { s.title = welcome.title }
            s.takesTouch = Wire.Features(rawValue: welcome.flags).contains(.touch)
            if s.id == activeID { checkTouch() }
        case .lights(let newLights):
            s.lights = newLights
        case .latency(let ms):
            s.latencyMs = ms
        case .game(let info):
            let other = s.info?.styles != info.styles
            if other || s.info?.hold != info.hold { s.forced = nil }
            s.info = info
            if other, s.id == activeID {
                wantsFlying = nil
                updateFlying()
            }
            present(s)
            followGame(s)
        case .needKey(let mac):
            if let key = store.key(for: mac) {
                s.macID = mac
                s.link.setKey(key, hostID: mac)
            } else {
                notPaired(s, mac: mac)
            }
        case .notPaired:
            // The Mac forgot this phone (Forget on the Mac, or its paired phones' file went): this phone forgets it too
            if let mac = s.macID { store.forget(mac) }
            notPaired(s, mac: s.macID)
        }
    }

    /// The game says which controllers it takes: hold the phone as one of them, as the player prefers when that is one. A
    /// moment later, as games change their mind a few times while a screen opens.
    private func followGame(_ s: GameSession) {
        s.follow?.cancel()
        s.follow = nil
        guard let mode = wantedMode(s), mode != s.mode else { return }
        s.follow = Task { [weak self, weak s] in
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard !Task.isCancelled, let self, let s, let mode = self.wantedMode(s), mode != s.mode else { return }
            self.setMode(mode, of: s)
            guard s.id == self.activeID else { return }
            switch mode {
            case .pair: if !self.flying { self.showNotice(String(localized: "The game takes a Joy-Con pair now")) }
            case .left: self.showNotice(String(localized: "The game takes one Joy-Con now: the left one, held sideways"))
            case .right: self.showNotice(String(localized: "The game takes one Joy-Con now: the right one, held sideways"))
            case .leftUp, .rightUp: self.showNotice(String(localized: "The game wants the Joy-Con upright: stand the phone up"))
            }
        }
    }

    private func wantedMode(_ s: GameSession) -> PadMode? {
        let settings = profiles.settings(s.gameKey)
        guard settings.follow, s.forced == nil, let info = s.info else { return nil }
        return PadMode.following(settings.mode, styles: info.styles, hold: info.hold, oneHand: settings.oneHand)
    }

    private func notPaired(_ s: GameSession, mac: UInt64?) {
        let name = s.macName
        endSession(s.id, notice: nil)
        for other in sessions where mac != nil && other.macID == mac { endSession(other.id, notice: nil) }
        pairingFor = name
        pairState = .failed(String(localized: "This Mac does not know this phone (any more). Pair it again with the code the Mac shows."))
        showPairing = true
    }

    // MARK: Helpers

    /// This app's version, as the download page has it.
    nonisolated static let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""

    /// The Switch's player light patterns, players 1 to 8.
    nonisolated static func defaultLights(_ player: Int) -> UInt8 {
        let patterns: [UInt8] = [0b0001, 0b0011, 0b0111, 0b1111, 0b1001, 0b0101, 0b1101, 0b0110]
        return patterns[min(max(player, 0), patterns.count - 1)]
    }

    nonisolated static func unhex(_ text: String) -> Data? {
        guard text.count % 2 == 0 else { return nil }
        var out = Data()
        var it = text.makeIterator()
        while let h = it.next(), let l = it.next() {
            guard let b = UInt8(String([h, l]), radix: 16) else { return nil }
            out.append(b)
        }
        return out
    }

    nonisolated static func endpoint(from address: String) -> NWEndpoint? {
        let text = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        var host = text
        var port = Wire.defaultPort
        if text.hasPrefix("["), let close = text.firstIndex(of: "]") {
            // [IPv6]:port
            host = String(text[text.index(after: text.startIndex)..<close])
            let rest = text[text.index(after: close)...]
            if !rest.isEmpty {
                guard rest.hasPrefix(":"), let p = UInt16(rest.dropFirst()) else { return nil }
                port = p
            }
        } else if text.filter({ $0 == ":" }).count == 1, let colon = text.firstIndex(of: ":") {
            // host:port (a bare IPv6 address has more colons and no port)
            host = String(text[..<colon])
            guard let p = UInt16(text[text.index(after: colon)...]) else { return nil }
            port = p
        }
        guard !host.isEmpty, !host.contains(" "), port != 0, let nwPort = NWEndpoint.Port(rawValue: port) else { return nil }
        return .hostPort(host: NWEndpoint.Host(host), port: nwPort)
    }
}
