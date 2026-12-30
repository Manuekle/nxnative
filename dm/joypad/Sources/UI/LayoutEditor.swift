import SwiftUI

/// The player's own controller for one game, to change: drag a control, make it bigger or smaller, hide it, give a key another
/// button, a name, a lock, a beat, a shift or more buttons, a stick its own ways, add keys, a camera area and the Switch's touch
/// screen, and let the phone move a stick. Every change is kept as it is made.
struct LayoutEditor: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let scope: ProfileScope
    let mode: PadMode
    @State private var selected: String?
    @State private var dragFrom: ControlTweak?
    @State private var options: KeyOptionsTarget?
    @State private var showGyro = false
    @State private var asking = false

    private var key: String { scope.gameKey ?? "" }
    private var title: String {
        if case .game(_, let title) = scope { return title }
        return ""
    }

    var body: some View {
        let settings = model.profiles.settings(scope)
        let theme = PadTheme.named(settings.theme)
        GeometryReader { geo in
            let insets = ControllerScreen.safeInsets(geo.safeAreaInsets)
            let custom = settings.custom(mode)
            let layout = PadLayout.make(mode: mode, size: geo.size, insets: insets, scale: CGFloat(settings.scale), custom: custom, editing: true)
            ZStack(alignment: .topLeading) {
                if theme.light { WiiStripes() } else { theme.backdrop }
                PadBodiesView(layout: layout, theme: theme)
                ForEach(layout.controls) { control in
                    ControlView(control: control, theme: theme, frame: InputFrame())
                        .opacity(control.hidden ? 0.25 : 1)
                        .overlay {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(selected == control.id ? Wii.blue : Wii.blue.opacity(0.35),
                                              style: StrokeStyle(lineWidth: selected == control.id ? 3 : 1, dash: selected == control.id ? [] : [4, 4]))
                                .padding(-4)
                        }
                        .contentShape(Rectangle().inset(by: -6))
                        .gesture(drag(control, layout, custom))
                        .accessibilityLabel(Text(verbatim: Self.name(control)))
                        .position(control.center)
                }
                panel(layout, custom)
                    .frame(width: mode.upright ? 270 : 150)   // the touch screen area's sides stay free to drag it by
                    .position(x: layout.statusCenter.x, y: mode.upright ? layout.statusCenter.y : geo.size.height * 0.42)
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .ignoresSafeArea()
        .defersSystemGestures(on: .all)
        .statusBarHidden(true)
        .onAppear { model.editing = mode }
        .onDisappear { model.editing = nil }
        .sheet(item: $options) { target in
            switch target {
            case .stick(let side): StickRuleView(scope: scope, mode: mode, side: side)
            case .camera: CameraAreaOptionsView(scope: scope, mode: mode)
            case .lock: LockOptionsView(scope: scope, mode: mode)
            case .buttons, .extra: KeyOptionsView(scope: scope, mode: mode, target: target)
            }
        }
        .sheet(isPresented: $showGyro) { GyroStickView(scope: scope, mode: mode) }
        .confirmationDialog("Put every control of this mode back?", isPresented: $asking, titleVisibility: .visible) {
            Button("Put them back", role: .destructive) {
                model.profiles.resetLayout(key, mode: mode)
                selected = nil
            }
        }
    }

    private func drag(_ control: Control, _ layout: PadLayout, _ custom: PadCustom) -> some Gesture {
        DragGesture(minimumDistance: 0, coordinateSpace: .global)
            .onChanged { g in
                if selected != control.id { selected = control.id }
                guard hypot(g.translation.width, g.translation.height) > 4 || dragFrom != nil else { return }
                let from = dragFrom ?? custom.layout[control.id] ?? ControlTweak()
                dragFrom = from
                // Never off the screen: what is kept is where the control is drawn
                let now = custom.layout[control.id] ?? ControlTweak()
                let home = CGPoint(x: control.center.x - now.dx * layout.unit, y: control.center.y - now.dy * layout.unit)
                let half = control.halfSize
                let x = min(max(home.x + from.dx * layout.unit + g.translation.width, half.width), layout.size.width - half.width)
                let y = min(max(home.y + from.dy * layout.unit + g.translation.height, half.height), layout.size.height - half.height)
                change(control.id, custom) {
                    $0.dx = ((x - home.x) / layout.unit).rounded()
                    $0.dy = ((y - home.y) / layout.unit).rounded()
                }
            }
            .onEnded { _ in dragFrom = nil }
    }

    private func change(_ id: String, _ custom: PadCustom, _ edit: (inout ControlTweak) -> Void) {
        var tweak = custom.layout[id] ?? ControlTweak()
        edit(&tweak)
        model.profiles.setTweak(key, title: title, mode: mode, control: id, tweak)
    }

    // MARK: The panel between the shells

    private func panel(_ layout: PadLayout, _ custom: PadCustom) -> some View {
        let control = layout.controls.first { $0.id == selected }
        return VStack(spacing: 8) {
            Text(verbatim: control.map(Self.name) ?? String(localized: "Tap a button to change it, or drag it"))
                .font(AppFont.wii(13))
                .foregroundStyle(Wii.textStrong)
                .multilineTextAlignment(.center)
                .lineLimit(3)
                .minimumScaleFactor(0.8)
                .frame(minHeight: 30)
            if let control {
                if let target = KeyOptionsTarget(control) {
                    PanelButton("What it does", "hand.tap.fill", primary: true) { options = target }
                }
                let scale = custom.layout[control.id]?.scale ?? 1
                HStack(spacing: 8) {
                    RoundIcon("minus", "Smaller") { change(control.id, custom) { $0.scale = max(0.6, (($0.scale - 0.1) * 10).rounded() / 10) } }
                        .disabled(scale <= 0.6)
                    Text(scale, format: .percent.precision(.fractionLength(0)))
                        .font(.system(size: 12, weight: .semibold).monospacedDigit())
                        .foregroundStyle(Wii.blueText)
                        .frame(minWidth: 42)
                    RoundIcon("plus", "Bigger") { change(control.id, custom) { $0.scale = min(1.8, (($0.scale + 0.1) * 10).rounded() / 10) } }
                        .disabled(scale >= 1.8)
                }
                if control.id == "touchscreen" {
                    PanelButton("Take it away", "trash") { setTouchScreen(false) }
                } else if control.id == "camera" {
                    PanelButton("Take it away", "trash") { setCamera(false) }
                } else if control.id != "action.menu" {
                    PanelButton(control.hidden ? "Show" : "Hide", control.hidden ? "eye" : "eye.slash") { change(control.id, custom) { $0.hidden.toggle() } }
                }
            }
            Rectangle().fill(Wii.line).frame(height: 1)
            Menu {
                Section("Add") {
                    Button("Another button", systemImage: "plus.circle") { addKey(layout, custom) }
                    Button("A shift button", systemImage: "shift") { addKey(layout, custom, shift: true) }
                    Button("A camera area", systemImage: "arrow.up.and.down.and.arrow.left.and.right") { setCamera(true) }.disabled(custom.camera != nil)
                    Button("The Switch's touch screen", systemImage: "hand.point.up.left") { setTouchScreen(true) }.disabled(custom.touchScreen)
                }
                Button("Move a stick by tilting the phone", systemImage: "rectangle.landscape.rotate") { showGyro = true }
                Button("Put everything back", systemImage: "arrow.counterclockwise", role: .destructive) { asking = true }
            } label: {
                PanelLabel(title: "Add and more", symbol: "plus")
            }
            Button("Done") { dismiss() }
                .buttonStyle(WiiButtonStyle(kind: .primary, compact: true))
        }
        .padding(10)
        .wiiChannel(radius: 16)
    }

    /// A key more, where there is room; the player moves it from there.
    private func addKey(_ layout: PadLayout, _ custom: PadCustom, shift: Bool = false) {
        var n = 1
        while custom.extras.contains(where: { $0.id == "key\(n)" }) { n += 1 }
        let sends = StickRule.buttons(mode.side ?? .right, mode)[1]   // the one on the right
        let place = layout.freePlace() ?? (side: "right", x: 150, up: 230)
        let extra = ExtraKey(id: "key\(n)", sends: sends.rawValue, shift: shift ? true : nil, side: place.side, x: place.x, up: place.up)
        model.profiles.setExtras(key, title: title, mode: mode, custom.extras + [extra])
        selected = "extra.key\(n)"
        options = .extra("key\(n)")
    }

    private func setTouchScreen(_ on: Bool) {
        model.profiles.setTouchScreen(key, title: title, mode: mode, on)
        if !on { model.profiles.setTweak(key, title: title, mode: mode, control: "touchscreen", ControlTweak()) }
        selected = on ? "touchscreen" : nil
    }

    private func setCamera(_ on: Bool) {
        model.profiles.setCamera(key, title: title, mode: mode, on ? CameraArea() : nil)
        if !on { model.profiles.setTweak(key, title: title, mode: mode, control: "camera", ControlTweak()) }
        selected = on ? "camera" : nil
    }

    static func name(_ control: Control) -> String {
        switch control.kind {
        case .key(.button(let button), _, _): return button.name
        case .key(_, _, let cap):
            if case .text(let text) = cap.label { return text }
            return ""
        case .cluster(let cluster): return cluster.keys.contains(.a) ? "A B X Y" : String(localized: "Direction buttons")
        case .stick(let side, _, _): return side.stickName
        case .action(let action, _):
            switch action {
            case .menu: return String(localized: "Menu")
            case .lock: return String(localized: "Lock button")
            case .switchGame: return String(localized: "Next game")
            case .fly: return String(localized: "Wings button")
            }
        case .screen: return String(localized: "The Switch's touch screen")
        case .camera: return String(localized: "Camera area")
        }
    }
}

private extension Side {
    var stickName: String { self == .left ? String(localized: "Left stick") : String(localized: "Right stick") }
}

private struct RoundIcon: View {
    let symbol: String
    let name: LocalizedStringKey
    let on: Bool
    let action: () -> Void

    init(_ symbol: String, _ name: LocalizedStringKey, on: Bool = false, action: @escaping () -> Void) {
        self.symbol = symbol
        self.name = name
        self.on = on
        self.action = action
    }

    var body: some View {
        Button(action: action) { RoundIconFace(symbol: symbol, on: on) }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(name))
    }
}

