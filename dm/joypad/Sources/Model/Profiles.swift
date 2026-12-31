import Foundation

// The controller's settings, one set for each game. The player picks one of three controllers for a game (ProfileUse): the
// default one, the game's built-in profile (dm/joypad/profiles/games.json, bundled by the iPhone and the Android app alike), or
// their own. Three layers, the first that says something wins: what the player changed for the game (kept on the phone), the
// built-in profile, and the general settings. Plain Foundation: tools/vectors.swift compiles it on a Mac, and the Android
// app's Profiles.kt is held to the same results.

/// How a drawn control differs from where the layout puts it. Offsets are design units (the layout's own, times the Size
/// setting on the screen), x to the right and y down.
struct ControlTweak: Codable, Equatable, Sendable {
    var dx = 0.0
    var dy = 0.0
    var scale = 1.0
    var hidden = false

    var isDefault: Bool { self == ControlTweak() }
}

extension ControlTweak {
    /// games.json says only what differs.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(dx: try c.decodeIfPresent(Double.self, forKey: .dx) ?? 0, dy: try c.decodeIfPresent(Double.self, forKey: .dy) ?? 0,
                  scale: try c.decodeIfPresent(Double.self, forKey: .scale) ?? 1, hidden: try c.decodeIfPresent(Bool.self, forKey: .hidden) ?? false)
    }
}

/// How a key differs from the Joy-Con's.
struct ButtonTweak: Codable, Equatable, Sendable {
    /// The button the game gets instead of the key's own (a PadButton's name).
    var sends: String?
    /// A short name under the key: what it does in this game.
    var label: String?
    /// It locks by itself: a tap holds the key, the next one lets it go.
    var latch: Bool?
    /// Held, it presses and lets go ten times a second.
    var turbo: Bool?
    /// The buttons it presses besides its own (PadButtons' names).
    var also: [String]?
    /// Held, it gives the other keys their second function, and sends no button of its own.
    var shift: Bool?
    /// What it does while a shift key is held: a PadButton's name, or `SecondFunction.nothing`; nil for the same as ever.
    var second: String?

    var isDefault: Bool { self == ButtonTweak() }
}

enum SecondFunction {
    static let nothing = "none"
}

/// A key a real Joy-Con does not have: a second place for a button, one that stays held, or a shake.
struct ExtraKey: Codable, Equatable, Identifiable, Sendable {
    var id: String
    /// The button it presses; nil for a shake.
    var sends: String?
    var shake: Bool?
    var label: String?
    var latch: Bool?
    var turbo: Bool?
    var also: [String]?
    var shift: Bool?
    var second: String?
    /// Where it sits: design units in from that side's edge of the controls, and up from the bottom.
    var side: String
    var x: Double
    var up: Double
}

/// A stick the phone itself moves, on top of the thumb: turned like a steering wheel, or swept like an aim.
struct GyroStick: Codable, Equatable, Sendable {
    enum Style: String, Codable, Sendable {
        case wheel
        case aim
    }

    var style = Style.wheel
    /// A pair's right stick; a Joy-Con on its own has one.
    var right = false
    /// 0.5 to 3.
    var sensitivity = 1.0
    var flipX = false
    var flipY = false
    /// Only while this button is held (a PadButton's name).
    var hold: String?

    func side(_ mode: PadMode) -> Side { mode.side ?? (right ? .right : .left) }
}

/// What a stick does besides tilting. Directions are the picture's: up is away from the player, however the phone is held.
struct StickRule: Codable, Equatable, Sendable {
    enum Axis: String, Codable, Sendable {
        case x
        case y
    }

    /// The only way the game sees it go: side to side (x) or up and down (y); nil for every way.
    var axis: Axis?
    /// A button (a PadButton's name) held while it is tilted that way; the game does not see the stick go that way then.
    var up: String?
    var down: String?
    var left: String?
    var right: String?
    /// A button held while it is tilted all the way, whichever way that is.
    var full: String?
    /// One direction at a time, the one it leans to most.
    var four = false
    /// How far it has to go for a direction's button, 0.2 to 0.9 of its way.
    var reach = 0.45
    /// It keeps its tilt when the thumb lifts, until a tap lets it go.
    var keep = false

