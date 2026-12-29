import SwiftUI

/// The settings a controller plays with, for every game (`.general`) or for one: colours, size, sticks, vibration, motion.
struct ControllerSections: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope

    private func value<T>(_ general: WritableKeyPath<PadSettings, T>, _ game: WritableKeyPath<GameProfile, T?>) -> Binding<T> {
        Binding(get: { model.profiles.settings(scope)[keyPath: general] },
                set: { new in model.profiles.set(scope, general: { $0[keyPath: general] = new }, game: { $0[keyPath: game] = new }) })
    }

    var body: some View {
        let settings = model.profiles.settings(scope)
        Section {
            ForEach(PadTheme.all) { theme in
                Button {
                    value(\.theme, \.theme).wrappedValue = theme.id
                } label: {
                    HStack(spacing: 12) {
                        ThemeSwatch(theme: theme)
                        Text(theme.name)
                            .font(AppFont.wii(15))
                            .foregroundStyle(Wii.textStrong)
                        Spacer()
                        if settings.theme == theme.id {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(Wii.blue)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        } header: {
            WiiSectionHeader("Colors")
        }
        .listRowBackground(Color.white)

        Section {
            PercentSlider("Size", value: value(\.scale, \.scale), in: 0.8...1.25, step: 0.05)
        } header: {
            WiiSectionHeader("Controller")
        } footer: {
            Text("Smaller if your thumbs do not reach every control, larger for bigger hands. The controls stay at the lower corners, where the thumbs rest.")
                .foregroundStyle(Wii.muted)
        }
        .listRowBackground(Color.white)

        Section {
            PercentSlider("Dead zone", value: value(\.deadzone, \.deadzone), in: 0...0.4, step: 0.01)
            Toggle(isOn: value(\.floatingSticks, \.floatingSticks)) { WiiRowLabel("Floating sticks") }
        } header: {
            WiiSectionHeader("Sticks")
        } footer: {
            Text("A floating stick starts where your thumb lands. Tap a stick to click it; tap it, then touch it again and hold to keep it clicked.")
                .foregroundStyle(Wii.muted)
        }
        .listRowBackground(Color.white)

        Section {
            Toggle(isOn: value(\.pressHaptics, \.pressHaptics)) { WiiRowLabel("Vibrate on press") }
            Toggle(isOn: value(\.rumble, \.rumble)) { WiiRowLabel("Game rumble") }
            if settings.rumble {
                PercentSlider("Rumble strength", value: value(\.rumbleStrength, \.rumbleStrength), in: 0.1...1, step: 0.05)
                PercentSlider("Steady buzz", value: value(\.tuning.steady, \.steady), in: 0...1, step: 0.05)
                PercentSlider("Hits", value: value(\.tuning.hits, \.hits), in: 0...1, step: 0.05)
                RumbleSamples(scope: scope)
            }
        } header: {
            WiiSectionHeader("Vibration")
        } footer: {
            Text("Steady buzz is how much of a long buzz stays, such as an engine's. Hits are taps on sudden bumps and crashes.")
                .foregroundStyle(Wii.muted)
        }
        .listRowBackground(Color.white)

        Section {
            Toggle(isOn: value(\.motion, \.motion)) { WiiRowLabel("Send the phone's gyro") }
            NavigationLink {
                MotionTestView(scope: scope)
            } label: {
                WiiRowLabel("Test motion and vibration")
            }
        } header: {
            WiiSectionHeader("Motion")
        } footer: {
            Text("The game reads the phone's movement as the Joy-Cons' motion sensors: aiming, tilting, shaking.")
                .foregroundStyle(Wii.muted)
        }
        .listRowBackground(Color.white)
    }
}

struct PercentSlider: View {
    let title: LocalizedStringKey
    @Binding var value: Double
    let range: ClosedRange<Double>
    let step: Double

    init(_ title: LocalizedStringKey, value: Binding<Double>, in range: ClosedRange<Double>, step: Double) {
        self.title = title
        _value = value
        self.range = range
        self.step = step
    }

    var body: some View {
        VStack(spacing: 2) {
            LabeledContent {
                Text(value, format: .percent.precision(.fractionLength(0)))
                    .monospacedDigit()
                    .foregroundStyle(Wii.blueText)
            } label: {
                WiiRowLabel(title)
            }
            Slider(value: $value, in: range, step: step) { Text(title) }
        }
    }
}

/// Four buzzes to feel the vibration settings with.
struct RumbleSamples: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope

    var body: some View {
        HStack(spacing: 8) {
            ForEach(RumblePlayer.Sample.allCases) { sample in
                Button(title(sample)) { model.testRumble(sample, scope) }
                    .buttonStyle(WiiButtonStyle(compact: true))
            }
        }
        .minimumScaleFactor(0.7)
        .frame(maxWidth: .infinity)
        .disabled(!model.canRumble)
    }

    private func title(_ sample: RumblePlayer.Sample) -> LocalizedStringKey {
        switch sample {
        case .engine: return "Engine"
        case .bump: return "Bumps"
        case .blast: return "Blast"
        case .coin: return "Coin"
        }
    }
}

/// The games the phone knows: the ones it has seen, and the ones it comes with a profile for.
struct ProfileListView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            Section {
                ForEach(games, id: \.id) { game in
                    NavigationLink {
                        GameProfileView(scope: game)
                    } label: {
                        if case let .game(key, title) = game {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(title).font(AppFont.wii(15)).foregroundStyle(Wii.textStrong)
                                Text(detail(key)).font(.system(size: 12)).foregroundStyle(Wii.muted)
                            }
                        }
                    }
                }
            } footer: {
                Text("A game that is not here gets its own profile the first time the phone sees it open.")
                    .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)
        }
        .wiiForm()
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text("Game profiles").font(AppFont.wii(17)).foregroundStyle(Wii.textStrong)
            }
        }
    }

    private var games: [ProfileScope] {
        var titles: [String: String] = [:]
        for g in BuiltInProfile.all { titles[g.id] = g.title }
        for (key, p) in model.profiles.games { titles[key] = p.title ?? titles[key] ?? key }
        for mac in model.store.macs { for g in mac.games { titles[g.id] = g.title } }
        return titles.map { ProfileScope.game($0.key, $0.value) }
            .sorted { a, b in
                guard case let .game(_, x) = a, case let .game(_, y) = b else { return false }
                return x.localizedStandardCompare(y) == .orderedAscending
            }
    }

    private func detail(_ key: String) -> String {
        switch model.profiles.use(key) {
        case .standard: return String(localized: "Default controller")
        case .game: return String(localized: "NX Pad's profile")
        case .custom: return String(localized: "Your own controller")
        }
    }
}