/// A button of the panel, with its name on it.
private struct PanelButton: View {
    let title: LocalizedStringKey
    let symbol: String
    let primary: Bool
    let action: () -> Void

    init(_ title: LocalizedStringKey, _ symbol: String, primary: Bool = false, action: @escaping () -> Void) {
        self.title = title
        self.symbol = symbol
        self.primary = primary
        self.action = action
    }

    var body: some View {
        Button(action: action) { PanelLabel(title: title, symbol: symbol, primary: primary) }.buttonStyle(.plain)
    }
}

private struct PanelLabel: View {
    let title: LocalizedStringKey
    let symbol: String
    var primary = false

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: symbol).font(.system(size: 12, weight: .bold))
            Text(title).font(.system(size: 13, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.75)
        }
        .foregroundStyle(primary ? Color.white : Wii.textStrong)
        .padding(.horizontal, 8)
        .frame(maxWidth: .infinity, minHeight: 32)
        .background(Capsule().fill(primary ? Wii.primaryFill : Wii.buttonFill))
        .overlay(Capsule().strokeBorder(primary ? Wii.blueDark : Wii.buttonRim, lineWidth: 1.5))
        .contentShape(Capsule())
    }
}

private struct RoundIconFace: View {
    let symbol: String
    var on = false
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: 14, weight: .bold))
            .foregroundStyle(on ? Color.white : Wii.textStrong)
            .frame(width: 34, height: 34)
            .background(Circle().fill(on ? Wii.primaryFill : Wii.buttonFill))
            .overlay(Circle().strokeBorder(on ? Wii.blueDark : Wii.buttonRim, lineWidth: 2))
            .opacity(enabled ? 1 : 0.4)
    }
}