    var isDefault: Bool { self == StickRule() }

    var pressesDirections: Bool { up != nil || down != nil || left != nil || right != nil }

    /// The buttons a stick stands in for, as they lie on the controller: north, east, south, west.
    static func buttons(_ side: Side, _ mode: PadMode) -> [PadButton] {
        switch mode {
        case .left: return [.right, .down, .left, .up]
        case .right: return [.y, .x, .a, .b]
        case .pair, .leftUp, .rightUp: return side == .left ? [.up, .right, .down, .left] : [.x, .a, .b, .y]
        }
    }
}

/// An area that steers a stick from wherever a finger lands on it, for looking around.
struct CameraArea: Codable, Equatable, Sendable {
    /// A pair's left stick; a Joy-Con on its own has one.
    var left = false
    /// 0.5 to 3.
    var sensitivity = 1.0
    var flipX = false
    var flipY = false

    func side(_ mode: PadMode) -> Side { mode.side ?? (left ? .left : .right) }

    /// How far a finger goes for a full tilt is 80 % of this, in points, as with a stick's ring.
    var ring: Double { 90 / min(max(sensitivity, 0.5), 3) }
}

struct RumbleTuning: Codable, Equatable, Sendable {
    /// How much of a buzz that goes on is left once it has gone on for a moment (an engine), 0 to 1.
    var steady = 1.0
    /// How hard sudden rises tap (bumps, hits), 0 to 1.
    var hits = 1.0
}

/// Which controller a game is played with.
enum ProfileUse: String, Codable, CaseIterable, Identifiable, Sendable {
    /// The plain one, as the general settings have it.
    case standard = "default"
    /// The one NX Pad comes with for the game.
    case game
    /// The player's own.
    case custom

    var id: String { rawValue }
}

/// A game's built-in profile, from games.json.
struct BuiltInProfile: Codable, Identifiable, Sendable {
    var id: String
    var title: String
    /// Players on one console.
    var players: Int?
    var mode: PadMode?
    var tip: String?
    var rumble: RumbleTuning?
    /// Mode, then button, then what it does.
    var labels: [String: [String: String]]?
    var extras: [String: [ExtraKey]]?
    /// Mode, then control, then where it goes and how big it is.
    var layout: [String: [String: ControlTweak]]?
    /// Mode, then the button the lock key holds.
    var lock: [String: String]?
    /// Part of the game is flown with a Joy-Con in each hand, the arms out as wings: a pair gets the key for it (Wings).
    var wings: Bool?
    /// What the game plays with a pair is played with one hand too: a Joy-Con on its own stays when the game takes only pairs.
    var oneHand: Bool?

    private struct File: Codable {
        var format: Int
        /// Language, then a tip or a name in English, then what it is there.
        var words: [String: [String: String]]?
        var games: [BuiltInProfile]
    }

    /// `language` is the phone's ("es"): the tips and the names of the keys in it, where the file has them.
    static func load(_ data: Data, language: String = "en") -> [BuiltInProfile] {
        guard let file = try? JSONDecoder().decode(File.self, from: data), file.format == 1 else { return [] }
        guard let words = file.words?[language] else { return file.games }
        func said(_ text: String) -> String { words[text] ?? text }
        return file.games.map { game in
            var g = game
            g.tip = g.tip.map(said)
            g.labels = g.labels?.mapValues { $0.mapValues(said) }
            g.extras = g.extras?.mapValues { $0.map { key in
                var k = key
                k.label = k.label.map(said)
                return k
            } }
            return g
        }
    }

    static let all: [BuiltInProfile] = Bundle.main.url(forResource: "games", withExtension: "json")
        .flatMap { try? Data(contentsOf: $0) }.map { load($0, language: Bundle.main.preferredLocalizations.first ?? "en") } ?? []