/// The controllers there are for a game: NX Pad's for it, the default one and the player's own.
struct ControllerChoice {
    let use: ProfileUse
    let title: String
    let detail: String
    let symbol: String

    @MainActor
    static func all(_ scope: ProfileScope, _ profiles: ProfileStore) -> [ControllerChoice] {
        guard case let .game(key, title) = scope else { return [] }
        var list: [ControllerChoice] = []
        if BuiltInProfile.named(key) != nil {
            list.append(ControllerChoice(use: .game, title: title, detail: String(localized: "Made for this game: each button says what it does"), symbol: "star.fill"))
        }
        list.append(ControllerChoice(use: .standard, title: String(localized: "Default"), detail: String(localized: "The plain controller, as in Settings"), symbol: "gamecontroller.fill"))
        list.append(ControllerChoice(use: .custom, title: String(localized: "Custom"),
                                     detail: profiles.hasOwn(key) ? String(localized: "Yours for this game") : String(localized: "Make your own: move and change any button"), symbol: "slider.horizontal.3"))
        return list
    }
}

/// Rows of a form: which controller the game is played with, and a way to change it. What is changed is the player's own controller,
/// started from the one picked.
struct ControllerChoiceRows: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    /// How the phone is held now: the side the editor opens on.
    let mode: PadMode
    @State private var editing: PadMode?
    @State private var asking = false

    private var key: String { scope.gameKey ?? "" }

    var body: some View {
        let use = model.profiles.use(key)
        ForEach(ControllerChoice.all(scope, model.profiles), id: \.use) { choice in
            Button {
                if choice.use == .custom, !model.profiles.hasOwn(key) { startOwn() } else { model.choose(choice.use, for: scope) }
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: choice.symbol)
                        .foregroundStyle(use == choice.use ? Wii.blue : Wii.muted)
                        .frame(width: 24)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: choice.title).font(AppFont.wii(15)).foregroundStyle(Wii.textStrong)
                        Text(verbatim: choice.detail).font(.system(size: 12)).foregroundStyle(Wii.muted)
                    }
                    Spacer()
                    if use == choice.use {
                        Image(systemName: "checkmark.circle.fill").font(.system(size: 18, weight: .semibold)).foregroundStyle(Wii.blue)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(use == choice.use ? .isSelected : [])
        }
        Button {
            if use == .custom { editing = mode } else if model.profiles.hasOwn(key) { asking = true } else { startOwn() }
        } label: {
            Label("Change the buttons…", systemImage: "pencil").font(.system(size: 16, weight: .medium)).foregroundStyle(Wii.blueText)
        }
        .confirmationDialog("You already have your own controller for this game.", isPresented: $asking, titleVisibility: .visible) {
            Button("Change mine") {
                model.choose(.custom, for: scope)
                editing = mode
            }
            Button("Start again from this one", role: .destructive) { startOwn() }
        }
        .fullScreenCover(item: $editing) { LayoutEditor(scope: scope, mode: $0) }
    }

    private func startOwn() {
        model.profiles.startOwn(from: model.profiles.use(key), scope)
        model.refreshMode(scope)
        editing = mode
    }
}

