import AppKit
import SwiftUI

@main
struct NXPackerApp: App {
    @NSApplicationDelegateAdaptor(PackerDelegate.self) private var delegate

    var body: some Scene {
        Window("NX Packer", id: "packer") {
            PackerView()
                .environmentObject(delegate.build)
                .environmentObject(delegate.updates)
                .preferredColorScheme(.light)
                .frame(minWidth: 800, minHeight: 550)
        }
        .defaultSize(width: 950, height: 640)
        .commands {
            CommandGroup(replacing: .newItem) {}
            CommandGroup(after: .appInfo) {
                Button("Check for Updates…") { delegate.updates.look(asked: true) }
            }
        }
    }
}

@MainActor
final class PackerDelegate: NSObject, NSApplicationDelegate {
    let build = BuildSession()
    let updates = Updates()

    func applicationDidFinishLaunching(_ notification: Notification) {
        AppFont.registerBundled()
        updates.look()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        guard build.active else { return .terminateNow }
        build.onFinish = { sender.reply(toApplicationShouldTerminate: true) }
        build.cancel()
        return .terminateLater
    }
}