/// What has its options open: a control's own keys, an added one, a stick, the camera area or the lock key.
enum KeyOptionsTarget: Identifiable {
    case buttons([PadButton])
    case extra(String)
    case stick(Side)
    case camera
    case lock

    var id: String {
        switch self {
        case .buttons(let list): return list.map(\.rawValue).joined(separator: " ")
        case .extra(let id): return "extra." + id
        case .stick(let side): return "stick." + side.id
        case .camera: return "camera"
        case .lock: return "lock"
        }
    }

    init?(_ control: Control) {
        switch control.kind {
        case .key(.extra(let id), _, _): self = .extra(id)
        case .key, .cluster: self = .buttons(control.buttons)
        case .stick(let side, _, _): self = .stick(side)
        case .camera: self = .camera
        case .action(.lock, _): self = .lock
        case .action, .screen: return nil
        }
    }
}

/// What the keys of a control do: one key's page, or the list of the four of a cluster.
struct KeyOptionsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let scope: ProfileScope
    let mode: PadMode
    let target: KeyOptionsTarget

    var body: some View {
        OptionsPage {
            switch target {
            case .buttons(let list) where list.count > 1:
                Section {
                    ForEach(list, id: \.self) { button in
                        NavigationLink {
                            Form { ButtonForm(scope: scope, mode: mode, button: button) }.wiiForm().navigationBarTitleDisplayMode(.inline)
                        } label: {
                            LabeledContent {
                                Text(verbatim: summary(button)).foregroundStyle(Wii.muted)
                            } label: {
                                Text(verbatim: button.name).font(AppFont.wii(16)).foregroundStyle(Wii.textStrong)
                            }
                        }
                    }
                } header: {
                    WiiSectionHeader("Which one?")
                }
                .listRowBackground(Color.white)
            case .buttons(let list): ForEach(list, id: \.self) { ButtonForm(scope: scope, mode: mode, button: $0) }
            case .extra(let id): ExtraForm(scope: scope, mode: mode, id: id) { dismiss() }
            case .stick, .camera, .lock: EmptyView()
            }
        }
    }

    /// What a key does now, in a few words.
    private func summary(_ button: PadButton) -> String {
        let t = model.profiles.settings(scope).custom(mode).buttons[button.rawValue] ?? ButtonTweak()
        var parts: [String] = []
        if let label = t.label, !label.isEmpty { parts.append(label) }
        if let sends = t.sends.flatMap(PadButton.init(rawValue:)), sends != button { parts.append(String(localized: "presses \(sends.name)")) }
        if t.shift == true { parts.append(String(localized: "Shift")) }
        if t.latch == true { parts.append(String(localized: "locks")) }
        if t.turbo == true { parts.append(String(localized: "turbo")) }
        return parts.joined(separator: " · ")
    }
}

