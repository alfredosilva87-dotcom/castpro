// New versions of this app, from the same page the TV app gets its own. Only on the person's click.
import AppKit
import CryptoKit

@MainActor final class Atualizador: ObservableObject {
    enum State: Equatable { case unknown, checking, latest, noAnswer, available(String), downloading(String), failed(String), move }
    @Published var state = State.unknown
    static let installed = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
    #if TESTE
    private static let base = Bundle.main.infoDictionary?["CastProBase"] as? String ?? ""
    #else
    private static let base = "https://github.com/alfredosilva87-dotcom/castpro/releases"
    #endif

    // now and then on its own account; quiet when there is nothing to say
    func watch() async {
        #if TESTE
        if ProcessInfo.processInfo.environment["CASTPRO_AUTO"] != nil { await check(); if case .available(let v) = state { await install(v) }; log("update state: \(state)"); return }
        #endif
        while !Task.isCancelled { await check(quiet: true); try? await Task.sleep(for: .seconds(12 * 3600)) }
    }

    func check(quiet: Bool = false) async {
        switch state { case .checking, .downloading: return; default: break }
        let before = state
        if !quiet { state = .checking }
        var r = URLRequest(url: URL(string: Self.base + "/latest")!, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
        r.httpMethod = "HEAD"
        // the page sends to …/tag/v1.9.1
        let v = (try? await URLSession.shared.data(for: r))?.1.url?.lastPathComponent
        guard let v, v.range(of: #"^v\d+(\.\d+){1,3}$"#, options: .regularExpression) != nil else { state = quiet ? before : .noAnswer; return }
        let found = String(v.dropFirst())
        state = Self.newer(found, Self.installed) ? .available(found) : .latest
    }

    nonisolated static func newer(_ a: String, _ b: String) -> Bool { a.compare(b, options: .numeric) == .orderedDescending }

    func install(_ version: String) async {
        let here = Bundle.main.bundleURL
        // opened straight from the download, macOS runs a hidden read-only copy
        guard !here.path.contains("/AppTranslocation/"), FileManager.default.isWritableFile(atPath: here.deletingLastPathComponent().path) else { state = .move; return }
        state = .downloading(version)
        do {
            try await Self.replace(here, with: version)
            let p = Process()
            p.executableURL = URL(fileURLWithPath: "/bin/sh")
            p.arguments = ["-c", "while kill -0 \"$1\" 2>/dev/null; do sleep 0.2; done; exec /usr/bin/open \"$2\"", "sh", String(getpid()), here.path]
            try p.run()
            NSApp.terminate(nil)
        } catch { log("update: \(error)"); state = .failed(version) }
    }

    private struct Bad: Error { let why: String }

    nonisolated private static func replace(_ here: URL, with version: String) async throws {
        let from = await base + "/download/v" + version + "/"
        let (sums, _) = try await URLSession.shared.data(from: URL(string: from + "SHA256.txt")!)
        let line = String(decoding: sums, as: UTF8.self).split(separator: "\n").map { $0.split(separator: " ") }.first { $0.count == 2 && $0[1] == "CastPro-Mac.zip" }
        guard let want = line?.first else { throw Bad(why: "no checksum") }
        let (file, answer) = try await URLSession.shared.download(from: URL(string: from + "CastPro-Mac.zip")!)
        guard (answer as? HTTPURLResponse)?.statusCode == 200 else { throw Bad(why: "not there") }
        let got = SHA256.hash(data: try Data(contentsOf: file)).map { String(format: "%02x", $0) }.joined()
        guard got == want.lowercased() else { throw Bad(why: "damaged on the way") }

        let fm = FileManager.default
        let room = try fm.url(for: .itemReplacementDirectory, in: .userDomainMask, appropriateFor: here, create: true)
        defer { try? fm.removeItem(at: room) }
        try run("/usr/bin/ditto", "-x", "-k", file.path, room.path)
        guard let app = try fm.contentsOfDirectory(at: room, includingPropertiesForKeys: nil).first(where: { $0.pathExtension == "app" }),
              let info = NSDictionary(contentsOf: app.appendingPathComponent("Contents/Info.plist")),
              info["CFBundleIdentifier"] as? String == Bundle.main.bundleIdentifier, info["CFBundleShortVersionString"] as? String == version
        else { throw Bad(why: "not this app") }
        try run("/usr/bin/codesign", "--verify", "--deep", "--strict", app.path)
        _ = try fm.replaceItemAt(here, withItemAt: app)
    }

    nonisolated private static func run(_ tool: String, _ args: String...) throws {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: tool); p.arguments = args
        try p.run(); p.waitUntilExit()
        if p.terminationStatus != 0 { throw Bad(why: tool) }
    }
}
