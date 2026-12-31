import AppKit
import CryptoKit
import SwiftUI

/// A version of NX Packer on GitHub: its disk image, and what that file must be.
struct Release: Equatable, Sendable {
    let version: String
    let image: URL
    let size: Int64
    let sha256: String

    static let repository = "https://github.com/Manuekle/nxnative"

    /// The nxnative source released with it, which it builds games from.
    var source: URL { URL(string: Self.repository + "/archive/refs/tags/nx-packer-v\(version).zip")! }

    /// The newest one in GitHub's list of releases, which has NX Pad's too.
    static func newest(in list: Data) throws -> Release? {
        struct Entry: Decodable {
            struct Asset: Decodable { let name: String; let size: Int64; let digest: String?; let browser_download_url: String }
            let tag_name: String, draft: Bool, prerelease: Bool, assets: [Asset]
        }
        return try JSONDecoder().decode([Entry].self, from: list).compactMap { entry -> Release? in
            guard !entry.draft, !entry.prerelease, let tag = entry.tag_name.wholeMatch(of: #/nx-packer-v(\d+\.\d+\.\d+)/#) else { return nil }
            let version = String(tag.1)
            guard let asset = entry.assets.first(where: { $0.name == "NX-Packer-\(version)-macOS-arm64.dmg" }), asset.size > 0,
                  let digest = asset.digest?.wholeMatch(of: #/sha256:([0-9a-f]{64})/#),
                  asset.browser_download_url.hasPrefix(repository + "/releases/download/"),
                  let image = URL(string: asset.browser_download_url) else { return nil }
            return Release(version: version, image: image, size: asset.size, sha256: String(digest.1))
        }.max { $1.isNewer(than: $0.version) }
    }

    func isNewer(than other: String) -> Bool { other.compare(version, options: .numeric) == .orderedAscending }
}

/// Newer versions of NX Packer: found on GitHub when the app opens, downloaded and checked when the player says so, and put in this app's
/// place. The source comes along when the one in use is a release's unzipped folder; a git checkout is its owner's to pull.
@MainActor
final class Updates: ObservableObject {
    enum State: Equatable {
        case idle, looking, current
        case found(Release)
        case loading(Release, String)
        /// This copy cannot be replaced from inside: the disk image is open in the Finder.
        case byHand(Release)
        case failed(String, Release?)
    }

    struct Problem: LocalizedError {
        let errorDescription: String?
        init(_ text: String) { errorDescription = text }
    }

    /// Gives a file with what an address answers, and tells how much of it is here (0 to 1) where that is known.
    typealias Fetch = @Sendable (URL, @escaping @Sendable (Double) -> Void) async throws -> URL

    nonisolated static let releases = URL(string: "https://api.github.com/repos/Manuekle/nxnative/releases?per_page=100")!
    nonisolated static let bundleID = "org.nxnative.packer"

    @Published private(set) var state = State.idle
    /// How much of the disk image is here; nil when that is not known.
    @Published private(set) var share: Double?
    /// There is something to say: a newer version, or the answer to what the player asked.
    @Published private(set) var shown = false

    /// The app is about to be replaced, which would stop a build.
    var installing: Bool { if case .loading = state { true } else { false } }

    let version: String
    private let app: URL
    private let fetch: Fetch
    private var job: Task<Void, Never>?

    init(version: String = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "",
         app: URL = Bundle.main.bundleURL, fetch: @escaping Fetch = Updates.fromWeb) {
        self.version = version
        self.app = app
        self.fetch = fetch
    }

    /// By itself when the app opens, and silent then unless a newer version is out; or because the player `asked`.
    func look(asked: Bool = false) {
        if asked { shown = true }
        switch state {
        case .looking, .loading: return
        default: break
        }
        if asked { state = .looking }
        job = Task {
            do {
                let answer = try await fetch(Self.releases) { _ in }
                defer { try? FileManager.default.removeItem(at: answer) }
                if let release = try Release.newest(in: Data(contentsOf: answer)), release.isNewer(than: version) {
                    state = .found(release)
                    shown = true
                } else {
                    state = .current
                }
            } catch {
                if state == .looking { state = .failed(String(localized: "GitHub did not answer. Check that this Mac is on the internet."), nil) }
            }
        }
    }

    /// Downloads and installs `release`; `then` runs once it is in place, to open it.
    func install(_ release: Release, checkout: URL?, then: @escaping @MainActor (URL) -> Void = Updates.reopen) {
        share = 0
        state = .loading(release, String(localized: "Downloading NX Packer \(release.version)"))
        job = Task {
            let folder = FileManager.default.temporaryDirectory.appending(path: "NXPacker-" + UUID().uuidString)
            defer { try? FileManager.default.removeItem(at: folder) }
            do {
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let image = folder.appending(path: release.image.lastPathComponent)
                try FileManager.default.moveItem(at: try await fetch(release.image) { part in Task { @MainActor in if self.share != nil { self.share = part } } }, to: image)
                try await Self.check(image, release)
                share = nil
                if let checkout, Self.isUnzipped(checkout) {
                    state = .loading(release, String(localized: "Downloading the source it builds with"))
                    let zip = try await fetch(release.source) { _ in }
                    defer { try? FileManager.default.removeItem(at: zip) }
                    let source = try await Self.unzip(zip, beside: checkout)
                    UserDefaults.standard.set(source.path, forKey: "checkoutPath")
                }
                try Task.checkCancellation()
                state = .loading(release, String(localized: "Installing"))
                guard Self.canReplace(app) else {
                    let kept = try FileManager.default.url(for: .downloadsDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
                        .appending(path: image.lastPathComponent)
                    try? FileManager.default.removeItem(at: kept)
                    try FileManager.default.moveItem(at: image, to: kept)
                    NSWorkspace.shared.open(kept)
                    state = .byHand(release)
                    return
                }
                try await Self.replace(app, from: image, version: release.version)
                then(app)
            } catch is CancellationError {
                state = .found(release)
            } catch let error as URLError {
                state = error.code == .cancelled ? .found(release) : .failed(String(localized: "GitHub did not answer. Check that this Mac is on the internet."), release)
            } catch {
                state = .failed(error.localizedDescription, release)
            }
        }
    }

    func cancel() { job?.cancel() }

    /// Not now. A version that was found is offered again when the app opens the next time.
    func close() { shown = false }

    // MARK: Steps

    nonisolated static let fromWeb: Fetch = { url, progress in
        final class Watch: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
            let progress: @Sendable (Double) -> Void
            var observation: NSKeyValueObservation?
            init(_ progress: @escaping @Sendable (Double) -> Void) { self.progress = progress }
            func urlSession(_ session: URLSession, didCreateTask task: URLSessionTask) {
                observation = task.progress.observe(\.fractionCompleted) { [progress] now, _ in progress(now.fractionCompleted) }
            }
        }
        let (file, answer) = try await URLSession.shared.download(for: URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData), delegate: Watch(progress))
        guard (answer as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        return file
    }

    nonisolated static func check(_ image: URL, _ release: Release) async throws {
        let data = try Data(contentsOf: image, options: .mappedIfSafe)
        guard data.count == release.size, SHA256.hash(data: data).map({ String(format: "%02x", $0) }).joined() == release.sha256 else {
            throw Problem(String(localized: "The download did not arrive whole."))
        }
    }

    /// The folder of a release's Source ZIP, not a clone or a worktree (whose .git is a file).
    nonisolated static func isUnzipped(_ checkout: URL) -> Bool {
        !FileManager.default.fileExists(atPath: checkout.appending(path: ".git").path)
    }

    /// The source, in a folder of its own beside the one in use, which stays: a virtual environment may be in it.
    nonisolated static func unzip(_ zip: URL, beside checkout: URL) async throws -> URL {
        let files = FileManager.default
        let part = checkout.deletingLastPathComponent().appending(path: ".nxnative-" + UUID().uuidString)
        defer { try? files.removeItem(at: part) }
        try run("/usr/bin/ditto", "-x", "-k", zip.path, part.path)
        guard let root = try files.contentsOfDirectory(at: part, includingPropertiesForKeys: nil)
            .first(where: { files.isReadableFile(atPath: $0.appending(path: BuildRequest.script).path) }) else {
            throw Problem(String(localized: "The source has no packing script."))
        }
        let place = checkout.deletingLastPathComponent().appending(path: root.lastPathComponent)
        // There from an earlier try, whole: it got its name only after it was unpacked
        if !files.isReadableFile(atPath: place.appending(path: BuildRequest.script).path) { try files.moveItem(at: root, to: place) }
        return place
    }

    /// False for a copy macOS runs from a read-only place of its own, or one in a folder that takes an administrator.
    nonisolated static func canReplace(_ app: URL) -> Bool {
        app.pathExtension == "app" && !app.path.contains("/AppTranslocation/")
            && FileManager.default.isWritableFile(atPath: app.path)
            && FileManager.default.isWritableFile(atPath: app.deletingLastPathComponent().path)
    }

    nonisolated static func replace(_ app: URL, from image: URL, version: String) async throws {
        let files = FileManager.default
        let volume = image.deletingLastPathComponent().appending(path: "volume")
        try files.createDirectory(at: volume, withIntermediateDirectories: true)
        try run("/usr/bin/hdiutil", "attach", "-quiet", "-readonly", "-nobrowse", "-noautoopen", "-mountpoint", volume.path, image.path)
        defer { try? run("/usr/bin/hdiutil", "detach", "-quiet", "-force", volume.path) }
        // Beside the app, so that taking its place is one rename
        let new = app.deletingLastPathComponent().appending(path: ".NX Packer-\(UUID().uuidString).app")
        defer { try? files.removeItem(at: new) }
        try run("/usr/bin/ditto", volume.appending(path: "NX Packer.app").path, new.path)
        let info = NSDictionary(contentsOf: new.appending(path: "Contents/Info.plist"))
        guard info?["CFBundleIdentifier"] as? String == bundleID, info?["CFBundleShortVersionString"] as? String == version else {
            throw Problem(String(localized: "The disk image does not hold NX Packer \(version)."))
        }
        try run("/usr/bin/codesign", "--verify", "--deep", "--strict", new.path)
        _ = try files.replaceItemAt(app, withItemAt: new)
    }

    /// Opens the app again once this process has ended.
    static func reopen(_ app: URL) {
        let helper = Process()
        helper.executableURL = URL(fileURLWithPath: "/bin/sh")
        helper.arguments = ["-c", "while kill -0 \"$0\" 2>/dev/null; do sleep 0.2; done; open \"$1\"", String(ProcessInfo.processInfo.processIdentifier), app.path]
        try? helper.run()
        NSApplication.shared.terminate(nil)
    }

    nonisolated private static func run(_ tool: String, _ arguments: String...) throws {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: tool)
        process.arguments = arguments
        process.standardOutput = FileHandle.nullDevice
        process.standardError = FileHandle.nullDevice
        try process.run()
        process.waitUntilExit()
        guard process.terminationStatus == 0 else { throw Problem(String(localized: "\(URL(fileURLWithPath: tool).lastPathComponent) stopped with code \(process.terminationStatus).")) }
    }
}

/// What there is to say about a newer version, above the game's cards.
struct UpdatePanel: View {
    @EnvironmentObject private var updates: Updates
    let checkout: URL?
    /// A build is running: it needs this app until it ends.
    let busy: Bool

