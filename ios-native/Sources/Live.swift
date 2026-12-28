import SwiftUI
import WebKit

/**
 * The direct line to a PC: real video from it, mouse and keyboard to it. The page runs the same code as the website (peer.js); it is also
 * what shows the video.
 */
@MainActor
final class LiveLine: NSObject, WKScriptMessageHandler {
    let web: WKWebView
    var onSize: (CGSize) -> Void = { _ in }
    var onPointer: (CGPoint) -> Void = { _ in }
    var onEnd: () -> Void = {}
    private let session: Session
    private let pc: String
    private var opened: CheckedContinuation<Void, Error>?
    private var waiting: [Int: CheckedContinuation<Json, Error>] = [:]
    private var next = 0
    private var closed = false
    private var heldAt = Date.distantPast

    /** WebKit keeps its handlers alive, so it only gets a weak one. */
    private final class Ear: NSObject, WKScriptMessageHandler {
        weak var to: LiveLine?
        func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) { to?.userContentController(c, didReceive: m) }
    }

    init(session: Session, pc: String) {
        self.session = session
        self.pc = pc
        let c = WKWebViewConfiguration()
        c.allowsInlineMediaPlayback = true
        c.mediaTypesRequiringUserActionForPlayback = []
        let ear = Ear()
        c.userContentController.add(ear, name: "phone")
        web = WKWebView(frame: .zero, configuration: c)
        super.init()
        ear.to = self
        web.isOpaque = false
        web.backgroundColor = .black
        web.isUserInteractionEnabled = false
        web.scrollView.isScrollEnabled = false
    }

    /** Returns when picture and mouse are there; throws when there is no direct way, or the PC says no. */
    func start() async throws {
        let ice = try? await Api.call("liveIce", session: session, timeout: 10)["ice"]
        guard let file = Bundle.main.url(forResource: "peer", withExtension: "js", subdirectory: "live"), let peer = try? String(contentsOf: file, encoding: .utf8) else {
            throw ApiError(text: "No direct connection", status: 0)
        }
        let begin = "start(\(Self.text(ice ?? NSNull())), \(Self.text(Self.addresses())));"
        try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
            opened = c
            web.loadHTMLString(Self.page.replacingOccurrences(of: "/*PEER*/", with: peer).replacingOccurrences(of: "/*START*/", with: begin), baseURL: URL(string: "https://live.filelink.local/"))
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: 45_000_000_000)
                self?.settle(.failure(ApiError(text: "No direct connection", status: 0)))
            }
        }
    }

    private func settle(_ r: Result<Void, Error>) {
        opened?.resume(with: r)
        opened = nil
    }

    func userContentController(_: WKUserContentController, didReceive message: WKScriptMessage) {
        guard !closed, let t = message.body as? String, let m = (try? JSONSerialization.jsonObject(with: Data(t.utf8))) as? Json else { return }
        switch m["t"] as? String {
        case "signal":
            let n = m["n"] as? Int ?? 0
            let offer = m["offer"] as? String ?? ""
            Task {
                do { js("answered(\(n), \(Self.text(try await Api.rpc(session, pc, "liveConnect", ["offer": offer]))))") }
                catch { settle(.failure(error)); js("answered(\(n), null)") }
            }
        case "open": settle(.success(()))
        case "failed": settle(.failure(ApiError(text: m["text"] as? String ?? "No direct connection", status: 0)))
        case "size": onSize(CGSize(width: m["w"] as? Double ?? 0, height: m["h"] as? Double ?? 0))
        case "pointer": onPointer(CGPoint(x: m["x"] as? Double ?? 0, y: m["y"] as? Double ?? 0))
        case "end": onEnd()
        case "done":
            guard let w = waiting.removeValue(forKey: m["id"] as? Int ?? -1) else { return }
            if let e = m["error"] as? String { w.resume(throwing: ApiError(text: e, status: 400)) } else { w.resume(returning: m) }
        default: break
        }
    }

    private func js(_ code: String) { if !closed { web.evaluateJavaScript(code, completionHandler: nil) } }

    /** The server is told now and then who uses the PC, so that two people never do at once. */
    private func hold() async throws {
        if Date().timeIntervalSince(heldAt) > 8 {
            _ = try await Api.call("pcHold", ["target": pc], session: session, timeout: 15)
            heldAt = Date()
        }
    }

    func call(_ command: String, _ params: Json) async throws {
        try await hold()
        if closed { throw ApiError(text: "The connection to the PC was lost.", status: 503) }
        if command == "cursorMove" { return js("peer.move(\(params["x"] ?? 0), \(params["y"] ?? 0))") }
        next += 1
        let id = next
        _ = try await withCheckedThrowingContinuation { (c: CheckedContinuation<Json, Error>) in
            waiting[id] = c
            js("call(\(id), \(Self.text(command)), \(Self.text(params)))")
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: 20_000_000_000)
                self?.waiting.removeValue(forKey: id)?.resume(throwing: ApiError(text: "The PC did not answer.", status: 504))
            }
        }
    }

    func close() {
        guard !closed else { return }
        web.evaluateJavaScript("peer && peer.close()", completionHandler: nil)
        closed = true
        settle(.failure(CancellationError()))
        waiting.values.forEach { $0.resume(throwing: ApiError(text: "The connection to the PC was lost.", status: 503)) }
        waiting.removeAll()
        web.configuration.userContentController.removeScriptMessageHandler(forName: "phone")
    }

    static func text(_ v: Any) -> String {
        (try? JSONSerialization.data(withJSONObject: v, options: .fragmentsAllowed)).flatMap { String(data: $0, encoding: .utf8) } ?? "null"
    }

    /** The addresses of this phone in its Wi-Fi: the page alone cannot know them. */
    private static func addresses() -> [String] {
        var out: [String] = []
        var first: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&first) == 0 else { return out }
        defer { freeifaddrs(first) }
        var at = first
        while let a = at {
            if let sa = a.pointee.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET), String(cString: a.pointee.ifa_name).hasPrefix("en") {
                var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 { out.append(String(cString: host)) }
            }
            at = a.pointee.ifa_next
        }
        return out
    }

    private static let page = """
    <!doctype html><meta name="viewport" content="width=device-width"><style>html,body{margin:0;height:100%;background:#000;overflow:hidden}video{width:100%;height:100%;object-fit:fill;display:block}</style>
    <video muted autoplay playsinline></video><script>/*PEER*/</script><script>
    const post = (m) => window.webkit.messageHandlers.phone.postMessage(JSON.stringify(m));
    const asked = new Map(); let peer, n = 0;
    const video = document.querySelector("video");
    document.addEventListener("visibilitychange", () => { if (!document.hidden && video.srcObject) video.play().catch(() => {}); });
    function answered(i, a) { const y = asked.get(i); asked.delete(i); if (y) y(a || {}); }
    function call(id, command, params) {
      peer.call(command, params).then((result) => post({ t: "done", id, result: result === undefined ? null : result }), (e) => post({ t: "done", id, error: e.message }));
    }
    async function start(ice, ips) {
      try {
        peer = new FileLinkLive.LivePeer({
          video, ice: ice || undefined, ips,
          signal: (offer) => new Promise((yes) => { asked.set(++n, yes); post({ t: "signal", n, offer }); }),
          onSize: (w, h) => post({ t: "size", w, h }), onPointer: (x, y) => post({ t: "pointer", x, y }), onEnd: () => post({ t: "end" }),
        });
        await peer.start();
        for (let i = 0; i < 60 && !video.videoWidth; i++) await new Promise((r) => setTimeout(r, 100));
        if (!video.videoWidth) { peer.close(); throw new Error("No video arrived"); }
        post({ t: "open" });
      } catch (e) { post({ t: "failed", text: String((e && e.message) || e) }); }
    }
    /*START*/</script>
    """
}

