// CastPro Legendas: listens for the CastPro app on the TV, turns the sound it sends into text
// with the speech engine built into macOS, and sends the words back. Nothing is stored and
// nothing leaves the home network.
import AVFoundation
import AppKit
import SwiftUI
import CommonCrypto
import CryptoKit
import Network
import Speech

let servicePort = ProcessInfo.processInfo.environment["CASTPRO_PORT"].flatMap(UInt16.init) ?? 47100
let sampleRate = 16000.0

func log(_ s: String) { FileHandle.standardError.write(Data((s + "\n").utf8)) }

// MARK: pairing

enum Pairing {
    static var code: String {
        if let c = ProcessInfo.processInfo.environment["CASTPRO_CODE"] { return c }
        if let c = UserDefaults.standard.string(forKey: "code") { return c }
        let c = String(format: "%06d", Int.random(in: 0...999_999))
        UserDefaults.standard.set(c, forKey: "code")
        return c
    }

    // slow on purpose: a six digit code could otherwise be guessed from one proof
    static let key: SymmetricKey = {
        var out = [UInt8](repeating: 0, count: 32)
        let pass = Pairing.code, salt = Array("castpro-captions".utf8)
        CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), pass, pass.utf8.count, salt, salt.count,
                             CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA1), 100_000, &out, out.count)
        return SymmetricKey(data: out)
    }()

    static func proof(_ who: String, tv: String, mac: String) -> String { hex(HMAC<SHA256>.authenticationCode(for: Data("\(who)|\(tv)|\(mac)".utf8), using: key)) }
    static func valid(_ p: String, _ who: String, tv: String, mac: String) -> Bool {
        let want = Array(proof(who, tv: tv, mac: mac).utf8), got = Array(p.utf8)
        return want.count == got.count && zip(want, got).reduce(0) { $0 | ($1.0 ^ $1.1) } == 0
    }
    static func hex<S: Sequence>(_ b: S) -> String where S.Element == UInt8 { b.map { String(format: "%02x", $0) }.joined() }
    static func nonce() -> String { hex(SymmetricKey(size: .bits128).withUnsafeBytes { Array($0) }) }
}

// MARK: speech

// The engine gives each word its own time only in the final text, seconds too late to show it
// in step with the voice. Its guesses come about once a second and grow at the end, so a word
// is placed just before the moment it first turned up, and keeps that place from then on.
struct WordClock {
    struct Word { var text: String, start: Double, end: Double }
    private(set) var words: [Word] = []
    private(set) var lastEnd = -Double.infinity // of the sentence before

    static func plain(_ s: String) -> String { s.lowercased().filter { $0.isLetter || $0.isNumber } }
    private static func length(_ s: String) -> Double { 0.1 + 0.055 * Double(s.count) } // seconds to say it, roughly

    mutating func update(_ text: String, from: Double, to: Double, final: Bool) -> [Word] {
        let new = text.split(whereSeparator: \.isWhitespace).map(String.init).filter { !Self.plain($0).isEmpty }
        let diff = new.map(Self.plain).difference(from: words.map { Self.plain($0.text) })
        var gone = Set<Int>(), came = Set<Int>()
        for c in diff { switch c { case .remove(let i, _, _): gone.insert(i); case .insert(let i, _, _): came.insert(i) } }
        var kept = words.indices.filter { !gone.contains($0) }.map { words[$0] }.makeIterator()
        var out: [Word?] = new.indices.map { i in
            guard !came.contains(i), var w = kept.next() else { return nil }
            w.text = new[i]; return w
        }
        var i = 0
        while i < out.count {
            if out[i] != nil { i += 1; continue }
            var j = i
            while j < out.count, out[j] == nil { j += 1 }
            let lens = new[i..<j].map(Self.length), sum = lens.reduce(0, +)
            let floor = i > 0 ? out[i - 1]!.end : max(from, lastEnd)
            let end = max(floor + 0.02, j < out.count ? out[j]!.start : to - Self.behind)
            var at = max(floor, end - sum)
            let scale = (end - at) / sum
            for k in i..<j { out[k] = Word(text: new[k], start: at, end: at + lens[k - i] * scale); at = out[k]!.end }
            i = j
        }
        let result = out.map { $0! }
        if final { lastEnd = result.last?.end ?? lastEnd; words = [] } else { words = result }
        return result
    }

