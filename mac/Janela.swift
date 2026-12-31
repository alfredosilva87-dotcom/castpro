// The window: what the TV needs to know, and where the videos go.
import AppKit
import ServiceManagement
import SwiftUI
import Translation

@MainActor final class Info: ObservableObject {
    @Published var status = ""
    @Published var trouble = false
    struct Shared: Identifiable { let url: URL, main: Bool; var on: Bool; var id: String { url.path } }
    @Published var folders: [Shared] = []
    @Published var awake = UserDefaults.standard.bool(forKey: "awake") { didSet { UserDefaults.standard.set(awake, forKey: "awake"); keepAwake() } }
    @Published var atLogin = SMAppService.mainApp.status == .enabled
    private var activity: NSObjectProtocol?

    // the screen may go dark, the Mac itself stays on
    func keepAwake() {
        if awake, activity == nil { activity = ProcessInfo.processInfo.beginActivity(options: .idleSystemSleepDisabled, reason: "CastPro") }
        else if !awake, let a = activity { ProcessInfo.processInfo.endActivity(a); activity = nil }
    }

    func login(_ on: Bool) {
        do { if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() } } catch { log("login: \(error)") }
        atLogin = SMAppService.mainApp.status == .enabled
        if on, !atLogin { SMAppService.openSystemSettingsLoginItems() } // macOS wants the person's own yes
    }
    @Published var count: Int?
    @Published var about = Sinopses.allowed { didSet { Sinopses.allowed = about } }
    @Published var translated: Bool?
    let code: String
    let open: (URL) -> Void, pick: () -> Void, add: () -> Void, turn: (URL, Bool) -> Void, drop: (URL) -> Void
    init(code: String, open: @escaping (URL) -> Void, pick: @escaping () -> Void, add: @escaping () -> Void, turn: @escaping (URL, Bool) -> Void, drop: @escaping (URL) -> Void) {
        self.code = code; self.open = open; self.pick = pick; self.add = add; self.turn = turn; self.drop = drop
        keepAwake()
    }
}

