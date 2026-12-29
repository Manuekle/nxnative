import Foundation
import Observation

/// Which settings a screen shows and changes: the general ones, or one game's.
enum ProfileScope: Hashable, Identifiable, Sendable {
    case general
    /// The game's key (PairStore.Game.id) and its name.
    case game(String, String)

    var id: String { gameKey ?? "" }

    var gameKey: String? {
        if case .game(let key, _) = self { return key }
        return nil
    }
}

/// The settings on this phone: the general ones, and each game's own on top of its built-in profile (Profiles.swift).
@MainActor
@Observable
final class ProfileStore {
    private(set) var general: PadSettings
    private(set) var games: [String: GameProfile]

    private static let gamesKey = "gameProfiles"
    private let defaults = UserDefaults.standard

    init() {
        let d = UserDefaults.standard
        var g = PadSettings()
        g.mode = d.string(forKey: SettingsKey.mode).flatMap(PadMode.init(rawValue:)) ?? g.mode
        g.follow = d.object(forKey: SettingsKey.follow) as? Bool ?? g.follow
        g.theme = d.string(forKey: SettingsKey.theme) ?? PadTheme.defaultID
        g.scale = d.object(forKey: SettingsKey.controlScale) as? Double ?? g.scale
        g.deadzone = d.object(forKey: SettingsKey.deadzone) as? Double ?? g.deadzone
        g.floatingSticks = d.object(forKey: SettingsKey.floatingSticks) as? Bool ?? g.floatingSticks
        g.pressHaptics = d.object(forKey: SettingsKey.pressHaptics) as? Bool ?? g.pressHaptics
        g.motion = d.object(forKey: SettingsKey.motion) as? Bool ?? g.motion
        g.rumble = d.object(forKey: SettingsKey.rumble) as? Bool ?? g.rumble
        g.rumbleStrength = d.object(forKey: SettingsKey.rumbleStrength) as? Double ?? g.rumbleStrength
        g.tuning.steady = d.object(forKey: SettingsKey.steady) as? Double ?? g.tuning.steady
        g.tuning.hits = d.object(forKey: SettingsKey.hits) as? Double ?? g.tuning.hits
        general = g
        games = d.data(forKey: Self.gamesKey).flatMap { try? JSONDecoder().decode([String: GameProfile].self, from: $0) }?.mapValues(\.upToDate) ?? [:]
    }

    func settings(_ key: String?) -> PadSettings {
        guard let key else { return general }
        return PadSettings.resolve(general: general, builtIn: BuiltInProfile.named(key), player: games[key])
    }

    func settings(_ scope: ProfileScope) -> PadSettings { settings(scope.gameKey) }

    /// The controller the game is played with.
    func use(_ key: String) -> ProfileUse { ProfileUse.of(games[key], BuiltInProfile.named(key)) }

    /// The player has a controller of their own for the game, whichever they play with.
    func hasOwn(_ key: String) -> Bool { games[key]?.hasOwn ?? false }

    /// The player never picked a controller for the game, nor changed anything for it.
    func isNew(_ key: String) -> Bool { games[key].map { $0.use == nil && !$0.hasOwn } ?? true }

    /// What the player's own controller starts from: nil for the default one.
    private func base(_ key: String) -> BuiltInProfile? { games[key]?.plain == true ? nil : BuiltInProfile.named(key) }

    /// Another controller for the game; the player's own is kept as it is.
    func setUse(_ use: ProfileUse, _ scope: ProfileScope) {
        set(scope, general: { _ in }, game: { $0.use = use })
    }

    /// The player's own controller, made anew from another (`from`): what theirs had is gone.
    func startOwn(from: ProfileUse, _ scope: ProfileScope) {
        set(scope, general: { _ in }) { p in
            var new = GameProfile()
            new.title = p.title
            new.mode = p.mode
            new.follow = p.follow
            new.use = .custom
            new.plain = from == .standard ? true : nil
            p = new
        }
    }

    /// Without a controller of the player's own: the game's built-in one again, or the default one.
    func deleteOwn(_ scope: ProfileScope) {
        set(scope, general: { _ in }) { p in
            var new = GameProfile()
            new.title = p.title
            new.mode = p.mode
            new.follow = p.follow
            p = new
            p.use = ProfileUse.of(nil, scope.gameKey.flatMap { BuiltInProfile.named($0) })
        }
    }

    /// A change of one setting: the general one, or the game's own.
    func set(_ scope: ProfileScope, general change: (inout PadSettings) -> Void, game gameChange: (inout GameProfile) -> Void) {
        switch scope {
        case .general:
            change(&general)
            saveGeneral()
        case let .game(key, title):
            var p = games[key] ?? GameProfile()
            let before = p.own
            gameChange(&p)
            if p.own != before, p.own != GameProfile() { p.use = .custom }   // a change is one to the player's own controller
            if !title.isEmpty { p.title = title }
            games[key] = p.isDefault ? nil : p
            saveGames()
        }
    }

