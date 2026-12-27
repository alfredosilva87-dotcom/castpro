// What a series is about: looked up by its name in TVmaze's public catalogue (tvmaze.com, CC BY-SA),
// kept on this Mac, and put into Portuguese by macOS itself. Only the name of the series leaves the house.
import AppKit
import CryptoKit
import Translation

struct Show: Codable {
    struct Episode: Codable { var s: Int, n: Int, t: String, d: String }
    var name = "", summary = "", year = "", genres: [String] = [], rating = 0.0
    var art: String?
    var episodes: [Episode] = []
    var pt: [String: String] = [:]   // English text -> Portuguese
    var at = Date()
}

actor Sinopses {
    static let shared = Sinopses()
    private var shows: [String: Show?] = [:]
    private var asking: [String: Task<Show?, Never>] = [:]
    private var translating: Set<String> = []
    private var missed: [String: Date] = [:]

    nonisolated static var allowed: Bool {
        get { UserDefaults.standard.object(forKey: "about") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "about") }
    }

    func about(_ name: String, pt: Bool) async -> [String: Any] {
        guard Self.allowed, !name.isEmpty, name.count < 120, let s = await show(name) else { return ["found": false] }
        let ready = pt ? await Self.canTranslate() : false
        if ready { translate(name) }
        func say(_ t: String) -> String { pt ? s.pt[t] ?? t : t }
        return ["found": true, "name": s.name, "summary": say(s.summary), "year": s.year, "rating": s.rating, "art": s.art != nil,
                "genres": s.genres.map { pt ? Self.genres[$0] ?? $0 : $0 }, "more": ready && translating.contains(name),
                "episodes": s.episodes.map { ["s": $0.s, "n": $0.n, "t": say($0.t), "d": say($0.d)] as [String: Any] }]
    }

    func art(_ name: String) async -> Data? {
        guard Self.allowed, let a = await show(name)?.art, let u = URL(string: a) else { return nil }
        let file = Self.file(name, "jpg")
        if let d = try? Data(contentsOf: file) { return d }
        guard let d = await Self.get(u), let i = NSImage(data: d), let c = i.cgImage(forProposedRect: nil, context: nil, hints: nil) else { return nil }
        let j = Library.jpeg(c, width: 1280)
        if let j { try? j.write(to: file, options: .atomic) }
        return j
    }

    // MARK: catalogue

    private func show(_ name: String) async -> Show? {
        if let s = shows[name] ?? nil { return s }
        if let m = missed[name], m.timeIntervalSinceNow > -3600 { return nil }
        if let t = asking[name] { return await t.value }
        let t = Task { () -> Show? in
            let kept = (try? Data(contentsOf: Self.file(name, "json"))).flatMap { try? JSONDecoder().decode(Show.self, from: $0) }
            if let kept, kept.at.timeIntervalSinceNow > -30 * 86_400 { return kept }
            guard var new = await Self.find(name) else { return kept }
            new.pt = kept?.pt ?? [:]
            Self.keep(new, name)
            return new
        }
        asking[name] = t
        let s = await t.value
        asking[name] = nil
        if let s { shows[name] = s } else { missed[name] = Date() }
        return s
    }

    static func plain(_ s: String) -> String {
        s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil).components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
    }

    // another series with a similar name would be worse than none: the name, or one it is also known by, has to be the same
    private static func find(_ name: String) async -> Show? {
        var q = URLComponents(string: "https://api.tvmaze.com/search/shows")!
        q.queryItems = [URLQueryItem(name: "q", value: name)]
        guard let d = await get(q.url!), let l = try? JSONSerialization.jsonObject(with: d) as? [[String: Any]] else { return nil }
        let found = l.compactMap { $0["show"] as? [String: Any] }
        var hit = found.first { plain($0["name"] as? String ?? "") == plain(name) }
        if hit == nil {
            for s in found.prefix(3) {
                guard let id = s["id"] as? Int, let d = await get(URL(string: "https://api.tvmaze.com/shows/\(id)/akas")!),
                      let akas = try? JSONSerialization.jsonObject(with: d) as? [[String: Any]] else { continue }
                if akas.contains(where: { plain($0["name"] as? String ?? "") == plain(name) }) { hit = s; break }
            }
        }
        guard let hit, let id = hit["id"] as? Int else { return nil }
        async let eps = get(URL(string: "https://api.tvmaze.com/shows/\(id)/episodes")!)
        async let pics = get(URL(string: "https://api.tvmaze.com/shows/\(id)/images")!)
        var s = Show()
        s.name = hit["name"] as? String ?? name
        s.summary = text(hit["summary"])
        s.year = String((hit["premiered"] as? String ?? "").prefix(4))
        s.genres = hit["genres"] as? [String] ?? []
        s.rating = (hit["rating"] as? [String: Any])?["average"] as? Double ?? 0
        guard let e = await eps, let list = try? JSONSerialization.jsonObject(with: e) as? [[String: Any]] else { return nil }
        s.episodes = list.map { .init(s: $0["season"] as? Int ?? 0, n: $0["number"] as? Int ?? 0, t: $0["name"] as? String ?? "", d: text($0["summary"])) }
        if let p = await pics, let list = try? JSONSerialization.jsonObject(with: p) as? [[String: Any]] {
            let wide = list.first { $0["type"] as? String == "background" }
            s.art = ((wide?["resolutions"] as? [String: Any])?["original"] as? [String: Any])?["url"] as? String
        }
        return s
    }

    private static func text(_ html: Any?) -> String {
        var t = (html as? String ?? "").replacingOccurrences(of: "</p>\\s*<p>|<br ?/?>", with: " ", options: .regularExpression)
            .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        for (a, b) in ["&quot;": "\"", "&#39;": "'", "&nbsp;": " ", "&lt;": "<", "&gt;": ">", "&amp;": "&"] { t = t.replacingOccurrences(of: a, with: b) }
        t = t.replacingOccurrences(of: "([a-z])\\.([A-Z][a-z])", with: "$1. $2", options: .regularExpression)
        return t.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static let web: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 12
        c.httpAdditionalHeaders = ["User-Agent": "Mozilla/5.0"]
        return URLSession(configuration: c)
    }()

    private static func get(_ u: URL) async -> Data? {
        guard u.scheme == "https", let (d, r) = try? await web.data(from: u), (r as? HTTPURLResponse)?.statusCode == 200, d.count < 20_000_000 else { return nil }
        return d
    }

    private static func file(_ name: String, _ ext: String) -> URL {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("app.castpro.legendas/sinopses")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d.appendingPathComponent(Pairing.hex(SHA256.hash(data: Data(plain(name).utf8)).prefix(10)) + "." + ext)
    }

    private static func keep(_ s: Show, _ name: String) { try? JSONEncoder().encode(s).write(to: file(name, "json"), options: .atomic) }

    // MARK: Portuguese

    static let from = Locale.Language(identifier: "en"), to = Locale.Language(identifier: "pt-BR")

    static func canTranslate() async -> Bool { await LanguageAvailability().status(from: from, to: to) == .installed }

    private func translate(_ name: String) {
        guard !translating.contains(name), let s = shows[name] ?? nil else { return }
        var seen = Set(s.pt.keys)
        let todo = ([s.summary] + s.episodes.flatMap { [$0.t, $0.d] }).filter { !$0.isEmpty && seen.insert($0).inserted }
        guard !todo.isEmpty else { return }
        translating.insert(name)
        Task(priority: .utility) {
            let session = TranslationSession(installedSource: Self.from, target: Self.to)
            for i in stride(from: 0, to: todo.count, by: 40) {
                let part = todo[i..<min(i + 40, todo.count)]
                guard let r = try? await session.translations(from: part.map { .init(sourceText: $0) }) else { break }
                self.add(name, Dictionary(r.map { ($0.sourceText, $0.targetText) }, uniquingKeysWith: { a, _ in a }))
            }
            self.translating.remove(name)
        }
    }

    private func add(_ name: String, _ new: [String: String]) {
        guard var s = shows[name] ?? nil else { return }
        s.pt.merge(new) { _, b in b }
        shows[name] = s
        Self.keep(s, name)
    }

    private static let genres = ["Action": "Ação", "Adventure": "Aventura", "Anime": "Anime", "Children": "Infantil", "Comedy": "Comédia", "Crime": "Crime",
        "Drama": "Drama", "Family": "Família", "Fantasy": "Fantasia", "History": "História", "Horror": "Terror", "Legal": "Tribunal", "Medical": "Medicina",
        "Music": "Música", "Mystery": "Mistério", "Nature": "Natureza", "Romance": "Romance", "Science-Fiction": "Ficção científica", "Sports": "Esportes",
        "Supernatural": "Sobrenatural", "Thriller": "Suspense", "Travel": "Viagem", "War": "Guerra", "Western": "Faroeste", "Food": "Culinária", "Espionage": "Espionagem"]
}