    private static let behind = 0.25 // the newest word ended about this long before the guess
}

// one TV session: sound in, words out, both in the TV's own clock
actor Recognizer {
    private let transcriber: SpeechTranscriber
    private let analyzer: SpeechAnalyzer
    private let input: AsyncStream<AnalyzerInput>.Continuation
    private let stream: AsyncStream<AnalyzerInput>
    private let format = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: sampleRate, channels: 1, interleaved: true)!
    private let send: @Sendable (Data) -> Void

    private var fed = 0                                   // samples given to the analyzer
    private var anchors: [(sample: Int, pts: Int64)] = []  // where in the TV's clock they belong
    private var lastSound = Date()
    private var tasks: [Task<Void, Never>] = []
    private var guess: SpeechTranscriber.Result?          // newest one not sent yet
    private var clock = WordClock()
    private let debug = ProcessInfo.processInfo.environment["CASTPRO_DEBUG"] != nil

    static func supports(_ lang: String) async -> Bool {
        await SpeechTranscriber.installedLocales.contains { $0.identifier(.bcp47) == lang }
    }

    init(lang: String, send: @escaping @Sendable (Data) -> Void) {
        transcriber = SpeechTranscriber(locale: Locale(identifier: lang), transcriptionOptions: [],
                                        reportingOptions: [.volatileResults, .fastResults], attributeOptions: [.audioTimeRange])
        analyzer = SpeechAnalyzer(modules: [transcriber], options: .init(priority: .userInitiated, modelRetention: .processLifetime))
        (stream, input) = AsyncStream<AnalyzerInput>.makeStream()
        self.send = send
    }

    func start() async throws {
        try await analyzer.prepareToAnalyze(in: format)
        try await analyzer.start(inputSequence: stream)
        tasks.append(Task { [transcriber] in
            do {
                for try await r in transcriber.results { self.publish(r) }
            } catch { log("recognizer: \(error)") }
        })
        // the TV sends nothing while the phone is silent, but the engine needs time to pass
        // before it lets go of the last words
        tasks.append(Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(100))
                self.fillSilence()
            }
        })
    }

    func stop() async {
        tasks.forEach { $0.cancel() }
        input.finish()
        await analyzer.cancelAndFinishNow()
    }

    func feed(pts: Int64, pcm: [Int16]) {
        guard !pcm.isEmpty else { return }
        lastSound = Date()
        anchors.append((fed, pts))
        if anchors.count > 4000 { anchors.removeFirst(2000) }
        push(pcm)
    }

    private func fillSilence() {
        let quiet = Date().timeIntervalSince(lastSound)
        guard fed > 0, quiet > 0.3, quiet < 3 else { return }
        push([Int16](repeating: 0, count: Int(sampleRate / 10)))
    }

    private func push(_ pcm: [Int16]) {
        let b = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(pcm.count))!
        b.frameLength = b.frameCapacity
        pcm.withUnsafeBufferPointer { b.int16ChannelData![0].update(from: $0.baseAddress!, count: pcm.count) }
        fed += pcm.count
        input.yield(AnalyzerInput(buffer: b))
    }

    private func pts(_ seconds: Double) -> Int64 {
        let at = Int(seconds * sampleRate)
        var lo = 0, hi = anchors.count
        while lo < hi { let m = (lo + hi) / 2; if anchors[m].sample <= at { lo = m + 1 } else { hi = m } }
        guard let a = lo > 0 ? anchors[lo - 1] : anchors.first else { return 0 }
        return a.pts + Int64(Double(at - a.sample) / sampleRate * 1e6)
    }

    private func publish(_ r: SpeechTranscriber.Result) {
        if r.isFinal { guess = nil; deliver(r); return }
        // guesses come as bursts that grow word by word: send only the complete one
        let first = guess == nil
        guess = r
        if first {
            Task {
                try? await Task.sleep(for: .milliseconds(20))
                if let g = self.guess { self.guess = nil; self.deliver(g) }
            }
        }
    }

    private func deliver(_ r: SpeechTranscriber.Result) {
        // the TV replaces what lies in from..to: leave the end of the sentence before alone
        let from = max(r.range.start.seconds, clock.lastEnd)
        let words = clock.update(String(r.text.characters), from: from, to: r.range.end.seconds, final: r.isFinal)
        let to = max(r.range.end.seconds, words.last?.end ?? 0)
        if debug, r.isFinal { compare(words, r) }
        let msg: [String: Any] = ["from": pts(from), "to": pts(to), "final": r.isFinal,
                                  "words": words.map { [pts($0.start), pts($0.end), $0.text] as [Any] }]
        if let data = try? JSONSerialization.data(withJSONObject: msg) { send(data) }
    }

    // how far the places given to the words are from the real ones
    private func compare(_ words: [WordClock.Word], _ r: SpeechTranscriber.Result) {
        let real = r.text.runs.compactMap { run -> (String, Double)? in
            guard let t = run.audioTimeRange else { return nil }
            return (WordClock.plain(String(r.text[run.range].characters)), t.start.seconds)
        }.filter { !$0.0.isEmpty }
        guard real.count == words.count else { log("compare: \(words.count) words, \(real.count) times"); return }
        for (w, t) in zip(words, real) { log(String(format: "place %+.2f %@", w.start - t.1, w.text)) }
    }
}