/** One PC's live screen: video straight from it, or single pictures through the server where that is not possible. */
@MainActor
final class LiveScreen: ObservableObject {
    @Published var picture: UIImage?
    @Published var line: LiveLine?
    @Published var size = CGSize(width: 1920, height: 1080)
    @Published var pointer: CGPoint?
    @Published var problem: String?
    let session: Session
    let pc: String
    private var job: Task<Void, Never>?
    private var movedAt = Date.distantPast
    private var newest: CGPoint?
    private var moving = false
    private var queue: Task<Void, Never>?

    init(session: Session, pc: String) {
        self.session = session
        self.pc = pc
    }

    var seen: Bool { picture != nil || line != nil }

    func start() {
        guard job == nil, !Sample.on else { return }
        problem = nil
        job = Task { [weak self] in
            guard let self else { return }
            async let pictures: Void = self.pictures()
            await self.direct()
            await pictures
        }
    }

    func stop() {
        job?.cancel()
        job = nil
        line?.close()
        line = nil
    }

    private func direct() async {
        let l = LiveLine(session: session, pc: pc)
        l.onSize = { [weak self] s in if s.width > 0 { self?.size = s } }
        l.onPointer = { [weak self] p in if let self, Date().timeIntervalSince(self.movedAt) > 0.25 { self.pointer = p } }
        l.onEnd = { [weak self] in
            // The PC went to sleep or the network changed: begin again.
            guard let self, self.line === l else { return }
            self.stop()
            self.start()
        }
        do {
            try await l.start()
            if Task.isCancelled { l.close() } else { line = l }
        } catch {
            l.close()
            let m = error.localizedDescription
            if m.contains("did not allow") || m.contains("switched off") { problem = m; job?.cancel() }
        }
    }

