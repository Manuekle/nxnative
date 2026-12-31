import SwiftUI

@main
struct NXPadApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var model = AppModel()

    init() {
        AppFont.registerBundled()
        // Version 2 brought the Wii look: a controller left on an older default colour gets the Wii one, once
        let defaults = UserDefaults.standard
        if defaults.integer(forKey: "uiVersion") < 2 {
            defaults.set(PadTheme.defaultID, forKey: SettingsKey.theme)
            defaults.set(2, forKey: "uiVersion")
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .preferredColorScheme(.light)
                .tint(Wii.blue)
        }
    }
}

/// Which way the screen may turn: sideways, but for an upright Joy-Con, which stands up, and not at all while the player holds the
/// controller (AppModel.steady).
final class AppDelegate: NSObject, UIApplicationDelegate {
    private static var turns: UIInterfaceOrientationMask = .landscape

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.turns
    }

    static func stand(_ upright: Bool, steady: Bool) {
        let now = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first?.effectiveGeometry.interfaceOrientation
        let new: UIInterfaceOrientationMask = switch now {
        case _ where upright: .portrait
        case .landscapeLeft where steady: .landscapeLeft
        case .landscapeRight where steady: .landscapeRight
        default: .landscape   // it may turn, or has yet to lie down
        }
        guard new != turns else { return }
        turns = new
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows {
                var top = window.rootViewController
                while let c = top {
                    c.setNeedsUpdateOfSupportedInterfaceOrientations()
                    top = c.presentedViewController
                }
            }
            scene.requestGeometryUpdate(.iOS(interfaceOrientations: new))
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ZStack {
            switch model.screen {
            case .connect:
                ConnectView()
                    .transition(.opacity)
            case .controller:
                ControllerScreen()
                    .transition(.opacity)
            }
        }
        .background(OrientationReader {
            model.setOrientation($0)
            AppDelegate.stand(model.upright, steady: model.steady)
        })
        .animation(.easeInOut(duration: 0.2), value: model.screen)
        .onChange(of: model.upright) { _, upright in AppDelegate.stand(upright, steady: model.steady) }
        .onChange(of: model.steady) { _, steady in AppDelegate.stand(model.upright, steady: steady) }
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
        .onChange(of: scenePhase) { _, phase in
            model.scenePhaseChanged(phase)
        }
        // The Mac's QR code, scanned with the Camera app: nxpad://pair?…
        .onOpenURL { url in
            model.pair(url: url)
        }
        .sheet(isPresented: Binding(get: { model.showPairing }, set: { shown in
            model.showPairing = shown
            if !shown { model.cancelPairing() }
        })) {
            PairView()
        }
    }
}