// MARK: network

extension NWConnection {
    func read(_ n: Int) async throws -> Data {
        try await withCheckedThrowingContinuation { c in
            receive(minimumIncompleteLength: n, maximumLength: n) { d, _, _, e in
                if let d, d.count == n { c.resume(returning: d) } else { c.resume(throwing: e ?? NWError.posix(.ECONNRESET)) }
            }
        }
    }
    func readLine() async throws -> [String: Any] {
        var line = Data()
        while line.count < 4096 {
            let b = try await read(1)
            if b[b.startIndex] == 10 { return (try JSONSerialization.jsonObject(with: line)) as? [String: Any] ?? [:] }
            line.append(b)
        }
        throw NWError.posix(.EMSGSIZE)
    }
    func line(_ data: Data) { send(content: data + Data([10]), completion: .contentProcessed { _ in }) }
    func line(_ j: [String: Any]) { if let d = try? JSONSerialization.data(withJSONObject: j) { line(d) } }
}

@MainActor final class Server {
    enum Status { case waiting, on(String), failed(String), missing(String) }
    var onStatus: (Status) -> Void = { _ in }
    private var listener: NWListener?
    private var current: NWConnection?
    private var wrongCodes = 0

    func start() {
        do {
            let tcp = NWProtocolTCP.Options()
            tcp.noDelay = true
            tcp.enableKeepalive = true
            tcp.keepaliveIdle = 20
            let l = try NWListener(using: NWParameters(tls: nil, tcp: tcp), on: NWEndpoint.Port(rawValue: servicePort)!)
            l.service = NWListener.Service(name: "CastPro", type: "_castpro-cc._tcp")
            l.stateUpdateHandler = { s in
                Task { @MainActor in if case .failed(let e) = s { log("listener: \(e)"); self.onStatus(.failed(e.localizedDescription)) } }
            }
            l.newConnectionHandler = { c in Task { @MainActor in self.accept(c) } }
            l.start(queue: .main)
            listener = l
        } catch { onStatus(.failed(error.localizedDescription)) }
    }

    private func accept(_ c: NWConnection) {
        c.start(queue: .global(qos: .userInitiated))
        Task {
            // a stranger that connects and stays silent must not linger
            let deadline = Task { try await Task.sleep(for: .seconds(15)); c.cancel() }
            do {
                let lang = try await handshake(c)
                deadline.cancel()
                if let lang { await session(c, lang) }
            } catch { log("handshake: \(error)") }
            deadline.cancel()
            // let the last answer leave before closing
            try? await Task.sleep(for: .milliseconds(300))
            c.cancel()
        }
    }

    private func handshake(_ c: NWConnection) async throws -> String? {
        let hello = try await c.readLine()
        guard let tv = hello["tv"] as? String, tv.count == 32 else { return nil }
        let mac = Pairing.nonce()
        c.line(["mac": mac, "proof": Pairing.proof("mac", tv: tv, mac: mac)])
        let reply = try await c.readLine()
        if wrongCodes > 0 { try await Task.sleep(for: .seconds(min(wrongCodes, 5))) }
        guard let p = reply["proof"] as? String, Pairing.valid(p, "tv", tv: tv, mac: mac), let lang = reply["lang"] as? String else {
            wrongCodes += 1
            c.line(["status": "code"])
            return nil
        }
        wrongCodes = 0
        guard await Recognizer.supports(lang) else {
            onStatus(.missing(lang))
            c.line(["status": "lang"])
            return nil
        }
        return lang
    }