/// A Joy-Con key's options.
private struct ButtonForm: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    let mode: PadMode
    let button: PadButton

    var body: some View {
        if case let .game(key, title) = scope {
            KeyForm(title: Text("Button \(button.name)"), mode: mode, custom: model.profiles.settings(scope).custom(mode), own: button.rawValue,
                    shown: model.profiles.settings(scope).custom(mode).buttons[button.rawValue] ?? ButtonTweak()) { change in
                var mine = model.profiles.games[key]?.buttons[mode.rawValue]?[button.rawValue] ?? ButtonTweak()
                change(&mine)
                if mine.sends == button.rawValue { mine.sends = nil }
                model.profiles.setButton(key, title: title, mode: mode, button: button, mine)
            }
        }
    }
}

/// An added key's options.
private struct ExtraForm: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    let mode: PadMode
    let id: String
    let onDelete: () -> Void

    var body: some View {
        let custom = model.profiles.settings(scope).custom(mode)
        if case let .game(key, title) = scope, let extra = custom.extras.first(where: { $0.id == id }) {
            let shown = ButtonTweak(sends: extra.shake == true ? KeyForm.shake : extra.sends, label: extra.label, latch: extra.latch, turbo: extra.turbo,
                                    also: extra.also, shift: extra.shift, second: extra.second)
            KeyForm(title: Text("Added button"), mode: mode, custom: custom, own: nil, shown: shown) { change in
                var t = shown
                change(&t)
                var e = extra
                e.shake = t.sends == KeyForm.shake ? true : nil
                e.sends = t.sends == KeyForm.shake ? nil : t.sends
                e.label = t.label?.isEmpty == true ? nil : t.label
                e.latch = t.latch
                e.turbo = e.shake == true ? nil : t.turbo
                e.also = t.also
                e.shift = t.shift
                e.second = t.second
                model.profiles.setExtras(key, title: title, mode: mode, custom.extras.map { $0.id == id ? e : $0 })
            }
            Section {
                Button("Take this button away", role: .destructive) {
                    model.profiles.setExtras(key, title: title, mode: mode, custom.extras.filter { $0.id != id })
                    model.profiles.setTweak(key, title: title, mode: mode, control: "extra." + id, ControlTweak())
                    onDelete()
                }
            }
            .listRowBackground(Color.white)
        }
    }
}

/// What a key presses, its name in this game and how it takes a tap; and, for who wants more, the buttons it presses besides and
/// shift: whether it is one, and what it does while another is held.
private struct KeyForm: View {
    static let shake = "shake"

    /// How a key takes a tap: `latch` and `turbo`.
    private enum Way: CaseIterable {
        case normal, lock, turbo, both