    var body: some View {
        HStack(spacing: 12) {
            WiiIconBadge(systemName: "arrow.down.circle", size: 34).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: title).font(AppFont.wii(15)).foregroundStyle(Wii.textStrong)
                if let detail { Text(verbatim: detail).font(.callout).foregroundStyle(Wii.muted) }
                if case .loading = updates.state {
                    if let share = updates.share { ProgressView(value: share) } else { ProgressView().progressViewStyle(.linear) }
                }
            }
            Spacer(minLength: 0)
            buttons
        }
        .tint(Wii.blueDark)
        .padding(16)
        .frame(maxWidth: .infinity)
        .wiiPanel(radius: 19)
    }

    private var title: String {
        switch updates.state {
        case .idle, .looking: String(localized: "Looking for a newer version…")
        case .current: String(localized: "NX Packer \(updates.version) is the latest version")
        case let .found(release): String(localized: "NX Packer \(release.version) is out")
        case let .loading(_, step): step
        case let .byHand(release): String(localized: "NX Packer \(release.version) is in Downloads")
        case .failed: String(localized: "The update did not work")
        }
    }

    private var detail: String? {
        switch updates.state {
        case .found:
            if busy { return String(localized: "You have \(updates.version). It can be installed when the build ends.") }
            guard let checkout else { return String(localized: "You have \(updates.version).") }
            return Updates.isUnzipped(checkout) ? String(localized: "You have \(updates.version). The source it builds with comes along.")
                                                : String(localized: "You have \(updates.version). Your nxnative folder is a git checkout: pull it yourself.")
        case .byHand: return String(localized: "Quit NX Packer, drag the new one from the window that opened to Applications, and open it.")
        case let .failed(message, _): return message
        default: return nil
        }
    }

    @ViewBuilder private var buttons: some View {
        switch updates.state {
        case .loading:
            Button("Cancel", action: updates.cancel).buttonStyle(WiiButtonStyle(compact: true))
        case let .found(release):
            Button("Later", action: updates.close).buttonStyle(WiiButtonStyle(compact: true))
            Button("Update") { updates.install(release, checkout: checkout) }.buttonStyle(WiiButtonStyle(kind: .primary, compact: true)).disabled(busy)
        case let .failed(_, release):
            Button("Close", action: updates.close).buttonStyle(WiiButtonStyle(compact: true))
            Button("Try Again") { if let release { updates.install(release, checkout: checkout) } else { updates.look(asked: true) } }
                .buttonStyle(WiiButtonStyle(kind: .primary, compact: true)).disabled(busy)
        default:
            Button("Close", action: updates.close).buttonStyle(WiiButtonStyle(compact: true))
        }
    }
}