    private func session(_ c: NWConnection, _ lang: String) async {
        current?.cancel()
        current = c
        let r = Recognizer(lang: lang) { c.line($0) }
        do {
            try await r.start()
            c.line(["status": "ok"])
            onStatus(.on(lang))
            log("session: \(lang)")
            while true {
                let head = try await c.read(12)
                let pts = head.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: 0, as: Int64.self) }
                let n = Int(head.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: 8, as: Int32.self) })
                guard n >= 0, n <= 160_000 else { break }
                if n == 0 { continue }
                let pcm = try await c.read(n * 2).withUnsafeBytes { Array($0.bindMemory(to: Int16.self)) }
                await r.feed(pts: pts, pcm: pcm)
            }
        } catch { log("session ended: \(error.localizedDescription)") }
        await r.stop()
        if current === c { current = nil; onStatus(.waiting) }
    }
}

// MARK: menu bar

// Portuguese unless CASTPRO_LANG=en: the Mac's own language says little about who uses the TV
let pt = ProcessInfo.processInfo.environment["CASTPRO_LANG"] != "en"
func t(_ p: String, _ e: String) -> String { pt ? p : e }

@MainActor final class App: NSObject, NSApplicationDelegate {
    private let server = Server()
    private var item: NSStatusItem!
    private let status = NSMenuItem(title: "", action: nil, keyEquivalent: "")
    private let folder = NSMenuItem(title: "", action: nil, keyEquivalent: "")
    private let videos = LibraryServer()
    private var window: NSWindow?
    private let updates = Atualizador()
    private lazy var info = Info(code: Pairing.code, open: { NSWorkspace.shared.open($0) }, pick: { [weak self] in self?.pickFolder() },
                                 add: { [weak self] in self?.addFolder() }, turn: { [weak self] in self?.turn($0, $1) }, drop: { [weak self] in self?.drop($0) })

    @objc private func showWindow() {
        if window == nil {
            let w = NSWindow(contentViewController: NSHostingController(rootView: Janela(info: info, updates: updates)))
            w.title = "CastPro"
            w.styleMask = [.titled, .closable, .miniaturizable, .fullSizeContentView]
            w.titlebarAppearsTransparent = true
            w.titleVisibility = .hidden
            w.isMovableByWindowBackground = true
            w.isReleasedWhenClosed = false
            w.center()
            window = w
            // keeps the count right while the person drops files in
            Task { [weak self] in
                while let self {
                    if self.window?.isVisible == true { self.info.count = await self.videos.library.count() }
                    try? await Task.sleep(for: .seconds(3))
                }
            }
        }
        NSApp.activate(ignoringOtherApps: true)
        window?.makeKeyAndOrderFront(nil)
    }

    // opened again from the Dock, Finder or Spotlight
    func applicationShouldHandleReopen(_ a: NSApplication, hasVisibleWindows: Bool) -> Bool { showWindow(); return true }