        init(_ t: ButtonTweak) { self = t.latch == true ? (t.turbo == true ? .both : .lock) : t.turbo == true ? .turbo : .normal }

        var name: LocalizedStringKey {
            switch self {
            case .normal: return "Only while you press it"
            case .lock: return "Locks with a tap"
            case .turbo: return "Turbo"
            case .both: return "Turbo, locks with a tap"
            }
        }
    }

    let title: Text
    let mode: PadMode
    let custom: PadCustom
    /// The key's own button; nil for an added key, which may shake too.
    let own: String?
    let shown: ButtonTweak
    let edit: ((inout ButtonTweak) -> Void) -> Void

    private var sendable: [PadButton] { PadButton.allCases.filter(mode.has) }
    /// Some key of this mode is a shift key: the others can have a second function.
    private var hasShift: Bool { custom.buttons.values.contains { $0.shift == true } || custom.extras.contains { $0.shift == true } }

    var body: some View {
        let shift = shown.shift == true, shakes = shown.sends == Self.shake
        Section {
            if !shift {
                Picker(selection: Binding(get: { shown.sends ?? own ?? "" }, set: { new in edit { $0.sends = new } })) {
                    if own == nil { Text("Shake the controller").tag(Self.shake) }
                    ForEach(sendable, id: \.rawValue) { Text(verbatim: $0.name).tag($0.rawValue) }
                } label: { WiiRowLabel("Presses") }
            }
            LabeledContent {
                TextField("Name", text: Binding(get: { shown.label ?? "" }, set: { new in edit { $0.label = String(new.prefix(12)) } }))
                    .multilineTextAlignment(.trailing)
                    .autocorrectionDisabled()
            } label: { WiiRowLabel("Name on the button") }
            Picker(selection: Binding(get: { Way(shown) }, set: { new in
                edit {
                    $0.latch = new == .lock || new == .both ? true : nil
                    $0.turbo = new == .turbo || new == .both ? true : nil
                }
            })) {
                ForEach(shift || shakes ? [Way.normal, .lock] : Way.allCases, id: \.self) { Text($0.name).tag($0) }
            } label: { WiiRowLabel("It works") }
        } header: {
            title.font(AppFont.wii(13)).foregroundStyle(Wii.blueText).textCase(nil)
        } footer: {
            Text("Locks with a tap: it stays pressed when you lift your finger, until you tap it again. Turbo: ten presses a second.").foregroundStyle(Wii.muted)
        }
        .listRowBackground(Color.white)
        Section {
            alsoRow(besides: shift ? nil : shown.sends ?? own)
            if hasShift, !shift {
                Picker(selection: Binding(get: { shown.second }, set: { new in edit { $0.second = new } })) {
                    Text("The same").tag(String?.none)
                    Text("Nothing").tag(String?.some(SecondFunction.nothing))
                    ForEach(sendable, id: \.rawValue) { Text(verbatim: $0.name).tag(String?.some($0.rawValue)) }
                } label: { WiiRowLabel("While Shift is held") }
            }
            Toggle(isOn: Binding(get: { shift }, set: { on in
                edit {
                    $0.shift = on ? true : nil
                    if on { $0.turbo = nil; $0.second = nil }
                }
            })) { WiiRowLabel("Make it a shift button") }
        } header: {
            WiiSectionHeader("More")
        } footer: {
            Text("A shift button presses nothing by itself: while you hold it, the other buttons do what you pick for them under While Shift is held.")
                .foregroundStyle(Wii.muted)
        }
        .listRowBackground(Color.white)
    }

    /// The buttons the key presses at once with its own.
    private func alsoRow(besides own: String?) -> some View {
        let list = sendable.filter { $0.rawValue != own }
        let on = list.filter { shown.also?.contains($0.rawValue) == true }
        return LabeledContent {
            Menu {
                ForEach(list, id: \.self) { button in
                    Toggle(isOn: Binding(get: { on.contains(button) }, set: { add in
                        let new = list.filter { $0 == button ? add : on.contains($0) }.map(\.rawValue)
                        edit { $0.also = new.isEmpty ? nil : new }
                    })) { Text(verbatim: button.name) }
                }
            } label: {
                HStack(spacing: 5) {   // as the picker above
                    Text(verbatim: on.isEmpty ? String(localized: "Nothing else") : on.map(\.name).joined(separator: ", "))
                    Image(systemName: "chevron.up.chevron.down").imageScale(.small).accessibilityHidden(true)
                }
            }
            .menuActionDismissBehavior(.disabled)
        } label: { WiiRowLabel("Presses with it") }
    }
}