    private func pictures() async {
        var failed = 0
        while !Task.isCancelled, line == nil {
            do {
                let r = try await Api.rpc(session, pc, "liveFrame", ["scale": 0.62, "quality": 62, "fps": 10], timeout: 20)
                if Task.isCancelled || line != nil { return }
                failed = 0
                if let w = r["width"] as? Double, let h = r["height"] as? Double, w > 0 { size = CGSize(width: w, height: h) }
                if let p = r["pointer"] as? Json, let x = p["x"] as? Double, let y = p["y"] as? Double, x >= 0, Date().timeIntervalSince(movedAt) > 0.5 { pointer = CGPoint(x: x, y: y) }
                if let t = r["image"] as? String, let d = Data(base64Encoded: t), let i = UIImage(data: d) { picture = i }
                problem = nil
                if let ms = r["wait"] as? Double, ms > 0 { try await Task.sleep(nanoseconds: UInt64(ms * 1_000_000)) }
            } catch is CancellationError { return }
            catch {
                if Task.isCancelled { return }
                failed += 1
                if failed > 4 { problem = error.localizedDescription; return }
                try? await Task.sleep(nanoseconds: 700_000_000)
            }
        }
    }

    private func pixels(_ p: CGPoint) -> CGPoint {
        CGPoint(x: (min(1, max(0, p.x)) * (size.width - 1)).rounded(), y: (min(1, max(0, p.y)) * (size.height - 1)).rounded())
    }

    /** Sends something to the PC, one after the other. [at] is a share of the screen, 0 to 1. */
    func send(_ command: String, _ params: Json = [:], at: CGPoint? = nil) {
        var all = params
        if let at {
            let p = pixels(at)
            all["x"] = Int(p.x)
            all["y"] = Int(p.y)
            pointer = p
            movedAt = Date()
        }
        let before = queue
        queue = Task {
            await before?.value
            do {
                if let line { try await line.call(command, all) } else { try await Api.control(session, pc, command, all) }
                problem = nil
            } catch { problem = error.localizedDescription }
        }
    }

    /** The pointer goes here. Only the newest place counts, so the ones in between are dropped. */
    func move(to share: CGPoint) {
        let p = pixels(share)
        pointer = p
        movedAt = Date()
        newest = p
        guard !moving else { return }
        moving = true
        Task {
            while let q = newest {
                newest = nil
                let xy: Json = ["x": Int(q.x), "y": Int(q.y)]
                do { if let line { try await line.call("cursorMove", xy) } else { try await Api.control(session, pc, "cursorMove", xy) } } catch { problem = error.localizedDescription }
            }
            moving = false
        }
    }
}

private struct WebHolder: UIViewRepresentable {
    let web: WKWebView
    func makeUIView(context: Context) -> UIView { UIView() }
    func updateUIView(_ v: UIView, context: Context) {
        guard web.superview !== v else { return }
        web.removeFromSuperview()
        web.frame = v.bounds
        web.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        v.addSubview(web)
    }
}