    func applicationDidFinishLaunching(_ n: Notification) {
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        let menu = NSMenu()
        let open = NSMenuItem(title: t("Abrir o CastPro", "Open CastPro"), action: #selector(showWindow), keyEquivalent: "")
        open.target = self
        menu.addItem(open)
        menu.addItem(status)
        menu.addItem(NSMenuItem(title: t("Código para a TV: ", "Code for the TV: ") + Pairing.code, action: nil, keyEquivalent: ""))
        menu.addItem(.separator())
        folder.action = #selector(openFolder)
        folder.target = self
        menu.addItem(folder)
        let pick = NSMenuItem(title: t("Escolher outra pasta de vídeos…", "Choose another video folder…"), action: #selector(pickFolder), keyEquivalent: "o")
        pick.target = self
        menu.addItem(pick)
        menu.addItem(.separator())
        menu.addItem(NSMenuItem(title: t("Encerrar", "Quit"), action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q"))
        item.menu = menu
        server.onStatus = { [weak self] in self?.show($0) }
        show(.waiting)
        server.start()
        share()
        Task { await updates.watch() }
        Task { await videos.start(port: servicePort + 1) }
        // started with the Mac: quietly, with only the icon by the clock and in the Dock
        let e = NSAppleEventManager.shared().currentAppleEvent
        let atLogin = e?.eventID == kAEOpenApplication && e?.paramDescriptor(forKeyword: keyAEPropData)?.enumCodeValue == keyAELaunchedAsLogInItem
        if !atLogin { showWindow() }
    }

    // until the person picks another: a folder of its own to drop videos into
    private static func ownFolder() -> String {
        let u = FileManager.default.urls(for: .moviesDirectory, in: .userDomainMask)[0].appendingPathComponent("CastPro", isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u.path
    }

    @objc private func openFolder() { NSWorkspace.shared.open(main) }

    private let saved = UserDefaults.standard
    private lazy var main = URL(fileURLWithPath: ProcessInfo.processInfo.environment["CASTPRO_FOLDER"] ?? saved.string(forKey: "folder") ?? Self.ownFolder(), isDirectory: true)

    private func share() {
        // a test with a folder of its own leaves the person's list alone
        let extras = ProcessInfo.processInfo.environment["CASTPRO_FOLDER"] != nil ? ProcessInfo.processInfo.environment["CASTPRO_EXTRA"].map { [$0] } ?? [] : saved.stringArray(forKey: "extras") ?? []
        let off = Set(saved.stringArray(forKey: "off") ?? [])
        let all = [main] + extras.filter { $0 != main.path }.map { URL(fileURLWithPath: $0, isDirectory: true) }
        info.folders = all.map { .init(url: $0, main: $0 == main, on: !off.contains($0.path)) }
        info.count = nil
        folder.title = t("Abrir a pasta de vídeos: ", "Open the video folder: ") + main.lastPathComponent
        let on = info.folders.filter(\.on).map { Folder(url: $0.url, main: $0.main) }
        Task { await videos.library.use(on) }
    }

    private func turn(_ u: URL, _ on: Bool) {
        var off = Set(saved.stringArray(forKey: "off") ?? [])
        if on { off.remove(u.path) } else { off.insert(u.path) }
        saved.set(off.sorted(), forKey: "off")
        share()
    }

    private func drop(_ u: URL) {
        saved.set((saved.stringArray(forKey: "extras") ?? []).filter { $0 != u.path }, forKey: "extras")
        turn(u, true)
    }

    private func choose() -> URL? {
        let p = NSOpenPanel()
        p.canChooseDirectories = true
        p.canChooseFiles = false
        p.prompt = t("Mostrar na TV", "Show on the TV")
        p.message = t("Os vídeos desta pasta e das subpastas vão aparecer no CastPro.", "Videos in this folder and its subfolders will appear in CastPro.")
        NSApp.activate(ignoringOtherApps: true)
        return p.runModal() == .OK ? p.url : nil
    }

    @objc private func pickFolder() {
        guard let u = choose() else { return }
        saved.set(u.path, forKey: "folder")
        main = u
        share()
    }

    private func addFolder() {
        guard let u = choose(), u.path != main.path else { return }
        saved.set(((saved.stringArray(forKey: "extras") ?? []).filter { $0 != u.path }) + [u.path], forKey: "extras")
        turn(u, true)
    }

    private func show(_ s: Server.Status) {
        let (icon, text): (String, String) = switch s {
        case .waiting: ("captions.bubble", t("Esperando a TV", "Waiting for the TV"))
        case .on(let l): ("captions.bubble.fill", t("Legendando em ", "Captioning in ") + (l.hasPrefix("pt") ? t("português", "Portuguese") : t("inglês", "English")))
        case .missing(let l): ("exclamationmark.bubble", t("Falta instalar o idioma ", "Language not installed: ") + l)
        case .failed(let e): ("exclamationmark.bubble", t("Erro: ", "Error: ") + e)
        }
        status.title = text
        info.status = text
        info.trouble = icon.hasPrefix("exclamationmark")
        item.button?.image = NSImage(systemSymbolName: icon, accessibilityDescription: "CastPro Legendas")
    }
}

@main enum Main {
    @MainActor static func main() {
        let app = NSApplication.shared
        let delegate = App()
        app.delegate = delegate
        app.setActivationPolicy(.regular)
        withExtendedLifetime(delegate) { app.run() }
    }
}
