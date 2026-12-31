// Subtitles for a video of the library, made here on the Mac: what is said in the sound track that
// is playing, or a translation of it. Dubbed films need this: their own subtitles are translated
// from the original, and say something else than the voices do. Kept on disk once done.
import AVFoundation
import CryptoKit
import Speech
import Translation

struct Cue: Codable { var s: Int, e: Int, t: String }   // ms

actor Falas {
    static let shared = Falas()
    enum State: String { case working, done, language, failed }
    private struct Job { var state = State.working, cues: [Cue] = [] }
    private var jobs: [String: Job] = [:]
    private var last: Task<Void, Never>?      // one video at a time, the newest request first in line after it

    // kind "said": the words of sound track `track`, spoken in `lang`.
    // kind "to": those of `lang`, from the file's own subtitle when it has one, put into `to`
    func get(_ v: Video, track: Int, lang: String, to: String?, from: Int) async -> [String: Any] {
        let said = "\(v.id)-\(Int(v.stamp))-\(v.size)-\(track)-\(lang)"
        let key = to.map { said + "-" + $0 } ?? said
        if jobs[key] == nil || jobs[key]?.state == .failed || jobs[key]?.state == .language {
            if let kept = Self.load(key) { jobs[key] = Job(state: .done, cues: kept) }
            else {
                jobs[key] = Job()
                let before = last
                last = Task(priority: .userInitiated) {
                    await before?.value
                    if let to { await self.translate(v, key, said, track, lang, to) } else { await self.listen(v, key, track, lang) }
                }
            }
        }
        // long enough for the next piece to be ready, instead of being asked over and over
        for _ in 0..<20 where jobs[key]?.state == .working && (jobs[key]?.cues.count ?? 0) <= from { try? await Task.sleep(for: .milliseconds(100)) }
        let j = jobs[key] ?? Job(state: .failed)
        return ["state": j.state.rawValue, "from": from, "cues": j.cues.dropFirst(from).map { [$0.s, $0.e, $0.t] as [Any] }]
    }

    static func languages() async -> [String] { await SpeechTranscriber.installedLocales.map { $0.identifier(.bcp47) } }

    // what macOS can translate without the internet, once the person has the languages
    static func pairs() async -> [[String]] {
        let all = ["pt", "en", "es"]
        var out: [[String]] = []
        for a in all + ["ja"] { for b in all where a != b { if await can(Locale.Language(identifier: a), b) { out.append([a, b]) } } }
        return out
    }

    private func add(_ key: String, _ c: [Cue]) { jobs[key]?.cues += c }

    private func end(_ key: String, _ s: State) {
        jobs[key]?.state = s
        if s == .done, let c = jobs[key]?.cues { try? JSONEncoder().encode(c).write(to: Self.file(key), options: .atomic) }
    }

    // MARK: listening

    private func listen(_ v: Video, _ key: String, _ track: Int, _ lang: String) async {
        guard await Self.languages().contains(lang) else { return end(key, .language) }
        let wav = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".wav")
        defer { try? FileManager.default.removeItem(at: wav) }
        guard await Self.sound(v.url, track, wav), let file = try? AVAudioFile(forReading: wav) else { return end(key, .failed) }
        let said = SpeechTranscriber(locale: Locale(identifier: lang), transcriptionOptions: [], reportingOptions: [], attributeOptions: [.audioTimeRange])
        let analyzer = SpeechAnalyzer(modules: [said], options: .init(priority: .userInitiated, modelRetention: .lingering))
        let read = Task {
            for try await r in said.results {
                self.add(key, Self.cues(r.text.runs.compactMap { run in
                    guard let t = run.audioTimeRange else { return nil }
                    return (String(r.text[run.range].characters), t.start.seconds, t.end.seconds)
                }))
            }
        }
        do {
            if let end = try await analyzer.analyzeSequence(from: file) { try await analyzer.finalizeAndFinish(through: end) } else { await analyzer.cancelAndFinishNow() }
            try await read.value
            end(key, .done)
        } catch { log("falas: \(error)"); read.cancel(); end(key, .failed) }
    }

    // words into lines that can be read: a new one after a pause, a sentence, or two full rows
    static func cues(_ words: [(String, Double, Double)]) -> [Cue] {
        var out: [Cue] = [], text = "", from = 0.0, to = 0.0
        func close() {
            let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty { out.append(Cue(s: Int(from * 1000), e: Int(to * 1000), t: t)) }
            text = ""
        }
        for (w, s, e) in words {
            if !text.isEmpty, s - to > 0.6 || text.count + w.count > 80 || (text.count > 12 && ".?!…".contains(text.trimmingCharacters(in: .whitespaces).last ?? " ")) { close() }
            if text.isEmpty { from = s }
            text += w; to = e
        }
        close()
        return out
    }

    // sound track number `track` as a file the engine reads
    private static func sound(_ u: URL, _ track: Int, _ out: URL) async -> Bool {
        let args = ["-v", "error", "-i", u.path, "-map", "0:a:\(track)", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-y", out.path]
        if await Library.run("ffmpeg", args, limit: 600) != nil { return true }
        let asset = AVURLAsset(url: u)
        guard let tracks = try? await asset.loadTracks(withMediaType: .audio), tracks.indices.contains(track), let r = try? AVAssetReader(asset: asset) else { return false }
        let pcm: [String: Any] = [AVFormatIDKey: kAudioFormatLinearPCM, AVSampleRateKey: 16000, AVNumberOfChannelsKey: 1, AVLinearPCMBitDepthKey: 16,
                                  AVLinearPCMIsFloatKey: false, AVLinearPCMIsBigEndianKey: false, AVLinearPCMIsNonInterleaved: false]
        let o = AVAssetReaderTrackOutput(track: tracks[track], outputSettings: pcm)
        r.add(o)
        guard r.startReading(), let f = try? AVAudioFile(forWriting: out, settings: pcm, commonFormat: .pcmFormatInt16, interleaved: true) else { return false }
        while let s = o.copyNextSampleBuffer() {
            let n = CMSampleBufferGetNumSamples(s)
            guard n > 0, let b = AVAudioPCMBuffer(pcmFormat: f.processingFormat, frameCapacity: AVAudioFrameCount(n)) else { continue }
            b.frameLength = AVAudioFrameCount(n)
            guard CMSampleBufferCopyPCMDataIntoAudioBufferList(s, at: 0, frameCount: Int32(n), into: b.mutableAudioBufferList) == noErr, (try? f.write(from: b)) != nil else { return false }
        }
        return r.status == .completed
    }

    // MARK: another language

    private func translate(_ v: Video, _ key: String, _ said: String, _ track: Int, _ lang: String, _ to: String) async {
        var source = Locale.Language(identifier: lang)
        var lines: [Cue] = []
        // people wrote the file's own subtitles: better to translate from than what a machine heard
        for (code, text) in await Self.written(v) {
            guard code.languageCode != Locale.Language(identifier: to).languageCode, await Self.can(code, to) else { continue }
            source = code; lines = Self.parse(text)
            if !lines.isEmpty { break }
        }
        guard await Self.can(source, to) else { return end(key, .language) }
        if lines.isEmpty {
            if let kept = jobs[said]?.state == .done ? jobs[said]?.cues : Self.load(said) { lines = kept }
            else {
                jobs[said] = Job()
                await listen(v, said, track, lang)
                guard let j = jobs[said], j.state == .done else { return end(key, jobs[said]?.state ?? .failed) }
                lines = j.cues
            }
        }
        let session = TranslationSession(installedSource: source, target: Locale.Language(identifier: to))
        for i in stride(from: 0, to: lines.count, by: 30) {
            let part = Array(lines[i..<min(i + 30, lines.count)])
            guard let r = try? await session.translations(from: part.map { .init(sourceText: $0.t.replacingOccurrences(of: "\n", with: " ")) }), r.count == part.count else { return end(key, .failed) }
            add(key, zip(part, r).map { Cue(s: $0.s, e: $0.e, t: $1.targetText) })
        }
        end(key, .done)
    }

    private static func can(_ from: Locale.Language, _ to: String) async -> Bool {
        await LanguageAvailability().status(from: from, to: Locale.Language(identifier: to)) == .installed
    }

    // subtitles that came with the video, inside it or beside it
    private static func written(_ v: Video) async -> [(Locale.Language, String)] {
        var out: [(Locale.Language, String)] = []
        for u in v.subs { // film.en.srt
            let code = u.deletingPathExtension().pathExtension
            guard (2...5).contains(code.count), let d = try? Data(contentsOf: u) else { continue }
            out.append((Locale.Language(identifier: code), String(data: d, encoding: .utf8) ?? String(data: d, encoding: .windowsCP1252) ?? ""))
        }
        guard let d = await Library.run("ffprobe", ["-v", "error", "-select_streams", "s", "-show_entries", "stream=codec_name:stream_tags=language", "-of", "json", v.url.path]),
              let j = try? JSONSerialization.jsonObject(with: d) as? [String: Any], let all = j["streams"] as? [[String: Any]] else { return out }
        for (i, s) in all.enumerated() {
            guard ["subrip", "ass", "ssa", "mov_text", "webvtt"].contains(s["codec_name"] as? String ?? ""), let l = (s["tags"] as? [String: Any])?["language"] as? String,
                  let t = await Library.run("ffmpeg", ["-v", "error", "-i", v.url.path, "-map", "0:s:\(i)", "-f", "srt", "-"], limit: 120) else { continue }
            out.append((Locale.Language(identifier: l), String(decoding: t, as: UTF8.self)))
        }
        return out
    }

    // srt and vtt
    static func parse(_ text: String) -> [Cue] {
        func ms(_ s: Substring) -> Int? {
            let p = s.trimmingCharacters(in: .whitespaces).split(separator: " ")[0].replacingOccurrences(of: ",", with: ".").split(separator: ":").compactMap { Double($0) }
            return p.count < 2 ? nil : Int(p.reduce(0) { $0 * 60 + $1 } * 1000)
        }
        return text.replacingOccurrences(of: "\r", with: "").components(separatedBy: "\n\n").compactMap { block in
            let l = block.split(separator: "\n")
            guard let i = l.firstIndex(where: { $0.contains("-->") }) else { return nil }
            let t = l[i].replacingOccurrences(of: "-->", with: "|").split(separator: "|")
            guard t.count == 2, let a = ms(t[0]), let b = ms(t[1]) else { return nil }
            let say = l[(i + 1)...].joined(separator: "\n").replacingOccurrences(of: "<[^>]+>|\\{[^}]+\\}", with: "", options: .regularExpression)
            return say.isEmpty ? nil : Cue(s: a, e: b, t: say)
        }
    }

    // MARK: kept

    private static func file(_ key: String) -> URL {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("app.castpro.legendas/falas")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d.appendingPathComponent(key + ".json")
    }
    private static func load(_ key: String) -> [Cue]? { (try? Data(contentsOf: file(key))).flatMap { try? JSONDecoder().decode([Cue].self, from: $0) } }
}