/** The picture of a PC with its pointer. Touches come out as shares of the screen. */
struct ScreenPicture: View {
    @ObservedObject var screen: LiveScreen
    var trackpad = false
    var enabled = true
    var onTap: (CGPoint, Int) -> Void = { _, _ in }
    var onLong: (CGPoint) -> Void = { _ in }
    @State private var from: CGPoint?
    @State private var began = Date()
    @State private var ripples: [Ripple] = []
    @State private var pressed = false
    @State private var lastTap = (at: Date.distantPast, p: CGPoint.zero)

    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .topLeading) {
                Color.black
                if let line = screen.line { WebHolder(web: line.web) }
                else if let p = screen.picture { Image(uiImage: p).resizable() }
                else if Sample.on, Sample.page != "connect" { MiniDesktop(seed: screen.pc.unicodeScalars.reduce(0) { $0 + Int($1.value) }) }
                else {
                    VStack(spacing: 6) {
                        if screen.problem == nil { LinkedPcs(count: 3).frame(height: g.size.height * 0.62).environment(\.colorScheme, .dark) }
                        Text(screen.problem ?? "Connecting to \(screen.pc)").foregroundStyle(.white).multilineTextAlignment(.center)
                    }
                    .padding(8).frame(maxWidth: .infinity, maxHeight: .infinity).transition(.opacity)
                }
                ForEach(ripples) { r in RippleView(right: r.right).position(x: r.at.x * g.size.width, y: r.at.y * g.size.height) }
                if let p = screen.pointer, screen.seen || Sample.on {
                    FileLinkArrow(size: g.size.width > 260 ? 26 : 19, pressed: pressed)
                        .offset(x: p.x / screen.size.width * g.size.width - 2, y: p.y / screen.size.height * g.size.height - 2)
                        .animation(.interactiveSpring(response: 0.16, dampingFraction: 0.86), value: p)
                }
            }
            .animation(.easeInOut(duration: 0.4), value: screen.seen)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { v in
                guard enabled else { return }
                if from == nil {
                    began = Date()
                    from = screen.pointer.map { CGPoint(x: $0.x / screen.size.width, y: $0.y / screen.size.height) } ?? CGPoint(x: 0.5, y: 0.5)
                }
                let d = v.translation
                guard hypot(d.width, d.height) > 6, let f = from else { return }
                if trackpad { screen.move(to: CGPoint(x: f.x + d.width / g.size.width * 1.4, y: f.y + d.height / g.size.height * 1.4)) }
                else { screen.move(to: CGPoint(x: v.location.x / g.size.width, y: v.location.y / g.size.height)) }
            }.onEnded { v in
                let start = from ?? CGPoint(x: 0.5, y: 0.5)
                from = nil
                guard hypot(v.translation.width, v.translation.height) <= 6 else { return }
                let p = trackpad && enabled ? start : CGPoint(x: v.location.x / g.size.width, y: v.location.y / g.size.height)
                let long = Date().timeIntervalSince(began) > 0.5 && enabled
                if enabled { ring(p, right: long) }
                tick(long ? .heavy : .light)
                if long { return onLong(p) }
                let twice = Date().timeIntervalSince(lastTap.at) < 0.38 && hypot(p.x - lastTap.p.x, p.y - lastTap.p.y) < 0.04
                lastTap = (twice ? .distantPast : Date(), p)
                onTap(p, twice ? 2 : 1)
            })
        }
        .aspectRatio(screen.size.width / max(1, screen.size.height), contentMode: .fit)
        .accessibilityElement()
        .accessibilityLabel("Screen of \(screen.pc)")
    }

    private func ring(_ p: CGPoint, right: Bool) {
        let r = Ripple(at: p, right: right)
        ripples.append(r)
        pressed = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.13) { pressed = false }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { ripples.removeAll { $0.id == r.id } }
    }
}

/** Typing and the keys a phone keyboard does not have. */
struct KeyBar: View {
    let hint: String
    let send: (String, Json) -> Void
    @State private var text = ""
    private let keys: [(String, String)] = [("Enter", "enter"), ("Esc", "esc"), ("Tab", "tab"), ("⌫", "backspace"), ("Win", "win"), ("Copy", "ctrl+c"), ("Paste", "ctrl+v"), ("Undo", "ctrl+z"), ("Apps", "alt+tab"), ("Close", "alt+f4")]

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                TextField(hint, text: $text).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .padding(12).background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12))
                Button("Type") { send("keyboardType", ["text": text]); text = "" }.buttonStyle(.borderedProminent).controlSize(.large).disabled(text.isEmpty)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    ForEach(keys, id: \.0) { k in Button { tick(); send("keyboardShortcut", ["keys": k.1]) } label: {
                        Text(k.0).font(.headline).padding(.horizontal, 16).frame(minHeight: 46).background(Color.accentColor.opacity(0.14), in: RoundedRectangle(cornerRadius: 11, style: .continuous)).foregroundStyle(Color.accentColor)
                    }.buttonStyle(Press()) }
                }
            }
        }
    }
}