    func setMode(_ mode: PadMode, _ scope: ProfileScope) {
        set(scope, general: { $0.mode = mode }, game: { $0.mode = mode })
    }

    // MARK: The layout editor and the keys (a game's; the general settings have none)

    func setTweak(_ key: String, title: String, mode: PadMode, control: String, _ tweak: ControlTweak) {
        set(.game(key, title), general: { _ in }) { p in
            var m = p.layout[mode.rawValue] ?? [:]
            m[control] = tweak == base(key)?.layout?[mode.rawValue]?[control] ?? ControlTweak() ? nil : tweak
            p.layout[mode.rawValue] = m.isEmpty ? nil : m
        }
    }

    func setButton(_ key: String, title: String, mode: PadMode, button: PadButton, _ tweak: ButtonTweak) {
        set(.game(key, title), general: { _ in }) { p in
            var m = p.buttons[mode.rawValue] ?? [:]
            m[button.rawValue] = tweak.isDefault ? nil : tweak
            p.buttons[mode.rawValue] = m.isEmpty ? nil : m
        }
    }

    func setExtras(_ key: String, title: String, mode: PadMode, _ extras: [ExtraKey]) {
        set(.game(key, title), general: { _ in }) { p in
            p.extras[mode.rawValue] = extras == (base(key)?.extras?[mode.rawValue] ?? []) ? nil : extras
        }
    }

    func setTouchScreen(_ key: String, title: String, mode: PadMode, _ on: Bool) {
        set(.game(key, title), general: { _ in }) { p in p.touchScreen[mode.rawValue] = on ? true : nil }
    }

    func setGyro(_ key: String, title: String, mode: PadMode, _ gyro: GyroStick?) {
        set(.game(key, title), general: { _ in }) { p in p.gyro[mode.rawValue] = gyro }
    }

    func setStick(_ key: String, title: String, mode: PadMode, side: Side, _ rule: StickRule) {
        set(.game(key, title), general: { _ in }) { p in
            var m = p.sticks[mode.rawValue] ?? [:]
            m[side.id] = rule.isDefault ? nil : rule
            p.sticks[mode.rawValue] = m.isEmpty ? nil : m
        }
    }

    func setCamera(_ key: String, title: String, mode: PadMode, _ camera: CameraArea?) {
        set(.game(key, title), general: { _ in }) { p in p.camera[mode.rawValue] = camera }
    }

    /// The button the lock key holds; nil for the one the player presses.
    func setLock(_ key: String, title: String, mode: PadMode, _ button: PadButton?) {
        set(.game(key, title), general: { _ in }) { p in
            let name = button?.rawValue ?? ""
            p.lock[mode.rawValue] = name == base(key)?.lock?[mode.rawValue] ?? "" ? nil : name
        }
    }

    func resetLayout(_ key: String, mode: PadMode) {
        set(.game(key, games[key]?.title ?? ""), general: { _ in }) { p in
            p.layout[mode.rawValue] = nil
            p.buttons[mode.rawValue] = nil
            p.extras[mode.rawValue] = nil
            p.touchScreen[mode.rawValue] = nil
            p.gyro[mode.rawValue] = nil
            p.sticks[mode.rawValue] = nil
            p.camera[mode.rawValue] = nil
            p.lock[mode.rawValue] = nil
        }
    }

    private func saveGeneral() {
        let g = general
        defaults.set(g.mode.rawValue, forKey: SettingsKey.mode)
        defaults.set(g.follow, forKey: SettingsKey.follow)
        defaults.set(g.theme, forKey: SettingsKey.theme)
        defaults.set(g.scale, forKey: SettingsKey.controlScale)
        defaults.set(g.deadzone, forKey: SettingsKey.deadzone)
        defaults.set(g.floatingSticks, forKey: SettingsKey.floatingSticks)
        defaults.set(g.pressHaptics, forKey: SettingsKey.pressHaptics)
        defaults.set(g.motion, forKey: SettingsKey.motion)
        defaults.set(g.rumble, forKey: SettingsKey.rumble)
        defaults.set(g.rumbleStrength, forKey: SettingsKey.rumbleStrength)
        defaults.set(g.tuning.steady, forKey: SettingsKey.steady)
        defaults.set(g.tuning.hits, forKey: SettingsKey.hits)
    }

    private func saveGames() {
        if let data = try? JSONEncoder().encode(games) { defaults.set(data, forKey: Self.gamesKey) }
    }
}