    /// `key` is what the phone remembers a game by: its title ID, or its name when it advertises none.
    static func named(_ key: String, in list: [BuiltInProfile] = all) -> BuiltInProfile? {
        list.first { $0.id.caseInsensitiveCompare(key) == .orderedSame || $0.title == key }
    }
}

/// What the player chose and changed for one game; nil or empty where nothing was.
struct GameProfile: Codable, Equatable, Sendable {
    var title: String?
    /// The controller the player picked; nil until they do (`ProfileUse.of`).
    var use: ProfileUse?
    /// The player's own controller starts from the default one, not from the game's built-in profile.
    var plain: Bool?
    var mode: PadMode?
    var follow: Bool?
    var theme: String?
    var scale: Double?
    var deadzone: Double?
    var floatingSticks: Bool?
    var pressHaptics: Bool?
    var motion: Bool?
    var rumble: Bool?
    var rumbleStrength: Double?
    var steady: Double?
    var hits: Double?
    /// Mode, then control, then its tweak.
    var layout: [String: [String: ControlTweak]] = [:]
    /// Mode, then button, then its tweak.
    var buttons: [String: [String: ButtonTweak]] = [:]
    /// Mode, then all of its extra keys (they replace the built-in ones).
    var extras: [String: [ExtraKey]] = [:]
    /// Mode, then whether the controller has the Switch's touch screen on it.
    var touchScreen: [String: Bool] = [:]
    /// Mode, then the stick the phone moves.
    var gyro: [String: GyroStick] = [:]
    /// Mode, then stick (left, right), then its rule.
    var sticks: [String: [String: StickRule]] = [:]
    /// Mode, then the area that steers a stick.
    var camera: [String: CameraArea] = [:]
    /// Mode, then the button the lock key holds; empty for the one the player presses.
    var lock: [String: String] = [:]

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        use = try c.decodeIfPresent(String.self, forKey: .use).flatMap(ProfileUse.init(rawValue:))
        plain = try c.decodeIfPresent(Bool.self, forKey: .plain)
        mode = try c.decodeIfPresent(String.self, forKey: .mode).flatMap(PadMode.init(rawValue:))
        follow = try c.decodeIfPresent(Bool.self, forKey: .follow)
        theme = try c.decodeIfPresent(String.self, forKey: .theme)
        scale = try c.decodeIfPresent(Double.self, forKey: .scale)
        deadzone = try c.decodeIfPresent(Double.self, forKey: .deadzone)
        floatingSticks = try c.decodeIfPresent(Bool.self, forKey: .floatingSticks)
        pressHaptics = try c.decodeIfPresent(Bool.self, forKey: .pressHaptics)
        motion = try c.decodeIfPresent(Bool.self, forKey: .motion)
        rumble = try c.decodeIfPresent(Bool.self, forKey: .rumble)
        rumbleStrength = try c.decodeIfPresent(Double.self, forKey: .rumbleStrength)
        steady = try c.decodeIfPresent(Double.self, forKey: .steady)
        hits = try c.decodeIfPresent(Double.self, forKey: .hits)
        layout = try c.decodeIfPresent([String: [String: ControlTweak]].self, forKey: .layout) ?? [:]
        buttons = try c.decodeIfPresent([String: [String: ButtonTweak]].self, forKey: .buttons) ?? [:]
        extras = try c.decodeIfPresent([String: [ExtraKey]].self, forKey: .extras) ?? [:]
        touchScreen = try c.decodeIfPresent([String: Bool].self, forKey: .touchScreen) ?? [:]
        gyro = try c.decodeIfPresent([String: GyroStick].self, forKey: .gyro) ?? [:]
        sticks = try c.decodeIfPresent([String: [String: StickRule]].self, forKey: .sticks) ?? [:]
        camera = try c.decodeIfPresent([String: CameraArea].self, forKey: .camera) ?? [:]
        lock = try c.decodeIfPresent([String: String].self, forKey: .lock) ?? [:]
    }

    /// Whether the player chose or changed anything (the title alone is no change).
    var isDefault: Bool {
        var p = self
        p.title = nil
        return p == GameProfile()
    }

    /// The player's own controller alone: without which one is picked and how the phone is held, which are the game's whatever
    /// the controller.
    var own: GameProfile {
        var p = self
        p.title = nil
        p.use = nil
        p.plain = nil
        p.mode = nil
        p.follow = nil
        return p
    }

    /// Without the keys NX Pad once brought and no longer does, which a controller changed then still has: Auto, that held Go in
    /// Mario Kart, where the lock key is now.
    var upToDate: GameProfile {
        let retired = ["auto"]
        var p = self
        for (mode, keys) in extras where keys.contains(where: { retired.contains($0.id) }) {
            let left = keys.filter { !retired.contains($0.id) }
            p.extras[mode] = left.isEmpty ? nil : left
        }
        for (mode, tweaks) in layout where retired.contains(where: { tweaks["extra.\($0)"] != nil }) {
            let left = tweaks.filter { !retired.map { "extra.\($0)" }.contains($0.key) }
            p.layout[mode] = left.isEmpty ? nil : left
        }
        return p
    }

    /// The player has a controller of their own for the game.
    var hasOwn: Bool { use == .custom || own != GameProfile() }
}

