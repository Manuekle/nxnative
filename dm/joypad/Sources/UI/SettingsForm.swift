import SwiftUI

struct SettingsForm: View {
    @Environment(AppModel.self) private var model
    @AppStorage(SettingsKey.autoJoin) private var autoJoin = true
    @State private var forgetting: PairStore.Mac?

    var body: some View {
        Form {
            Section {
                ForEach(model.store.macs) { mac in
                    HStack(spacing: 12) {
                        Image(systemName: "desktopcomputer")
                            .foregroundStyle(Wii.blue)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(mac.name).font(AppFont.wii(15)).foregroundStyle(Wii.textStrong)
                            Text(mac.games.isEmpty ? String(localized: "No game played yet")
                                                   : mac.games.prefix(3).map(\.title).joined(separator: ", "))
                                .font(.system(size: 12))
                                .foregroundStyle(Wii.muted)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button("Forget", role: .destructive) { forgetting = mac }
                            .buttonStyle(.borderless)
                            .font(.system(size: 14, weight: .medium))
                    }
                }
                if model.store.macs.isEmpty {
                    Text("No Mac yet.").foregroundStyle(Wii.muted)
                }
                Toggle(isOn: $autoJoin) { WiiRowLabel("Join open games by themselves") }
            } header: {
                WiiSectionHeader("Paired Macs")
            } footer: {
                Text("A paired Mac's games show up and are joined as soon as they open. A Mac pairs once, with the code its game shows: Controllers > Pair Phone…")
                    .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)

            Section {
                NavigationLink {
                    ProfileListView()
                } label: {
                    WiiRowLabel("Game profiles")
                }
            } header: {
                WiiSectionHeader("Games")
            } footer: {
                Text("How to hold the phone, the keys, the colors and the vibration, for each game on its own. What follows is for the games without a choice of their own.")
                    .foregroundStyle(Wii.muted)
            }
            .listRowBackground(Color.white)

            ControllerSections(scope: .general)

            Section {
                LabeledContent {
                    Text(verbatim: "NXPD \(Wire.version)").foregroundStyle(Wii.muted)
                } label: {
                    WiiRowLabel("Protocol")
                }
                LabeledContent {
                    Text(verbatim: String(Wire.defaultPort)).foregroundStyle(Wii.muted)
                } label: {
                    WiiRowLabel("Port")
                }
            } header: {
                WiiSectionHeader("About")
            }
            .listRowBackground(Color.white)
        }
        .wiiForm()
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text("Settings").font(AppFont.wii(17)).foregroundStyle(Wii.textStrong)
            }
        }
        .confirmationDialog(Text(forgetting.map { "Forget \($0.name)?" } ?? ""), isPresented: Binding(get: { forgetting != nil }, set: { if !$0 { forgetting = nil } }),
                            titleVisibility: .visible) {
            Button("Forget", role: .destructive) {
                if let mac = forgetting { model.forgetMac(mac.id) }
                forgetting = nil
            }
        } message: {
            Text("This phone stops joining its games until it is paired again with a new code.")
        }
    }
}

struct ThemeSwatch: View {
    let theme: PadTheme

    var body: some View {
        HStack(spacing: 2) {
            UnevenRoundedRectangle(cornerRadii: RectangleCornerRadii(topLeading: 7, bottomLeading: 7, bottomTrailing: 2, topTrailing: 2))
                .fill(theme.swatch.0)
            UnevenRoundedRectangle(cornerRadii: RectangleCornerRadii(topLeading: 2, bottomLeading: 2, bottomTrailing: 7, topTrailing: 7))
                .fill(theme.swatch.1)
        }
        .frame(width: 30, height: 22)
        .overlay(RoundedRectangle(cornerRadius: 7).stroke(Wii.line, lineWidth: 1))
    }
}