struct LiveView: View {
    @StateObject private var screen: LiveScreen
    @State private var trackpad = false
    @Environment(\.scenePhase) private var phase

    init(session: Session, pc: String) { _screen = StateObject(wrappedValue: LiveScreen(session: session, pc: pc)) }

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                ScreenPicture(screen: screen, trackpad: trackpad,
                              onTap: { p, n in screen.send("cursorClick", ["button": "left", "double": n == 2, "count": n], at: p) },
                              onLong: { p in screen.send("cursorClick", ["button": "right", "double": false, "count": 1], at: p) })
                    .clipShape(RoundedRectangle(cornerRadius: 12)).rise()
                if screen.seen, screen.problem != nil { Problem(text: screen.problem) }
                Picker("Mouse", selection: $trackpad) { Text("Touch").tag(false); Text("Trackpad").tag(true) }.pickerStyle(.segmented).rise(1)
                Text(trackpad ? "Slide to move the pointer, tap to click. Hold for a right click." : "Tap where you want to click. Hold for a right click.")
                    .font(.subheadline).foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading)
                    .contentTransition(.opacity).animation(.lively, value: trackpad).rise(2)
                HStack {
                    Button { screen.send("cursorScroll", ["amount": 360, "horizontal": false]) } label: { Label("Up", systemImage: "chevron.up").frame(maxWidth: .infinity) }
                    Button { screen.send("cursorScroll", ["amount": -360, "horizontal": false]) } label: { Label("Down", systemImage: "chevron.down").frame(maxWidth: .infinity) }
                }.buttonStyle(.bordered).controlSize(.large).rise(3)
                KeyBar(hint: "Text for the PC") { screen.send($0, $1) }.rise(4)
            }.padding()
        }
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle(screen.pc)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { screen.start() }
        .onDisappear { screen.stop() }
        .onChange(of: phase) { p in p == .active ? screen.start() : p == .background ? screen.stop() : () }
    }
}

/**
 * Many PCs with their mouse and keyboard, up to a whole class: scroll through them, tap one to use it, or press Select all and one tap taps on
 * every one. Only the screens in view are live. The same as Multiple cursors on the website (ManyScreens.tsx).
 */
struct ManyScreensView: View {
    let session: Session
    let pcs: [Pc]
    @State private var chosen: Set<String>
    @State private var screens: [LiveScreen] = []
    @State private var active = ""
    @State private var together = false
    @Environment(\.scenePhase) private var phase

    init(session: Session, pcs: [Pc]) {
        self.session = session
        self.pcs = pcs
        _chosen = State(initialValue: Set(pcs.prefix(4).map(\.name)))
    }

    var body: some View {
        ZStack { if screens.isEmpty { choose.transition(.move(edge: .leading).combined(with: .opacity)) } else { grid.transition(.move(edge: .trailing).combined(with: .opacity)) } }.animation(.lively, value: screens.isEmpty)
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Multiple cursors")
            .navigationBarTitleDisplayMode(.inline)
            .onDisappear(perform: stop)
            .onChange(of: phase) { p in if p == .background { screens.forEach { $0.stop() } } }
            .onAppear { if Sample.page == "many" { chosen = Set(pcs.map(\.name)); show(); DispatchQueue.main.asyncAfter(deadline: .now() + 2) { withAnimation(.lively) { together = true } } } }
    }