extension ProfileUse {
    /// The controller a game is played with: the player's pick; without one, theirs if they changed something (before there was
    /// a pick), else the game's own, else the default one.
    static func of(_ player: GameProfile?, _ builtIn: BuiltInProfile?) -> ProfileUse {
        if let use = player?.use, use != .game || builtIn != nil { return use }
        if player?.hasOwn == true { return .custom }
        return builtIn == nil ? .standard : .game
    }
}

/// The settings a controller plays with: nothing left open.
struct PadSettings: Equatable, Sendable {
    var mode = PadMode.pair
    /// Change how the phone is held when the game takes other Joy-Cons.
    var follow = true
    var theme = "wii"
    var scale = 1.0
    var deadzone = 0.12
    var floatingSticks = false
    var pressHaptics = true
    var motion = true
    var rumble = true
    var rumbleStrength = 1.0
    var tuning = RumbleTuning()
    /// By mode.
    var custom: [PadMode: PadCustom] = [:]
    /// A Joy-Con on its own stays when the game takes only pairs (BuiltInProfile.oneHand).
    var oneHand = false

    func custom(_ mode: PadMode) -> PadCustom { custom[mode] ?? PadCustom() }

    static func resolve(general: PadSettings, builtIn known: BuiltInProfile?, player chosen: GameProfile?) -> PadSettings {
        let use = ProfileUse.of(chosen, known)
        let builtIn = use == .standard || (use == .custom && chosen?.plain == true) ? nil : known
        let player = use == .custom ? chosen : nil
        var s = general
        s.mode = chosen?.mode ?? builtIn?.mode ?? general.mode
        s.follow = chosen?.follow ?? general.follow
        s.oneHand = known?.oneHand == true   // the game's, whichever controller it is played with
        s.theme = player?.theme ?? general.theme
        s.scale = player?.scale ?? general.scale
        s.deadzone = player?.deadzone ?? general.deadzone
        s.floatingSticks = player?.floatingSticks ?? general.floatingSticks
        s.pressHaptics = player?.pressHaptics ?? general.pressHaptics
        s.motion = player?.motion ?? general.motion
        s.rumble = player?.rumble ?? general.rumble
        s.rumbleStrength = player?.rumbleStrength ?? general.rumbleStrength
        s.tuning.steady = player?.steady ?? builtIn?.rumble?.steady ?? general.tuning.steady
        s.tuning.hits = player?.hits ?? builtIn?.rumble?.hits ?? general.tuning.hits
        for mode in PadMode.allCases {
            let m = mode.rawValue
            var c = PadCustom()
            c.layout = (builtIn?.layout?[m] ?? [:]).merging(player?.layout[m] ?? [:]) { $1 }
            c.extras = player?.extras[m] ?? builtIn?.extras?[m] ?? []
            c.touchScreen = player?.touchScreen[m] ?? false
            c.gyro = player?.gyro[m]
            c.sticks = player?.sticks[m] ?? [:]
            c.camera = player?.camera[m]
            c.wings = mode == .pair && known?.wings == true   // the game's need, whichever controller it is played with
            c.lock = (player?.lock[m] ?? builtIn?.lock?[m]).flatMap(PadButton.init(rawValue:)).flatMap { mode.has($0) ? $0 : nil }
            for (button, label) in builtIn?.labels?[m] ?? [:] { c.buttons[button] = ButtonTweak(label: label) }
            for (button, tweak) in player?.buttons[m] ?? [:] {
                var t = c.buttons[button] ?? ButtonTweak()
                // A key that sends another button does what that button does, unless the player named it
                if let sends = tweak.sends { t.sends = sends; t.label = builtIn?.labels?[m]?[sends] }
                if let label = tweak.label { t.label = label }
                if let latch = tweak.latch { t.latch = latch }
                if let turbo = tweak.turbo { t.turbo = turbo }
                if let also = tweak.also { t.also = also }
                if let shift = tweak.shift { t.shift = shift }
                if let second = tweak.second { t.second = second }
                c.buttons[button] = t
            }
            s.custom[mode] = c
        }
        return s
    }
}