/// The gear button's sheet, over the controller.
struct MenuSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var editing: PadMode?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent {
                        Text(model.statusText).foregroundStyle(Wii.blueText)
                    } label: {
                        WiiRowLabel("Status")
                    }
                    if !model.gameTitle.isEmpty {
                        LabeledContent {
                            Text(model.gameTitle).foregroundStyle(Wii.muted)
                        } label: {
                            WiiRowLabel("Game")
                        }
                    }
                    if let players = model.playersText {
                        LabeledContent {
                            Text(players).foregroundStyle(model.info?.use == .unused ? Wii.red : Wii.muted).multilineTextAlignment(.trailing)
                        } label: {
                            WiiRowLabel("Players")
                        }
                    }
                    if let ms = model.latencyMs {
                        LabeledContent {
                            Text(verbatim: "\(ms) ms").monospacedDigit().foregroundStyle(Wii.muted)
                        } label: {
                            WiiRowLabel("Latency")
                        }
                    }
                } header: {
                    WiiSectionHeader("Status")
                }
                .listRowBackground(Color.white)

                if model.sessions.count > 1 {
                    Section {
                        ForEach(model.sessions) { session in
                            Button {
                                model.switchTo(session.id)
                                dismiss()
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(session.title).font(AppFont.wii(15)).foregroundStyle(Wii.textStrong)
                                        Text(session.player.map { String(localized: "\(session.macName) · player \($0 + 1)") } ?? session.macName)
                                            .font(.system(size: 12)).foregroundStyle(Wii.muted)
                                    }
                                    Spacer()
                                    if session.id == model.activeID {
                                        Image(systemName: "checkmark.circle.fill").foregroundStyle(Wii.blue)
                                    }
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    } header: {
                        WiiSectionHeader("Open games")
                    } footer: {
                        Text("⇄ beside the menu button switches too. Each game keeps your player and how you hold the phone.")
                            .foregroundStyle(Wii.muted)
                    }
                    .listRowBackground(Color.white)
                }

                Section {
                    Picker("Mode", selection: Binding(get: { model.mode }, set: { model.setMode($0) })) {
                        ForEach(PadMode.allCases) { mode in
                            Text(mode.title).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)
                    if model.scope != .general {
                        Button {
                            editing = model.mode   // stays, even when the game asks for other controllers meanwhile
                        } label: {
                            WiiRowLabel("Move, resize and change the keys…")
                        }
                        NavigationLink {
                            GameProfileView(scope: model.scope, playing: true)
                        } label: {
                            WiiRowLabel("This game's profile")
                        }
                    }
                    NavigationLink {
                        MotionTestView(scope: model.scope)
                    } label: {
                        WiiRowLabel("Test motion and vibration")
                    }
                    NavigationLink {
                        SettingsForm()
                    } label: {
                        WiiRowLabel("Settings")
                    }
                } header: {
                    WiiSectionHeader("Controller")
                } footer: {
                    if let tip = model.builtIn?.tip { Text(verbatim: tip).foregroundStyle(Wii.muted) }
                }
                .listRowBackground(Color.white)

                Section {
                    HStack {
                        Spacer()
                        Button(role: .destructive) {
                            dismiss()
                            model.leave()
                        } label: {
                            if model.offline {
                                Label("Leave test", systemImage: "xmark.circle.fill")
                            } else {
                                Label("Back to games", systemImage: "xmark.circle.fill")
                            }
                        }
                        .buttonStyle(WiiButtonStyle(kind: .danger))
                        Spacer()
                    }
                }
                .listRowBackground(Color.clear)
            }
            .wiiForm()
            .navigationBarTitleDisplayMode(.inline)
            .fullScreenCover(item: $editing) {
                LayoutEditor(scope: model.scope, mode: $0)
            }
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                        .font(AppFont.wii(16))
                        .tint(Wii.blueDark)
                }
            }
        }
    }
}

/// A settings section's title, in the Wii's typeface and blue.
struct WiiSectionHeader: View {
    let text: LocalizedStringKey

    init(_ text: LocalizedStringKey) { self.text = text }

    var body: some View {
        Text(text)
            .font(AppFont.wii(13))
            .foregroundStyle(Wii.blueText)
            .textCase(nil)
    }
}

/// A settings row's name.
struct WiiRowLabel: View {
    let text: LocalizedStringKey

    init(_ text: LocalizedStringKey) { self.text = text }

    var body: some View {
        Text(text)
            .font(.system(size: 16, weight: .medium))
            .foregroundStyle(Wii.textStrong)
    }
}

extension View {
    /// A form on the Wii Menu's stripes, its rows on white, its controls sky blue.
    func wiiForm() -> some View {
        scrollContentBackground(.hidden)
            .background(WiiStripes().ignoresSafeArea())
            .tint(Wii.blue)
            .environment(\.colorScheme, .light)
    }
}

extension PadMode {
    var title: LocalizedStringKey {
        switch self {
        case .pair: return "Pair"
        case .left: return "Left Joy-Con"
        case .right: return "Right Joy-Con"
        }
    }
}