/// The first time a phone joins a game: which controller to play it with.
struct ProfileChooser: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let scope: ProfileScope
    @State private var editing: PadMode?

    private var title: String {
        if case .game(_, let title) = scope { return title }
        return ""
    }

    var body: some View {
        let now = model.profiles.use(scope.gameKey ?? "")
        VStack(spacing: 14) {
            VStack(spacing: 3) {
                Text(verbatim: title).font(AppFont.wii(13)).foregroundStyle(Wii.blueText)
                Text("Which controller do you want?").font(AppFont.wii(20)).foregroundStyle(Wii.textStrong)
            }
            HStack(spacing: 12) {
                ForEach(ControllerChoice.all(scope, model.profiles), id: \.use) { choice in
                    Button { pick(choice.use) } label: { card(choice, recommended: choice.use == now) }
                        .buttonStyle(.plain)
                }
            }
            .fixedSize(horizontal: false, vertical: true)   // all as tall as the tallest
            Text("You can change it whenever you want with the gear on the controller.")
                .font(.system(size: 12))
                .foregroundStyle(Wii.muted)
        }
        .multilineTextAlignment(.center)
        .padding(18)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(WiiStripes().ignoresSafeArea())
        .environment(\.colorScheme, .light)
        .fullScreenCover(item: $editing, onDismiss: { dismiss() }) { LayoutEditor(scope: scope, mode: $0) }
        .onDisappear {   // closed without a pick: what it plays with stays, and the question is not asked again
            if model.scope == scope, let key = scope.gameKey, model.profiles.isNew(key) { model.choose(nil, for: scope) }
        }
    }

    private func pick(_ use: ProfileUse) {
        guard use == .custom else {
            model.choose(use, for: scope)
            dismiss()
            return
        }
        model.profiles.startOwn(from: model.profiles.use(scope.gameKey ?? ""), scope)
        model.refreshMode(scope)
        editing = model.mode
    }

    private func card(_ choice: ControllerChoice, recommended: Bool) -> some View {
        VStack(spacing: 7) {
            Image(systemName: choice.symbol).font(.system(size: 26, weight: .semibold)).foregroundStyle(Wii.blue)
            Text(verbatim: choice.title).font(AppFont.wii(16)).foregroundStyle(Wii.textStrong).lineLimit(2).minimumScaleFactor(0.8)
            Text(verbatim: choice.detail).font(.system(size: 12)).foregroundStyle(Wii.muted).lineLimit(3)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 20)
        .frame(maxWidth: 230, maxHeight: .infinity)
        .wiiChannel(selected: recommended, radius: 18)
        .contentShape(Rectangle())
    }
}

/// One game's profile.
struct GameProfileView: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    /// Opened from the controller, during the game.
    var playing = false
    @State private var asking = false

    private var key: String { scope.gameKey ?? "" }
    private var title: String {
        if case .game(_, let title) = scope { return title }
        return ""
    }

    var body: some View {
        let settings = model.profiles.settings(scope)
        let builtIn = BuiltInProfile.named(key)
        let mode = model.scope == scope && playing ? model.mode : settings.mode
        let use = model.profiles.use(key)
        Form {
            Section {
                ControllerChoiceRows(scope: scope, mode: mode)
                if !playing {
                    Button {
                        model.startOffline(scope)
                    } label: {
                        WiiRowLabel("Try it without the game")
                    }
                }
            } header: {
                WiiSectionHeader("Controller for this game")
            } footer: {
                Text("What you change is kept in your own controller, for this game only. The other two stay as they are.").foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)

            Section {
                Picker("Mode", selection: Binding(get: { mode }, set: { new in
                    if model.scope == scope { model.setMode(new) } else { model.profiles.setMode(new, scope) }
                })) {
                    ForEach(PadMode.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.segmented)
                Toggle(isOn: Binding(get: { settings.follow }, set: { new in
                    model.profiles.set(scope, general: { $0.follow = new }, game: { $0.follow = new })
                })) { WiiRowLabel("Change by itself when the game asks") }
            } header: {
                WiiSectionHeader("How to hold the phone")
            } footer: {
                VStack(alignment: .leading, spacing: 4) {
                    if use == .game, let tip = builtIn?.tip { Text(verbatim: tip) }
                    if let players = builtIn?.players {
                        Text(players == 1 ? "One player." : "1 to \(players) players on one Mac, each with a phone or another controller.")
                    }
                }
                .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)

            if use == .custom {
                ControllerSections(scope: scope)
                Section {
                    Button("Delete my controller for this game", role: .destructive) { asking = true }
                }
                .listRowBackground(Color.white)
            } else {
                Section {
                } footer: {
                    Text("Pick Custom to change the colors, the size, the sticks and the vibration for this game too.").foregroundStyle(Wii.muted)
                }
            }
        }
        .wiiForm()
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text(verbatim: title).font(AppFont.wii(17)).foregroundStyle(Wii.textStrong).lineLimit(1)
            }
        }
        .confirmationDialog("Delete your own controller for this game?", isPresented: $asking, titleVisibility: .visible) {
            Button("Delete it", role: .destructive) {
                model.profiles.deleteOwn(scope)
                model.refreshMode(scope)
            }
        }
    }
}