struct Janela: View {
    @ObservedObject var info: Info
    @ObservedObject var updates: Atualizador
    @State private var language: TranslationSession.Configuration?
    private let mint = Color(red: 0.12, green: 0.89, blue: 0.71)

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 14) {
                Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 64, height: 64)
                VStack(alignment: .leading, spacing: 4) {
                    (Text("Cast").foregroundColor(.white) + Text("Pro").foregroundColor(mint)).font(.system(size: 26, weight: .bold))
                    HStack(spacing: 7) {
                        Circle().fill(info.trouble ? Color.orange : mint).frame(width: 8, height: 8)
                        Text(info.status).foregroundStyle(.white.opacity(0.8))
                    }
                }
            }
            if case .available(let v) = updates.state { offer(v, t("Saiu a versão \(v)", "Version \(v) is out")) }
            if case .failed(let v) = updates.state { offer(v, t("Não deu para atualizar. Tente de novo.", "The update did not work. Try again.")) }
            if case .downloading = updates.state { note(t("Baixando… o CastPro fecha e abre sozinho.", "Downloading… CastPro closes and opens again by itself.")) }
            if updates.state == .move { note(t("Primeiro arraste o CastPro Legendas para a pasta Aplicativos e abra por lá.", "First drag CastPro Legendas into the Applications folder and open it from there.")) }
            box {
                Text(t("Código para digitar na TV", "Code to type on the TV")).foregroundStyle(.white.opacity(0.65))
                Text(info.code).font(.system(size: 38, weight: .bold, design: .monospaced)).kerning(8).textSelection(.enabled)
            }
            box {
                Text(t("O que a TV pode ver", "What the TV can see")).foregroundStyle(.white.opacity(0.65))
                ForEach(info.folders) { f in
                    HStack(spacing: 10) {
                        Toggle("", isOn: Binding(get: { f.on }, set: { info.turn(f.url, $0) })).labelsHidden().toggleStyle(.switch).controlSize(.small).tint(mint)
                            .accessibilityLabel(f.url.lastPathComponent)
                        Text(f.url.lastPathComponent).font(.system(size: 15, weight: .semibold)).lineLimit(1).truncationMode(.middle).opacity(f.on ? 1 : 0.5).help(f.url.path)
                        Spacer()
                        Button { info.open(f.url) } label: { Image(systemName: "folder") }.buttonStyle(.borderless).help(t("Abrir a pasta", "Open the folder"))
                        if !f.main { Button { info.drop(f.url) } label: { Image(systemName: "xmark.circle") }.buttonStyle(.borderless)
                            .help(t("Tirar da lista (os arquivos ficam no Mac)", "Take off the list (the files stay on the Mac)")) }
                    }
                }
                if let n = info.count {
                    Text(n == 0 ? t("Nenhum vídeo ainda. Arraste os seus para uma das pastas.", "No videos yet. Drag yours into one of the folders.")
                         : n == 1 ? t("1 vídeo aparece na TV", "1 video shows on the TV") : t("\(n) vídeos aparecem na TV", "\(n) videos show on the TV"))
                        .foregroundStyle(.white.opacity(0.8))
                }
                HStack {
                    Button(t("Adicionar pasta…", "Add a folder…"), action: info.add).buttonStyle(.borderedProminent).tint(Color(red: 0.05, green: 0.52, blue: 0.43))
                    Button(t("Trocar a principal…", "Change the main one…"), action: info.pick)
                }.padding(.top, 4)
            }
            box {
                Toggle(t("Buscar sinopses das séries", "Look up what series are about"), isOn: $info.about).toggleStyle(.switch).tint(mint)
                Text(t("Só o nome da série é enviado, para o catálogo público TVmaze.", "Only the name of the series is sent, to the public catalogue TVmaze."))
                    .font(.callout).foregroundStyle(.white.opacity(0.65)).fixedSize(horizontal: false, vertical: true)
                if info.about, info.translated == false {
                    Button(t("Traduzir para português…", "Translate into Portuguese…")) {
                        if language == nil { language = .init(source: Sinopses.from, target: Sinopses.to) } else { language?.invalidate() }
                    }.padding(.top, 4)
                }
            }
            box {
                Toggle(t("Funcionar com a tela do Mac apagada", "Work with the Mac's screen off"), isOn: $info.awake)
                Toggle(t("Abrir sozinho quando o Mac ligar", "Open by itself when the Mac starts"), isOn: Binding(get: { info.atLogin }, set: { info.login($0) }))
            }.toggleStyle(.switch).controlSize(.small).tint(mint)
            Text(t("Deixe o CastPro aberto enquanto usa a TV. Pode fechar esta janela: ele continua funcionando.",
                   "Keep CastPro open while you use the TV. You can close this window: it goes on working."))
                .font(.callout).foregroundStyle(.white.opacity(0.65)).fixedSize(horizontal: false, vertical: true)
            HStack {
                Text(t("Versão ", "Version ") + Atualizador.installed)
                Spacer()
                switch updates.state {
                case .checking: Text(t("Procurando…", "Checking…"))
                case .latest: Text(t("Você já tem a mais nova", "You have the newest"))
                case .noAnswer: Text(t("Sem resposta. Veja a internet.", "No answer. Check the internet."))
                default: EmptyView()
                }
                if updates.state != .checking { Button(t("Procurar atualização", "Check for updates")) { Task { await updates.check() } }.buttonStyle(.link) }
            }.font(.callout).foregroundStyle(.white.opacity(0.65))
        }
        .foregroundStyle(.white)
        .padding(24).frame(width: 430)
        .background(LinearGradient(colors: [Color(red: 0.04, green: 0.25, blue: 0.23), Color(red: 0.03, green: 0.07, blue: 0.13), Color(red: 0.12, green: 0.08, blue: 0.27)],
                                   startPoint: .topLeading, endPoint: .bottomTrailing))
        .environment(\.colorScheme, .dark)
        // macOS asks the person before it downloads the language
        .translationTask(language) { s in
            try? await s.prepareTranslation()
            info.translated = await Sinopses.canTranslate()
        }
        .task { info.translated = await Sinopses.canTranslate() }
    }

    private func offer(_ v: String, _ text: String) -> some View {
        box {
            HStack {
                Text(text).font(.system(size: 15, weight: .semibold))
                Spacer()
                Button(t("Atualizar", "Update")) { Task { await updates.install(v) } }.buttonStyle(.borderedProminent).tint(Color(red: 0.05, green: 0.52, blue: 0.43))
            }
        }
    }
    private func note(_ text: String) -> some View { box { Text(text).fixedSize(horizontal: false, vertical: true) } }

    private func box<C: View>(@ViewBuilder _ c: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 6, content: c).frame(maxWidth: .infinity, alignment: .leading).padding(16)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(LinearGradient(colors: [mint.opacity(0.6), .white.opacity(0.06)], startPoint: .topLeading, endPoint: .bottomTrailing)))
    }
}