/// What the lock key holds, in one game and mode.
struct LockOptionsView: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    let mode: PadMode

    var body: some View {
        OptionsPage {
            Section {
                Picker(selection: Binding(get: { model.profiles.settings(scope).custom(mode).lock }, set: { new in
                    guard case let .game(key, title) = scope else { return }
                    model.profiles.setLock(key, title: title, mode: mode, new)
                })) {
                    Text("The one I press").tag(PadButton?.none)
                    ForEach(PadButton.allCases.filter(mode.has), id: \.self) { Text(verbatim: $0.name).tag(PadButton?.some($0)) }
                } label: { WiiRowLabel("Locks") }
            } header: {
                WiiSectionHeader("Lock button")
            } footer: {
                Text("It keeps a button pressed without your finger, such as the one that accelerates. With a button picked here, one tap locks it and another lets it go. With The one I press: hold a button and tap the lock, or tap the lock and then the button. A tap on the locked button lets it go too.")
                    .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)
        }
    }
}

/// The stick the phone itself moves in one game and mode.
struct GyroStickView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let scope: ProfileScope
    let mode: PadMode

    private var gyro: GyroStick? { model.profiles.settings(scope).custom(mode).gyro }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker(selection: Binding(get: { gyro?.style }, set: { new in
                        set(new.map { style in
                            var g = gyro ?? GyroStick()
                            g.style = style
                            return g
                        })
                    })) {
                        Text("Off").tag(GyroStick.Style?.none)
                        Text("Steering wheel").tag(GyroStick.Style?.some(.wheel))
                        Text("Aim").tag(GyroStick.Style?.some(.aim))
                    } label: { WiiRowLabel("Move a stick with the phone") }
                    if let gyro {
                        if mode == .pair {
                            Picker(selection: value(gyro, \.right)) {
                                Text("Left stick").tag(false)
                                Text("Right stick").tag(true)
                            } label: { WiiRowLabel("Stick") }
                        }
                        PercentSlider("Sensitivity", value: value(gyro, \.sensitivity), in: 0.5...3, step: 0.1)
                        Picker(selection: value(gyro, \.hold)) {
                            Text("Always").tag(String?.none)
                            ForEach(PadButton.allCases.filter(mode.has), id: \.rawValue) { Text("While \($0.name) is held").tag(String?.some($0.rawValue)) }
                        } label: { WiiRowLabel("When") }
                        Toggle(isOn: value(gyro, \.flipX)) { WiiRowLabel("Flip left and right") }
                        if gyro.style == .aim { Toggle(isOn: value(gyro, \.flipY)) { WiiRowLabel("Flip up and down") } }
                    }
                } header: {
                    WiiSectionHeader("Motion as a stick")
                } footer: {
                    Text("For a game that reads no motion. Steering wheel: turn the phone and the stick goes that way, level is straight. Aim: sweep the phone and the stick follows while it moves. Your thumb still works. If the game reads motion too, turn off Send the phone's gyro in its profile.")
                        .foregroundStyle(Wii.muted)
                }
                .listRowBackground(Color.white)
            }
            .wiiForm()
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }.font(AppFont.wii(16)).tint(Wii.blueDark)
                }
            }
        }
    }

    private func set(_ new: GyroStick?) {
        guard case let .game(key, title) = scope else { return }
        model.profiles.setGyro(key, title: title, mode: mode, new)
    }

    private func value<T>(_ gyro: GyroStick, _ path: WritableKeyPath<GyroStick, T>) -> Binding<T> {
        Binding(get: { gyro[keyPath: path] }, set: { new in
            var g = gyro
            g[keyPath: path] = new
            set(g)
        })
    }
}

