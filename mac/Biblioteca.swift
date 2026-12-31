// The folder of videos the person picked, offered to the CastPro app on the TV: a list, a cover
// for each video, and the videos themselves. Read only. A TV gets nothing before proving it
// knows the pairing code, and can only ask for files that are in the list.
import AVFoundation
import AppKit
import CryptoKit
import Network

struct Video {
    let id: String, url: URL, title: String, folder: String
    let size: Int, stamp: Double
    let subs: [URL]
}

struct Folder: Equatable { let url: URL, main: Bool }

actor Library {
    static let types: Set = ["mp4", "m4v", "mov", "mkv", "webm", "ts", "m2ts", "avi", "mpg", "mpeg"]
    private var roots: [Folder] = []
    private var videos: [String: Video] = [:]
    private var lengths: [String: Int] = [:]     // ms, by id
    private var measuring: Task<Void, Never>?
    private var covers: [String: Task<Data?, Never>] = [:]
    private var busy = 0
    private var waiting: [CheckedContinuation<Void, Never>] = []

    func use(_ folders: [Folder]) { guard folders != roots else { return }; roots = folders; videos = [:]; lengths = [:]; measuring?.cancel(); measuring = nil }

    // a TV may still hold the list from before this app was restarted
    func video(_ id: String) -> Video? {
        if videos[id] == nil { _ = list() }
        return videos[id]
    }

    func count() -> Int { Self.scan(roots).count }

    // a folder may be inside another one that is also shared: each file only once
    private static func scan(_ roots: [Folder]) -> [Video] {
        var seen = Set<String>()
        return roots.flatMap { scan($0.url, main: $0.main) }.filter { seen.insert($0.url.standardizedFileURL.path).inserted }
    }

    func list() -> [String: Any] {
        let found = Self.scan(roots)
        videos = Dictionary(found.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        if measuring == nil {
            let missing = found.filter { lengths[$0.id] == nil }
            if !missing.isEmpty {
                measuring = Task {
                    for v in missing where !Task.isCancelled { self.lengths[v.id] = await Self.length(v.url) }
                    if !Task.isCancelled { self.measuring = nil }
                }
            }
        }
        return ["name": roots.map(\.url.lastPathComponent).joined(separator: ", "), "items": found.map { v -> [String: Any] in
            ["id": v.id, "title": v.title, "folder": v.folder, "ms": lengths[v.id] ?? 0, "stamp": Int(v.stamp),
             "subs": v.subs.map { ["name": $0.deletingPathExtension().lastPathComponent, "type": $0.pathExtension.lowercased()] }]
        }]
    }

    private static func scan(_ root: URL, main: Bool) -> [Video] {
        let keys: [URLResourceKey] = [.isRegularFileKey, .fileSizeKey, .contentModificationDateKey]
        guard let walk = FileManager.default.enumerator(at: root, includingPropertiesForKeys: keys,
                                                        options: [.skipsHiddenFiles, .skipsPackageDescendants]) else { return [] }
        let base = root.standardizedFileURL.path
        var files: [URL] = [], subs: [String: [URL]] = [:]
        for case let u as URL in walk {
            let ext = u.pathExtension.lowercased()
            if types.contains(ext) { files.append(u) }
            else if ext == "srt" || ext == "vtt" { subs[u.deletingLastPathComponent().path, default: []].append(u) }
        }
        return files.compactMap { u -> Video? in
            // a link could point outside the folder: only real files are offered
            guard let r = try? u.resourceValues(forKeys: Set(keys)), r.isRegularFile == true else { return nil }
            let path = String(u.standardizedFileURL.path.dropFirst(base.count + 1))
            let name = u.deletingPathExtension().lastPathComponent
            let mine = (subs[u.deletingLastPathComponent().path] ?? []).filter {
                let s = $0.deletingPathExtension().lastPathComponent
                return s == name || s.hasPrefix(name + ".")
            }.sorted { $0.path < $1.path }
            let inside = (path as NSString).deletingLastPathComponent
            let folder = main ? inside : [root.lastPathComponent, inside].filter { !$0.isEmpty }.joined(separator: "/")
            // where each video was left hangs on this id: the main folder's must never change
            let key = main ? path : base + "|" + path
            return Video(id: Pairing.hex(SHA256.hash(data: Data(key.precomposedStringWithCanonicalMapping.utf8)).prefix(10)), url: u,
                         title: name.contains(" ") ? name : name.replacingOccurrences(of: "[._]+", with: " ", options: .regularExpression),
                         folder: folder, size: r.fileSize ?? 0, stamp: r.contentModificationDate?.timeIntervalSince1970 ?? 0, subs: mine)
        }.sorted {
            $0.folder == $1.folder ? $0.url.lastPathComponent.localizedStandardCompare($1.url.lastPathComponent) == .orderedAscending
                : $0.folder.localizedStandardCompare($1.folder) == .orderedAscending
        }
    }

    // MARK: covers and lengths

    private static func tool(_ name: String) -> URL? {
        ["/opt/homebrew/bin/", "/usr/local/bin/"].map { URL(fileURLWithPath: $0 + name) }.first { FileManager.default.isExecutableFile(atPath: $0.path) }
    }

    // macOS itself cannot open mkv and a few others; ffmpeg can, where it is installed
    static func run(_ name: String, _ args: [String], limit seconds: Double = 20) async -> Data? {
        guard let tool = tool(name) else { return nil }
        return await withCheckedContinuation { c in
            DispatchQueue.global(qos: .utility).async {
                let p = Process(), out = Pipe()
                p.executableURL = tool; p.arguments = args
                p.standardOutput = out; p.standardError = FileHandle.nullDevice; p.standardInput = FileHandle.nullDevice
                guard (try? p.run()) != nil else { c.resume(returning: nil); return }
                let limit = DispatchWorkItem { p.terminate() }
                DispatchQueue.global().asyncAfter(deadline: .now() + seconds, execute: limit)
                let d = out.fileHandleForReading.readDataToEndOfFile()
                p.waitUntilExit(); limit.cancel()
                c.resume(returning: p.terminationStatus == 0 && (!d.isEmpty || args.contains("-y")) ? d : nil)
            }
        }
    }

    private static func length(_ u: URL) async -> Int {
        if let d = try? await AVURLAsset(url: u).load(.duration), d.seconds.isFinite, d.seconds > 0 { return Int(d.seconds * 1000) }
        let d = await run("ffprobe", ["-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", u.path])
        return Int((d.flatMap { Double(String(decoding: $0, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)) } ?? 0) * 1000)
    }

    func cover(_ v: Video) async -> Data? {
        let key = "\(v.id)-\(Int(v.stamp))-\(v.size)"
        if let t = covers[key] { return await t.value }
        let t = Task { () -> Data? in
            let store = Self.store.appendingPathComponent(key + ".jpg")
            if let d = try? Data(contentsOf: store) { return d }
            await self.enter()
            let d = await Self.draw(v, known: self.lengths[v.id])
            self.leave()
            if let d { try? d.write(to: store, options: .atomic) }
            return d
        }
        covers[key] = t
        let d = await t.value
        covers[key] = nil // the file on disk serves from here on; a failure may be tried again
        return d
    }

    private static let store: URL = {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("app.castpro.legendas/capas")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()

    // two at a time: a full screen of covers must not take over the Mac
    private func enter() async { if busy < 2 { busy += 1 } else { await withCheckedContinuation { waiting.append($0) } } }
    private func leave() { if waiting.isEmpty { busy -= 1 } else { waiting.removeFirst().resume() } }

    private static func draw(_ v: Video, known: Int?) async -> Data? {
        let base = v.url.deletingPathExtension()
        for ext in ["jpg", "jpeg", "png"] { // the person's own cover wins
            if let i = NSImage(contentsOf: base.appendingPathExtension(ext)), let c = i.cgImage(forProposedRect: nil, context: nil, hints: nil) { return jpeg(c) }
        }
        var ms = known ?? 0
        if ms == 0 { ms = await length(v.url) }
        let at = min(Double(ms) / 1000 * 0.2, 300) // past the opening titles, usually
        let gen = AVAssetImageGenerator(asset: AVURLAsset(url: v.url))
        gen.appliesPreferredTrackTransform = true
        gen.maximumSize = CGSize(width: 640, height: 640)
        if let c = try? await gen.image(at: CMTime(seconds: at, preferredTimescale: 600)).image { return jpeg(c) }
        return await run("ffmpeg", ["-v", "error", "-ss", String(at), "-i", v.url.path, "-frames:v", "1",
                                    "-vf", "scale=640:-2", "-f", "image2pipe", "-c:v", "mjpeg", "-q:v", "4", "-"])
    }

    static func jpeg(_ c: CGImage, width: Double = 640) -> Data? {
        let scale = min(1, width / Double(c.width))
        let w = max(1, Int(Double(c.width) * scale)), h = max(1, Int(Double(c.height) * scale))
        guard let g = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        g.interpolationQuality = .high
        g.draw(c, in: CGRect(x: 0, y: 0, width: w, height: h))
        return g.makeImage().flatMap { NSBitmapImageRep(cgImage: $0).representation(using: .jpeg, properties: [.compressionFactor: 0.8]) }
    }
}

// MARK: http

actor LibraryServer {
    let library = Library()
    private var listener: NWListener?
    private var sessions: [String: String] = [:]   // our nonce -> the TV's
    private var order: [String] = []
    private var wrong = 0
    private var streams = 0
    private var awake: NSObjectProtocol?

    func start(port: UInt16) {
        do {
            let tcp = NWProtocolTCP.Options()
            tcp.noDelay = true
            tcp.enableKeepalive = true
            tcp.keepaliveIdle = 20
            let l = try NWListener(using: NWParameters(tls: nil, tcp: tcp), on: NWEndpoint.Port(rawValue: port)!)
            l.stateUpdateHandler = { if case .failed(let e) = $0 { log("library: \(e)") } }
            l.newConnectionHandler = { c in
                c.start(queue: .global(qos: .userInitiated))
                Task { await self.serve(c) }
            }
            l.start(queue: .global())
            listener = l
        } catch { log("library: \(error)") }
    }

    private struct Request { var path: String, query: [String: String], headers: [String: String] }

    private func serve(_ c: NWConnection) async {
        defer { c.cancel() }
        do {
            while let r = try await Self.head(c) { try await answer(c, r) }
        } catch {}
    }

    // nil when the other side is done or silent for a minute
    private static func head(_ c: NWConnection) async throws -> Request? {
        var got = Data()
        let end = Data("\r\n\r\n".utf8)
        let limit = Task { try await Task.sleep(for: .seconds(60)); c.cancel() }
        defer { limit.cancel() }
        while got.range(of: end) == nil {
            guard got.count < 16_384, let d = try await c.some(8192) else { return nil }
            got.append(d)
        }
        let lines = String(decoding: got, as: UTF8.self).components(separatedBy: "\r\n")
        let first = lines[0].split(separator: " ")
        guard first.count == 3, first[0] == "GET", let u = URLComponents(string: String(first[1])) else { return nil }
        var h: [String: String] = [:]
        for l in lines.dropFirst() {
            guard let i = l.firstIndex(of: ":") else { continue }
            h[l[..<i].lowercased()] = l[l.index(after: i)...].trimmingCharacters(in: .whitespaces)
        }
        return Request(path: u.path, query: Dictionary((u.queryItems ?? []).map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a }), headers: h)
    }

    private func answer(_ c: NWConnection, _ r: Request) async throws {
        if r.path == "/hello" { // we prove we know the code first, as with the captions
            guard let tv = r.query["tv"], tv.count == 32 else { return try await reply(c, 400) }
            let mac = Pairing.nonce()
            sessions[mac] = tv
            order.append(mac)
            if order.count > 64 { sessions[order.removeFirst()] = nil }
            return try await reply(c, json: ["mac": mac, "proof": Pairing.proof("mac", tv: tv, mac: mac)])
        }
        let pass = (r.headers["x-castpro"] ?? "").split(separator: ":").map(String.init)
        guard pass.count == 2, let tv = sessions[pass[0]] else { return try await reply(c, 401) }
        guard Pairing.valid(pass[1], "library", tv: tv, mac: pass[0]) else {
            sessions[pass[0]] = nil // one guess for each greeting, and ever slower
            wrong += 1
            try await Task.sleep(for: .seconds(min(wrong, 5)))
            return try await reply(c, 403)
        }
        wrong = 0
        let part = r.path.split(separator: "/").map(String.init)
        if part == ["list"] { 
            var l = await library.list()
            l["hear"] = await Falas.languages()
            l["turn"] = await Falas.pairs()
            return try await reply(c, json: l)
        }
        if part == ["about"] { return try await reply(c, json: await Sinopses.shared.about(r.query["name"] ?? "", pt: r.query["lang"] == "pt")) }
        if part == ["art"] {
            guard let d = await Sinopses.shared.art(r.query["name"] ?? "") else { return try await reply(c, 404) }
            return try await reply(c, 200, "image/jpeg", d)
        }
        guard part.count >= 2, let v = await library.video(part[1]) else { return try await reply(c, 404) }
        switch part[0] {
        case "cover":
            guard let d = await library.cover(v) else { return try await reply(c, 404) }
            try await reply(c, 200, "image/jpeg", d)
        case "sub":
            guard part.count == 3, let i = Int(part[2]), v.subs.indices.contains(i), let d = try? Data(contentsOf: v.subs[i]) else { return try await reply(c, 404) }
            // old subtitle files are often not UTF-8, which is all the TV reads
            let text = String(data: d, encoding: .utf8) ?? String(data: d, encoding: .windowsCP1252) ?? ""
            try await reply(c, 200, "text/plain; charset=utf-8", Data(text.utf8))
        case "words": // what is said, or its translation; the part after the cues the TV already has
            // these end up in a file name and in arguments
            let ok = [r.query["lang"], r.query["to"]].allSatisfy { ($0 ?? "").range(of: "^[A-Za-z]{0,3}(-[A-Za-z0-9]{2,4})?$", options: .regularExpression) != nil }
            guard ok, let lang = r.query["lang"], !lang.isEmpty, let track = Int(r.query["track"] ?? "0"), (0..<32).contains(track),
                  let from = Int(r.query["from"] ?? "0"), from >= 0 else { return try await reply(c, 400) }
            try await reply(c, json: await Falas.shared.get(v, track: track, lang: lang, to: r.query["to"], from: from))
        case "video": try await stream(c, r, v)
        default: try await reply(c, 404)
        }
    }

    private func reply(_ c: NWConnection, _ code: Int, _ type: String = "text/plain", _ body: Data = Data()) async throws {
        try await c.write(Data("HTTP/1.1 \(code) \(code == 200 ? "OK" : "Error")\r\nContent-Type: \(type)\r\nContent-Length: \(body.count)\r\n\r\n".utf8) + body)
    }
    private func reply(_ c: NWConnection, json: [String: Any]) async throws {
        try await reply(c, 200, "application/json", try JSONSerialization.data(withJSONObject: json))
    }

    private func stream(_ c: NWConnection, _ r: Request, _ v: Video) async throws {
        guard let f = try? FileHandle(forReadingFrom: v.url), let size = try? f.seekToEnd() else { return try await reply(c, 404) }
        defer { try? f.close() }
        var from: UInt64 = 0, to = size
        let range = r.headers["range"]
        if let range { // "bytes=a-" or "bytes=a-b"
            let p = range.replacingOccurrences(of: "bytes=", with: "").split(separator: "-", omittingEmptySubsequences: false)
            guard p.count == 2, let a = UInt64(p[0]), a < size, p[1].isEmpty || (UInt64(p[1]) ?? 0) >= a else {
                return try await c.write(Data("HTTP/1.1 416 Error\r\nContent-Range: bytes */\(size)\r\nContent-Length: 0\r\n\r\n".utf8))
            }
            from = a
            if let b = UInt64(p[1]) { to = min(size, b &+ 1) }
        }
        try await c.write(Data(("HTTP/1.1 \(range == nil ? "200 OK" : "206 Partial Content")\r\nContent-Type: application/octet-stream\r\nAccept-Ranges: bytes\r\n"
            + (range == nil ? "" : "Content-Range: bytes \(from)-\(to - 1)/\(size)\r\n") + "Content-Length: \(to - from)\r\n\r\n").utf8))
        streams += 1
        if awake == nil { awake = ProcessInfo.processInfo.beginActivity(options: .idleSystemSleepDisabled, reason: "CastPro") }
        defer { streams -= 1; rest() }
        try f.seek(toOffset: from)
        while from < to {
            guard let d = try f.read(upToCount: Int(min(to - from, 512 * 1024))), !d.isEmpty else { throw NWError.posix(.EIO) }
            try await c.write(d)
            from += UInt64(d.count)
        }
    }

    // the TV reads ahead and pauses, so allow a while between two reads before the Mac may sleep
    private func rest() {
        Task {
            try? await Task.sleep(for: .seconds(180))
            if self.streams == 0, let a = self.awake { ProcessInfo.processInfo.endActivity(a); self.awake = nil }
        }
    }
}

extension NWConnection {
    func some(_ n: Int) async throws -> Data? {
        try await withCheckedThrowingContinuation { c in
            receive(minimumIncompleteLength: 1, maximumLength: n) { d, _, _, e in
                if let d, !d.isEmpty { c.resume(returning: d) } else if let e { c.resume(throwing: e) } else { c.resume(returning: nil) }
            }
        }
    }
    func write(_ d: Data) async throws {
        try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
            send(content: d, completion: .contentProcessed { e in if let e { c.resume(throwing: e) } else { c.resume() } })
        }
    }
}