    private var choose: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("Which PCs?").font(.title2.weight(.bold))
                    Spacer()
                    Button(chosen.count == pcs.count ? "Only 4" : "Choose all \(pcs.count)") { tick(.medium); withAnimation(.lively) { chosen = Set((chosen.count == pcs.count ? Array(pcs.prefix(4)) : pcs).map(\.name)) } }.buttonStyle(.bordered)
                }
                Text("Choose 2 or more, up to a whole class. Each PC shows its person that the screen is being viewed.").font(.callout).foregroundStyle(.secondary)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 145), spacing: 10)], spacing: 10) {
                    ForEach(Array(pcs.enumerated()), id: \.element.id) { i, p in PickTile(name: p.name, on: chosen.contains(p.name)) { if chosen.remove(p.name) == nil { chosen.insert(p.name) } }.rise(i) }
                }
            }.padding()
        }
        .safeAreaInset(edge: .bottom) { WideButton(title: chosen.count < 2 ? "Choose at least 2" : "Show \(chosen.count) screens", action: show).disabled(chosen.count < 2).padding().background(.bar) }
    }

    private var grid: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button { tick(.medium); withAnimation(.lively) { together.toggle() } } label: {
                    Label("Select all", systemImage: together ? "checkmark.circle.fill" : "circle").font(.headline).foregroundStyle(together ? .white : Color.primary).padding(.horizontal, 18).frame(minHeight: 46)
                        .background(together ? Color.accentColor : Color(.secondarySystemGroupedBackground), in: Capsule())
                }.buttonStyle(Press()).accessibilityAddTraits(together ? .isSelected : [])
                Spacer()
                Button("Other PCs", action: stop).frame(minHeight: 44)
            }.padding(.horizontal).padding(.top, 10)
            Text(together ? "One tap taps on all \(screens.count) PCs, and one text is typed on all of them." : "Using \(active). Tap any other screen to use that one.")
                .font(.subheadline).foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal).padding(.vertical, 8).contentTransition(.opacity)
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 165), spacing: 12)], spacing: 14) {
                    ForEach(Array(screens.enumerated()), id: \.element.pc) { i, s in tile(i, s).tilt() }
                }.padding(.horizontal).padding(.vertical, 6)
            }
            KeyBar(hint: together ? "Type on all PCs" : "Type on \(active)") { c, p in each { $0.send(c, p) } }.padding().background(.bar)
        }
    }

    private func tile(_ i: Int, _ s: LiveScreen) -> some View {
        let on = together || active == s.pc
        return VStack(alignment: .leading, spacing: 6) {
            // With all together the page still scrolls: a finger that moves is not a tap.
            Touch(screen: s, scrolls: together || !on) { p, right in
                if !on { tick(); withAnimation(.lively) { active = s.pc }; return }
                each { $0.send("cursorClick", ["button": right ? "right" : "left", "double": false, "count": 1], at: p) }
            }
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(Color.accentColor, lineWidth: on ? 3 : 0))
            .shadow(color: Color.accentColor.opacity(on ? 0.45 : 0), radius: 12)
            HStack(spacing: 7) { LiveDot(on: on); Text(s.pc).font(.subheadline.weight(.semibold)).lineLimit(1) }
        }
        .scaleEffect(on ? 1 : 0.95)
        .animation(.lively, value: active).animation(.lively.delay(Double(min(i, 10)) * 0.05), value: together)
        .rise(min(i, 8))
        .onAppear { s.start() }
        .onDisappear { s.stop() }
    }

    private func each(_ f: (LiveScreen) -> Void) { screens.filter { together || $0.pc == active }.forEach(f) }

    private func show() {
        screens = pcs.filter { chosen.contains($0.name) }.map { LiveScreen(session: session, pc: $0.name) }
        active = screens.first?.pc ?? ""
        if Sample.on { screens.forEach { $0.pointer = CGPoint(x: 900, y: 560) } }
    }

    private func stop() {
        screens.forEach { $0.stop() }
        withAnimation(.lively) { screens = []; together = false }
    }

    /** A screen that is tapped. In a list the page can still be scrolled over it; the chosen one alone moves the mouse too. */
    private struct Touch: View {
        @ObservedObject var screen: LiveScreen
        let scrolls: Bool
        let go: (CGPoint, Bool) -> Void
        @State private var size = CGSize(width: 1, height: 1)
        var body: some View {
            if scrolls {
                ScreenPicture(screen: screen, enabled: false).allowsHitTesting(false)
                    .background(GeometryReader { g in Color.clear.onAppear { size = g.size }.onChange(of: g.size) { size = $0 } })
                    .contentShape(Rectangle())
                    .onTapGesture { p in go(CGPoint(x: p.x / size.width, y: p.y / size.height), false) }
            } else { ScreenPicture(screen: screen, onTap: { p, _ in go(p, false) }, onLong: { p in go(p, true) }) }
        }
    }
}