/// What one stick does besides tilting, in one game and mode.
struct StickRuleView: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    let mode: PadMode
    let side: Side

    private var rule: StickRule { model.profiles.settings(scope).custom(mode).sticks[side.id] ?? StickRule() }
    private var sendable: [PadButton] { PadButton.allCases.filter(mode.has) }

    var body: some View {
        OptionsPage {
            Section {
                Picker(selection: value(\.axis)) {
                    Text("Every way").tag(StickRule.Axis?.none)
                    Text("Side to side").tag(StickRule.Axis?.some(.x))
                    Text("Up and down").tag(StickRule.Axis?.some(.y))
                } label: { WiiRowLabel("Goes") }
                Toggle(isOn: value(\.four)) { WiiRowLabel("One direction at a time") }
                Toggle(isOn: value(\.keep)) { WiiRowLabel("Stays tilted until a tap") }
            } header: {
                WiiSectionHeader("\(side.stickName)")
            } footer: {
                Text("Stays tilted: lift your thumb and the stick keeps going that way. A tap on it lets it go.")
                    .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)
            Section {
                let keys = StickRule.buttons(side, mode)
                Button(keys.contains(.a) ? "Make it A B X Y" : "Make it the direction buttons") {
                    set { r in
                        r.up = keys[0].rawValue
                        r.right = keys[1].rawValue
                        r.down = keys[2].rawValue
                        r.left = keys[3].rawValue
                    }
                }
                .tint(Wii.blueText)
                button("Up", \.up, none: "Moves the stick")
                button("Down", \.down, none: "Moves the stick")
                button("Left", \.left, none: "Moves the stick")
                button("Right", \.right, none: "Moves the stick")
                if rule.pressesDirections { PercentSlider("Presses from", value: value(\.reach), in: 0.2...0.9, step: 0.05) }
                button("All the way", \.full, none: "Nothing more")
            } header: {
                WiiSectionHeader("Buttons it holds")
            } footer: {
                Text("A direction with a button no longer moves the game's stick that way. All the way: a button more at full tilt, to run for example.")
                    .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)
            if !rule.isDefault {
                Section {
                    Button("Back to a plain stick", role: .destructive) { set { $0 = StickRule() } }
                }
                .listRowBackground(Color.white)
            }
        }
    }

    private func button(_ name: LocalizedStringKey, _ path: WritableKeyPath<StickRule, String?>, none: LocalizedStringKey) -> some View {
        Picker(selection: value(path)) {
            Text(none).tag(String?.none)
            ForEach(sendable, id: \.rawValue) { Text(verbatim: $0.name).tag(String?.some($0.rawValue)) }
        } label: { WiiRowLabel(name) }
    }

    private func set(_ change: (inout StickRule) -> Void) {
        guard case let .game(key, title) = scope else { return }
        var r = rule
        change(&r)
        model.profiles.setStick(key, title: title, mode: mode, side: side, r)
    }

    private func value<T>(_ path: WritableKeyPath<StickRule, T>) -> Binding<T> {
        Binding(get: { rule[keyPath: path] }, set: { new in set { $0[keyPath: path] = new } })
    }
}

/// The area that steers a stick, in one game and mode.
struct CameraAreaOptionsView: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    let mode: PadMode

    var body: some View {
        OptionsPage {
            if let area = model.profiles.settings(scope).custom(mode).camera {
                Section {
                    if mode == .pair {
                        Picker(selection: value(area, \.left)) {
                            Text("Right stick").tag(false)
                            Text("Left stick").tag(true)
                        } label: { WiiRowLabel("Stick") }
                    }
                    PercentSlider("Sensitivity", value: value(area, \.sensitivity), in: 0.5...3, step: 0.1)
                    Toggle(isOn: value(area, \.flipX)) { WiiRowLabel("Flip left and right") }
                    Toggle(isOn: value(area, \.flipY)) { WiiRowLabel("Flip up and down") }
                } header: {
                    WiiSectionHeader("Camera area")
                } footer: {
                    Text("Put a finger anywhere on it and slide: the stick goes that way for as long as you hold, and never clicks. More sensitivity needs less of a slide.")
                        .foregroundStyle(Wii.muted)
                }
                .listRowBackground(Color.white)
            }
        }
    }

    private func value<T>(_ area: CameraArea, _ path: WritableKeyPath<CameraArea, T>) -> Binding<T> {
        Binding(get: { area[keyPath: path] }, set: { new in
            guard case let .game(key, title) = scope else { return }
            var a = area
            a[keyPath: path] = new
            model.profiles.setCamera(key, title: title, mode: mode, a)
        })
    }
}

/// A form over the editor, with Done.
private struct OptionsPage<Content: View>: View {
    @Environment(\.dismiss) private var dismiss
    @ViewBuilder let content: Content

    var body: some View {
        NavigationStack {
            Form { content }
                .wiiForm()
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done") { dismiss() }.font(AppFont.wii(16)).tint(Wii.blueDark)
                    }
                }
        }
    }
}