/// One mode's changes to the controller, resolved.
struct PadCustom: Equatable, Sendable {
    var layout: [String: ControlTweak] = [:]
    var buttons: [String: ButtonTweak] = [:]
    var extras: [ExtraKey] = []
    var touchScreen = false
    var gyro: GyroStick?
    /// By stick (left, right).
    var sticks: [String: StickRule] = [:]
    var camera: CameraArea?
    /// The button the lock key holds; nil for the one the player presses.
    var lock: PadButton?
    /// It has the key that makes the phone a pair of wings.
    var wings = false
}

extension PadMode {
    /// Which controllers a game takes, as nn::hid::NpadStyleTag bits: 0 Pro Controller, 1 Handheld, 2 a Joy-Con pair, 3 a
    /// left Joy-Con alone, 4 a right one alone. The host gives a pair as either of the first and the third.
    func fits(_ styles: UInt32) -> Bool {
        switch side {
        case nil: return styles & 0b00101 != 0
        case .left?: return styles & 0b01000 != 0
        case .right?: return styles & 0b10000 != 0
        }
    }

    /// A game that takes a pair and nothing smaller or bigger now: one with `wings` is flying.
    static func pairOnly(_ styles: UInt32) -> Bool { styles & 0b00100 != 0 && styles & 0b11001 == 0 }

    /// One Joy-Con in a game that takes a pair and none on its own: the phone is both halves then (PadSnapshot's `asPair`).
    /// Half a pair is no controller to such a game, which asks for the other half without end.
    func standsForPair(_ styles: UInt32) -> Bool { side != nil && styles != 0 && !fits(styles) && PadMode.pair.fits(styles) }

    /// What a game that takes `styles` gets from the phone held as this.
    func played(_ styles: UInt32) -> PadMode { standsForPair(styles) ? .pair : self }

    /// How to hold the phone for a game that takes `styles` now (0: not known) and wants a Joy-Con on its own held as `hold`
    /// says: as preferred while that fits. `oneHand`: the game's pair is played with one hand too (BuiltInProfile.oneHand), so
    /// the preferred Joy-Con stays and stands for it, upright as a pair's are.
    static func following(_ preferred: PadMode, styles: UInt32, hold: GameInfo.Hold, oneHand: Bool = false) -> PadMode {
        if oneHand, preferred.standsForPair(styles) { return preferred.held(upright: true) }
        let fits = styles == 0 || preferred.fits(styles) ? preferred : [PadMode.pair, .right, .left].first { $0.fits(styles) } ?? preferred
        return hold == .unknown ? fits : fits.held(upright: hold == .upright)
    }
}
