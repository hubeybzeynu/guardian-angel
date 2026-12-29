import SwiftUI

// The sections that the website and the Android app also have: AI assistant, terminal, links, planned shutdown, settings of a PC, plans.

extension Api {
    /** Runs one command on a PC. Its lines come as they are written. */
    static func exec(_ s: Session, _ pc: String, _ command: String, line: @escaping @MainActor (String) -> Void) async throws {
        let start = try await call("rpcExec", ["target": pc, "method": "exec", "params": ["command": command]], session: s)
        guard let id = start["callId"] as? String else { throw ApiError(text: "The PC did not take the command.", status: 0) }
        var seen = 0
        for _ in 0..<240 {
            try await Task.sleep(nanoseconds: 450_000_000)
            let st = try await call("rpcStatus", ["callId": id], session: s)
            let chunks = (st["chunks"] as? [Any] ?? []).map { "\($0)" }
            for c in chunks.dropFirst(seen) { await line(c) }
            seen = max(seen, chunks.count)
            if let e = st["error"] as? String, !e.isEmpty { throw ApiError(text: e, status: 500) }
            let status = st["status"] as? String ?? "done"
            if status != "pending", status != "running" {
                if chunks.isEmpty, let r = st["result"] as? Json { await line((r["stdout"] as? String ?? "") + (r["stderr"] as? String ?? "")) }
                return
            }
        }
        throw ApiError(text: "The command takes long. It goes on at the PC.", status: 504)
    }

    /** Ends the work of the AI itself. Closing the connection does not: the server goes on alone. */
    static func stopAi(_ s: Session, _ chat: String) async {
        var r = URLRequest(url: URL(string: site + "/api/ai-stream")!, timeoutInterval: 30)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "content-type")
        r.httpBody = try? JSONSerialization.data(withJSONObject: ["mode": "stop", "chatId": chat, "deviceId": s.deviceId, "deviceToken": s.deviceToken] as Json)
        _ = try? await URLSession.shared.data(for: r)
    }

    /** One answer of the AI, event by event. Without a text it shows the work that is already running (after a lost connection). */
    static func ask(_ s: Session, _ text: String?, pcs: [String], history: [Json], chat: String?, task: String? = nil, event: @escaping @MainActor (String, Json) -> Void) async throws {
        var r = URLRequest(url: URL(string: site + "/api/ai-stream")!, timeoutInterval: 180)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "content-type")
        var body: Json = ["deviceId": s.deviceId, "deviceToken": s.deviceToken, "chatId": chat ?? NSNull()]
        if let text {
            body["message"] = text; body["selectedDevices"] = pcs; body["conversationHistory"] = history; body["attachments"] = [Json]()
        } else {
            body["mode"] = "follow"; body["taskId"] = task ?? NSNull()
        }
        r.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (bytes, response) = try await URLSession.shared.bytes(for: r)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard code < 300 else {
            var all = ""
            for try await l in bytes.lines { all += l }
            let said = ((try? JSONSerialization.jsonObject(with: Data(all.utf8))) as? Json)?["error"] as? String
            throw ApiError(text: said ?? "The AI cannot be reached right now.", status: code)
        }
        var name = ""
        for try await l in bytes.lines {
            if l.hasPrefix("event:") { name = l.dropFirst(6).trimmingCharacters(in: .whitespaces) }
            else if l.hasPrefix("data:"), let j = (try? JSONSerialization.jsonObject(with: Data(l.dropFirst(5).utf8))) as? Json { await event(name, j) }
        }
    }

    static let isoOut: ISO8601DateFormatter = { let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]; return f }()
}

// MARK: AI assistant

private struct Said: Identifiable {
    enum Kind { case me, ai, steps([String]), picture(UIImage, String), list(String, [String]), confirm(String, [String]), choices(String, [String]) }
    let id = UUID()
    let kind: Kind
    var done = false
}

struct AiView: View {
    let session: Session
    let pcs: [Pc]
    @State private var items: [Said] = []
    @State private var texts: [UUID: String] = [:]
    @State private var history: [Json] = []
    @State private var chat: String?
    @State private var input = ""
    @State private var busy = false
    @State private var thinking = ""
    @State private var steps: [String] = []
    @State private var job: Task<Void, Never>?
    @State private var target: String?
    private let ideas = [("Which PCs are on?", "desktopcomputer"), ("What is open on the PCs?", "macwindow.on.rectangle"), ("How much space is free?", "internaldrive"), ("Find my newest file", "doc.text.magnifyingglass")]

    var body: some View {
        ScrollViewReader { reader in
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if items.isEmpty { hello } else { ForEach(items) { row($0).id($0.id) } }
                    if busy {
                        HStack(spacing: 12) { Thinking(); Text(thinking).font(.callout).foregroundStyle(.secondary).contentTransition(.opacity) }.padding(.vertical, 6).transition(.opacity)
                    }
                    Color.clear.frame(height: 1).id("end")
                }.padding()
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: items.count) { _ in withAnimation(.lively) { reader.scrollTo("end", anchor: .bottom) } }
            .onChange(of: thinking) { _ in withAnimation(.lively) { reader.scrollTo("end", anchor: .bottom) } }
        }
        .background(Color(.systemGroupedBackground))
        .safeAreaInset(edge: .bottom) { bar }
        .navigationTitle("AI Assistant")
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                if !items.isEmpty { Button { job?.cancel(); withAnimation(.lively) { items = []; texts = [:]; history = []; chat = nil } } label: { Image(systemName: "square.and.pencil") }.accessibilityLabel("New chat") }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button("Every PC") { target = nil }
                    ForEach(pcs.filter { $0.isPc && $0.online }) { p in Button(p.name) { target = p.name } }
                } label: { Label(target ?? "Every PC", systemImage: "desktopcomputer").labelStyle(.titleAndIcon) }
            }
        }
        .onAppear(perform: sample)
    }

    private var hello: some View {
        VStack(spacing: 18) {
            Spark().frame(width: 96, height: 96).padding(.top, 34)
            Text("How can I help?").font(.title2.weight(.bold))
            Text("Ask about your PCs and files, or say what to do. Before something is changed, you are asked.").font(.callout).foregroundStyle(.secondary).multilineTextAlignment(.center)
            VStack(spacing: 10) {
                ForEach(Array(ideas.enumerated()), id: \.element.0) { i, x in
                    Button { tick(); send(x.0) } label: {
                        HStack(spacing: 14) { Image(systemName: x.1).foregroundStyle(Color.accentColor).frame(width: 26); Text(x.0).foregroundStyle(Color.primary); Spacer(); Image(systemName: "arrow.up").font(.footnote.weight(.bold)).foregroundStyle(.secondary) }
                            .padding(16).card()
                    }.buttonStyle(Press()).rise(i + 1)
                }
            }
        }.frame(maxWidth: .infinity)
    }

    private var bar: some View {
        HStack(alignment: .bottom, spacing: 10) {
            TextField("Message", text: $input, axis: .vertical).lineLimit(1...5).padding(.horizontal, 16).padding(.vertical, 12)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            Button { busy ? stop() : send(input) } label: {
                Image(systemName: busy ? "stop.fill" : "arrow.up").font(.headline).foregroundStyle(.white).frame(width: 46, height: 46)
                    .background(busy || !input.trimmingCharacters(in: .whitespaces).isEmpty ? Color.accentColor : Color(.systemGray3), in: Circle())
                    .contentTransition(.opacity)
            }.buttonStyle(Press(depth: 0.86)).accessibilityLabel(busy ? "Stop" : "Send")
        }
        .padding(.horizontal).padding(.vertical, 10).background(.bar)
        .animation(.quick, value: input.isEmpty).animation(.quick, value: busy)
    }

    @ViewBuilder private func row(_ s: Said) -> some View {
        switch s.kind {
        case .me:
            Text(texts[s.id] ?? "").foregroundStyle(.white).padding(.horizontal, 16).padding(.vertical, 11)
                .background(Color.accentColor, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                .frame(maxWidth: .infinity, alignment: .trailing).padding(.leading, 44).slideIn(.trailing)
        case .ai:
            Text((try? AttributedString(markdown: texts[s.id] ?? "", options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(texts[s.id] ?? ""))
                .textSelection(.enabled).padding(.horizontal, 16).padding(.vertical, 12).card(20)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 24).slideIn(.leading)
        case let .steps(l): StepsRow(steps: l).slideIn(.leading)
        case let .picture(i, t):
            VStack(alignment: .leading, spacing: 8) { Image(uiImage: i).resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 12)); if !t.isEmpty { Text(t).font(.footnote).foregroundStyle(.secondary) } }.slideIn(.leading)
        case let .list(t, l):
            VStack(alignment: .leading, spacing: 8) { Text(t).font(.headline); ForEach(Array(l.enumerated()), id: \.offset) { _, x in Text(x).font(.callout).foregroundStyle(.secondary).lineLimit(1) } }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading).card().slideIn(.leading)
        case let .confirm(q, d):
            VStack(alignment: .leading, spacing: 12) {
                Text(q).font(.headline)
                ForEach(d, id: \.self) { Text($0).font(.footnote).foregroundStyle(.secondary) }
                if !s.done {
                    HStack(spacing: 10) {
                        Button { finish(s); send("Approved") } label: { Text("Approve").font(.headline).foregroundStyle(.white).frame(maxWidth: .infinity, minHeight: 46).background(Color.accentColor, in: RoundedRectangle(cornerRadius: 13)) }.buttonStyle(Press())
                        Button { finish(s); send("Cancelled") } label: { Text("Cancel").font(.headline).foregroundStyle(Color.primary).frame(maxWidth: .infinity, minHeight: 46).background(Color(.systemGray5), in: RoundedRectangle(cornerRadius: 13)) }.buttonStyle(Press())
                    }
                }
            }.padding(16).card().overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(Color.accentColor, lineWidth: s.done ? 0 : 2)).slideIn(.leading)
        case let .choices(q, o):
            VStack(alignment: .leading, spacing: 10) {
                Text(q).font(.headline)
                if !s.done { ForEach(o, id: \.self) { x in Button { finish(s); send(x) } label: { Text(x).frame(maxWidth: .infinity, minHeight: 46).background(Color.accentColor.opacity(0.14), in: RoundedRectangle(cornerRadius: 13)) }.buttonStyle(Press()) } }
            }.padding(16).card().slideIn(.leading)
        }
    }

    private func finish(_ s: Said) { if let i = items.firstIndex(where: { $0.id == s.id }) { withAnimation(.lively) { items[i].done = true } } }
    private func add(_ k: Said.Kind, _ t: String = "") { let s = Said(kind: k); texts[s.id] = t; withAnimation(.lively) { items.append(s) } }
    private func flush() { if !steps.isEmpty { add(.steps(steps)); steps = [] } }
    private func entry(_ role: String, _ t: String) -> Json { ["id": UUID().uuidString.lowercased(), "task_id": "", "role": role, "content": t, "tool_name": NSNull(), "tool_call": NSNull(), "created_at": Api.isoOut.string(from: Date())] }

    private func stop() {
        job?.cancel()
        if let c = chat { Task { await Api.stopAi(session, c) } }
    }

    private func send(_ raw: String) {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty, !busy, !Sample.on else { return }
        add(.me, t)
        input = ""
        steps = []
        withAnimation(.lively) { busy = true; thinking = "Thinking" }
        let before = history
        job = Task {
            var ended = false, idle = false
            var task: String?
            var later: [Said.Kind] = []
            let mark = items.count
            do {
                let first = before.first { $0["role"] as? String == "user" }?["content"] as? String ?? t
                if let r = try? await Api.call("chatSave", ["chatId": chat ?? NSNull(), "title": String(first.prefix(48)), "messages": before + [entry("user", t)]], session: session) { chat = r["chatId"] as? String ?? chat }
                let show: @MainActor (String, Json) -> Void = { ev, d in
                    switch ev {
                    case "run":
                        // A new look at the work (also after a lost connection): it is told from the start again.
                        task = d["taskId"] as? String
                        chat = d["chatId"] as? String ?? chat
                        if items.count > mark { items.removeLast(items.count - mark) }
                        later = []; steps = []
                    case "idle": idle = true
                    case "thinking": thinking = d["message"] as? String ?? "Thinking"
                    case "note": flush(); if let x = d["text"] as? String, !x.isEmpty { add(.ai, x) }
                    case "tool_start":
                        let name = (d["tool"] as? String ?? "").replacingOccurrences(of: "_", with: " ")
                        let pc = (d["input"] as? Json)?["device"] as? String
                        let line = name.prefix(1).uppercased() + name.dropFirst() + (pc.map { " on \($0)" } ?? "")
                        steps.append(line)
                        withAnimation { thinking = line }
                    case "tool_progress": if let x = d["status"] as? String { thinking = x }
                    case "tool_ui": if let ui = d["ui"] as? Json, let k = card(ui) { later.append(k) }
                    case "complete":
                        ended = true
                        flush()
                        later.forEach { add($0) }
                        let answer = (d["messages"] as? [Json] ?? []).last { $0["role"] as? String == "assistant" && !($0["content"] as? String ?? "").isEmpty }?["content"] as? String ?? ""
                        add(.ai, answer.isEmpty ? "Done." : answer)
                        history = before + [entry("user", t)] + (answer.isEmpty ? [] : [entry("assistant", answer)])
                        chat = d["chatId"] as? String ?? chat
                        tick(.medium)
                    case "error": ended = true; flush(); add(.ai, d["message"] as? String ?? "Something went wrong."); history = before + [entry("user", t)]
                    default: break
                    }
                }
                // The server works on alone. When the iPhone was locked or offline, connect again and go on showing it.
                let until = Date().addingTimeInterval(16 * 60)
                var ask: String? = t
                var misses = 0
                while !ended {
                    idle = false
                    let asked = ask
                    ask = nil // never ask the same question twice
                    do {
                        try await Api.ask(session, asked, pcs: target.map { [$0] } ?? [], history: before, chat: chat, task: task, event: show)
                        if !idle { misses = 0 }
                    } catch let e as ApiError {
                        if asked != nil || e.status < 500 { throw e }
                        misses += 1
                    } catch let e as URLError where e.code != .cancelled { misses += 1 }
                    if ended { break }
                    if idle { misses += 1 }
                    if idle, misses > 3 { add(.ai, "This question did not reach the server. Please ask again."); break }
                    if Date() > until { add(.ai, "The connection was lost. Ask again later."); break }
                    if misses > 0 {
                        if !idle { thinking = "Connecting again. The work goes on" }
                        try await Task.sleep(nanoseconds: UInt64(min(1500 * misses, 8000)) * 1_000_000)
                    }
                }
            } catch is CancellationError { add(.ai, "Stopped.") }
            catch let e as URLError where e.code == .cancelled { add(.ai, "Stopped.") }
            catch { add(.ai, error.localizedDescription) }
            withAnimation(.lively) { busy = false; thinking = "" }
        }
    }

    private func card(_ ui: Json) -> Said.Kind? {
        func names(_ k: String, _ n: Int) -> [String] { (ui[k] as? [Json] ?? []).prefix(n).compactMap { $0["name"] as? String } }
        switch ui["kind"] as? String {
        case "image":
            guard let src = ui["src"] as? String, let at = src.range(of: "base64,"), let d = Data(base64Encoded: String(src[at.upperBound...])), let i = UIImage(data: d) else { return nil }
            return .picture(i, ui["caption"] as? String ?? "")
        case "tasks": return .list("Running on \(ui["device"] as? String ?? "the PC")", names("processes", 25))
        case "files": return .list("\(ui["device"] as? String ?? "") \(ui["path"] as? String ?? "")", names("folders", 15) + names("files", 25))
        case "confirm": return .confirm(ui["question"] as? String ?? "Go on?", (ui["details"] as? Json ?? [:]).map { "\($0.key): \($0.value)" }.sorted())
        case "choices": return .choices(ui["question"] as? String ?? "", (ui["options"] as? [Json] ?? []).compactMap { $0["label"] as? String })
        default: return nil
        }
    }

    private func sample() {
        guard Sample.page == "ai", items.isEmpty else { return }
        let all: [(Said.Kind, String)] = [(.me, "Who is playing a game?"), (.steps(["Get processes on LAB-PC-01", "Get processes on LAB-PC-03"]), ""), (.ai, "**LAB-PC-03** has a racing game open. Everybody else is on the task."), (.me, "Shut all PCs down at four."), (.confirm("Shut down 5 PCs at 16:00?", ["PCs: LAB-PC-01 to 04, HOME-PC"]), "")]
        for (i, x) in all.enumerated() { DispatchQueue.main.asyncAfter(deadline: .now() + 0.5 + Double(i) * 0.7) { add(x.0, x.1) } }
    }
}

private struct StepsRow: View {
    let steps: [String]
    @State private var open = false
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button { tick(); withAnimation(.lively) { open.toggle() } } label: {
                HStack(spacing: 8) { Image(systemName: "checkmark.circle.fill").foregroundStyle(.green); Text(steps.count == 1 ? "1 step" : "\(steps.count) steps"); Image(systemName: "chevron.right").font(.caption.weight(.bold)).rotationEffect(.degrees(open ? 90 : 0)) }
                    .font(.callout.weight(.medium)).foregroundStyle(.secondary).frame(minHeight: 40)
            }.buttonStyle(Press())
            if open { ForEach(Array(steps.enumerated()), id: \.offset) { i, s in Text(s).font(.footnote).foregroundStyle(.secondary).padding(.leading, 28).slideIn(.leading, i) } }
        }
    }
}

/** Three dots that follow each other up. */
struct Thinking: View {
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        TimelineView(.animation(paused: still)) { t in
            HStack(spacing: 5) { ForEach(0..<3, id: \.self) { i in
                Circle().fill(Color.accentColor).frame(width: 9, height: 9).offset(y: still ? 0 : -5 * max(0, sin(t.date.timeIntervalSinceReferenceDate * 5.5 - Double(i) * 0.75)))
            } }
        }.accessibilityLabel("Thinking")
    }
}

/** The star of the AI: it turns slowly and small ones go around it. */
struct Spark: View {
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        TimelineView(.animation(paused: still)) { line in
            let t = still ? 0 : line.date.timeIntervalSinceReferenceDate
            Canvas { g, s in
                func star(_ c: CGPoint, _ r: CGFloat, _ a: Double, _ o: Double) {
                    var p = Path()
                    for i in 0..<8 { let q: Double = a + Double(i) * .pi / 4; let k: Double = Double(i % 2 == 0 ? r : r * 0.34); let x = CGPoint(x: Double(c.x) + cos(q) * k, y: Double(c.y) + sin(q) * k); if i == 0 { p.move(to: x) } else { p.addLine(to: x) } }
                    p.closeSubpath()
                    g.fill(p, with: .color(.accentColor.opacity(o)))
                    g.stroke(p, with: .color(.accentColor.opacity(o)), style: .init(lineWidth: r * 0.16, lineJoin: .round))
                }
                let m = CGPoint(x: s.width / 2, y: s.height / 2)
                star(m, s.width * CGFloat(0.27 + 0.02 * sin(t * 2)), t * 0.35, 1)
                for i in 0..<3 { let a: Double = t * 0.8 + Double(i) * 2.1, w = Double(s.width) * 0.42; star(CGPoint(x: Double(m.x) + cos(a) * w, y: Double(m.y) + sin(a) * w), s.width * 0.055, -t, 0.65) }
            }
        }.accessibilityHidden(true)
    }
}

// MARK: terminal

struct TerminalView: View {
    let session: Session
    let pc: String
    private struct Line: Identifiable { let id = UUID(); let text: String; let kind: Int }
    @State private var lines: [Line] = []
    @State private var input = ""
    @State private var busy = false
    @State private var job: Task<Void, Never>?
    private let quick = ["dir", "tasklist", "systeminfo", "ipconfig", "whoami"]

    var body: some View {
        VStack(spacing: 0) {
            ScrollViewReader { reader in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 5) {
                        ForEach(lines) { l in
                            (l.kind == 1 ? Text("\(pc)> ").foregroundColor(.accentColor) + Text(l.text).foregroundColor(.white) : Text(l.text).foregroundColor(l.kind == 2 ? .red : Color(white: 0.75)))
                                .font(.system(.callout, design: .monospaced)).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
                                .transition(.move(edge: .bottom).combined(with: .opacity))
                        }
                        if busy { Thinking().padding(.vertical, 6) }
                        Color.clear.frame(height: 1).id("end")
                    }.padding()
                }
                .onChange(of: lines.count) { _ in withAnimation(.quick) { reader.scrollTo("end", anchor: .bottom) } }
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack { ForEach(quick, id: \.self) { q in Button { tick(); run(q) } label: { Text(q).font(.system(.callout, design: .monospaced)).padding(.horizontal, 15).frame(minHeight: 44).background(Color.accentColor.opacity(0.2), in: Capsule()) }.buttonStyle(Press()) } }.padding(.horizontal)
            }.padding(.vertical, 8)
            HStack(spacing: 10) {
                TextField("Command", text: $input).font(.system(.body, design: .monospaced)).textInputAutocapitalization(.never).autocorrectionDisabled().submitLabel(.go).onSubmit { run(input) }
                    .foregroundStyle(.white).padding(13).background(Color(white: 0.13), in: RoundedRectangle(cornerRadius: 13))
                Button { busy ? job?.cancel() : run(input) } label: { Image(systemName: busy ? "stop.fill" : "return").font(.headline).foregroundStyle(.white).frame(width: 48, height: 48).background(Color.accentColor, in: RoundedRectangle(cornerRadius: 13)) }
                    .buttonStyle(Press(depth: 0.86)).accessibilityLabel(busy ? "Stop waiting" : "Run")
            }.padding([.horizontal, .bottom])
        }
        .background(Color(white: 0.04)).environment(\.colorScheme, .dark)
        .navigationTitle("Terminal").navigationBarTitleDisplayMode(.inline)
        .onDisappear { job?.cancel() }
        .onAppear {
            guard Sample.page == "terminal", lines.isEmpty else { return }
            for (i, x) in [("tasklist", 1), ("winword.exe      4120   212 MB", 0), ("game.exe         7716   640 MB", 0), ("explorer.exe     1084    98 MB", 0), ("taskkill /im game.exe", 1), ("SUCCESS: game.exe was stopped.", 0)].enumerated() { DispatchQueue.main.asyncAfter(deadline: .now() + 0.4 + Double(i) * 0.4) { put(x.0, x.1) } }
        }
    }

    private func put(_ t: String, _ k: Int) { withAnimation(.quick) { lines.append(Line(text: t, kind: k)); if lines.count > 800 { lines.removeFirst(lines.count - 800) } } }

    private func run(_ raw: String) {
        let c = raw.trimmingCharacters(in: .whitespaces)
        guard !c.isEmpty, !busy else { return }
        input = ""
        if c == "cls" || c == "clear" { withAnimation { lines = [] }; return }
        put(c, 1)
        busy = true
        job = Task {
            defer { busy = false }
            do {
                try await Api.exec(session, pc, c) { t in t.replacingOccurrences(of: "\r", with: "").split(separator: "\n", omittingEmptySubsequences: true).forEach { put(String($0), 0) } }
            } catch is CancellationError {}
            catch { put(error.localizedDescription, 2) }
        }
    }
}

// MARK: planned shutdown

struct Plan: Identifiable, Equatable { let id: String; let pc: String; let action: String; let at: Date; let mayStop: Bool }

struct PlanView: View {
    let session: Session
    let pcs: [Pc]
    @State private var chosen: Set<String>
    @State private var when = Date().addingTimeInterval(1800)
    @State private var restart = false
    @State private var plans: [Plan] = Sample.page == "plan" ? [Plan(id: "1", pc: "LAB-PC-02", action: "shutdown", at: Date().addingTimeInterval(1500), mayStop: true)] : []
    @State private var problem: String?
    @State private var note: String?
    @State private var busy = false

    init(session: Session, pcs: [Pc], pc: String?) {
        self.session = session
        self.pcs = pcs.filter { $0.isPc }
        _chosen = State(initialValue: pc.map { [$0] } ?? Set(pcs.filter { $0.isPc && $0.online }.map(\.name)))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(spacing: 14) {
                    Picker("What", selection: $restart) { Text("Shut down").tag(false); Text("Restart").tag(true) }.pickerStyle(.segmented)
                    DatePicker("Time", selection: $when, displayedComponents: .hourAndMinute).datePickerStyle(.wheel).labelsHidden().frame(maxWidth: .infinity)
                }.padding(16).card(20).rise()
                Text("Which PCs?").font(.headline).rise(1)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 145), spacing: 10)], spacing: 10) {
                    ForEach(Array(pcs.enumerated()), id: \.element.id) { i, p in PickTile(name: p.name, on: chosen.contains(p.name)) { if chosen.remove(p.name) == nil { chosen.insert(p.name) } }.rise(2 + i) }
                }
                Button(action: make) {
                    ZStack { Text("\(restart ? "Restart" : "Shut down") \(chosen.count == 1 ? chosen.first ?? "" : "\(chosen.count) PCs") at \(when.formatted(date: .omitted, time: .shortened))").opacity(busy ? 0 : 1); if busy { ProgressView().tint(.white) } }
                        .font(.headline).foregroundStyle(.white).frame(maxWidth: .infinity, minHeight: 54).background(chosen.isEmpty ? Color(.systemGray3) : .accentColor, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
                }.buttonStyle(Press()).disabled(chosen.isEmpty || busy).rise(4)
                Problem(text: problem)
                if !plans.isEmpty {
                    Text("Planned").font(.title3.weight(.bold)).padding(.top, 6)
                    ForEach(plans) { p in
                        TimelineView(.periodic(from: .now, by: 1)) { t in
                            HStack(spacing: 14) {
                                ZStack {
                                    Circle().stroke(Color.accentColor.opacity(0.2), lineWidth: 5)
                                    Circle().trim(from: 0, to: min(1, max(0, p.at.timeIntervalSince(t.date) / 3600))).stroke(Color.accentColor, style: .init(lineWidth: 5, lineCap: .round)).rotationEffect(.degrees(-90)).animation(.linear(duration: 1), value: t.date)
                                    Image(systemName: p.action == "restart" ? "arrow.clockwise" : "power").foregroundStyle(Color.accentColor)
                                }.frame(width: 46, height: 46)
                                VStack(alignment: .leading, spacing: 2) { Text(p.pc).font(.headline); Text(left(p.at.timeIntervalSince(t.date))).font(.subheadline).monospacedDigit().foregroundStyle(.secondary) }
                                Spacer()
                                if p.mayStop { Button("Cancel") { stop(p) }.buttonStyle(.bordered).tint(.red) }
                            }.padding(14).card()
                        }.transition(.scale(scale: 0.8).combined(with: .opacity))
                    }
                }
            }.padding()
        }
        .background(Color(.systemGroupedBackground))
        .overlay(alignment: .bottom) { DoneNote(text: $note).padding(.bottom, 14) }
        .navigationTitle("Plan a shutdown").navigationBarTitleDisplayMode(.inline)
        .task { while !Task.isCancelled { await load(); try? await Task.sleep(nanoseconds: 10_000_000_000) } }
    }

    private func left(_ s: Double) -> String { let n = max(0, Int(s)); return n >= 3600 ? String(format: "in %d:%02d:%02d", n / 3600, n % 3600 / 60, n % 60) : String(format: "in %d:%02d", n / 60, n % 60) }

    private func load() async {
        guard !Sample.on, let j = try? await Api.call("listSchedules", session: session, user: Api.owner) else { return }
        let l = (j["schedules"] as? [Json] ?? []).compactMap { p -> Plan? in
            guard let id = p["id"] as? String, let t = p["fire_at"] as? String, let at = Api.date(t) else { return nil }
            return Plan(id: id, pc: p["device_name"] as? String ?? "PC", action: p["action"] as? String ?? "shutdown", at: at, mayStop: p["mayStop"] as? Bool ?? true)
        }
        withAnimation(.lively) { plans = l.sorted { $0.at < $1.at } }
    }

    private func make() {
        tick(.medium)
        var at = when
        while at < Date().addingTimeInterval(5) { at = at.addingTimeInterval(86_400) }
        busy = true
        problem = nil
        Task {
            var bad: [String] = []
            for p in pcs where chosen.contains(p.name) {
                do {
                    try await Api.control(session, p.name, restart ? "restart" : "shutdown", ["seconds": Int(at.timeIntervalSinceNow)])
                    _ = try await Api.call("schedulePower", ["target": p.id, "powerAction": restart ? "restart" : "shutdown", "fireAt": Api.isoOut.string(from: at)], session: session, user: Api.owner)
                } catch { bad.append("\(p.name): \(error.localizedDescription)") }
            }
            busy = false
            withAnimation(.lively) { problem = bad.isEmpty ? nil : bad.joined(separator: "\n"); if bad.count < chosen.count { note = "Planned for \(at.formatted(date: .omitted, time: .shortened))" } }
            await load()
        }
    }

    private func stop(_ p: Plan) {
        Task {
            do { _ = try await Api.call("cancelSchedule", ["scheduleId": p.id], session: session, user: Api.owner); _ = try? await Api.control(session, p.pc, "cancelShutdown"); withAnimation(.lively) { plans.removeAll { $0.id == p.id }; note = "Cancelled" } }
            catch { withAnimation(.lively) { problem = error.localizedDescription } }
        }
    }
}

/** A PC that is chosen or not. */
struct PickTile: View {
    let name: String
    let on: Bool
    let press: () -> Void
    var body: some View {
        Button { tick(); withAnimation(.quick) { press() } } label: {
            HStack(spacing: 9) {
                Image(systemName: on ? "checkmark.circle.fill" : "circle").foregroundStyle(on ? Color.accentColor : Color(.systemGray3)).scaleEffect(on ? 1.12 : 1)
                Text(name).font(.callout.weight(.semibold)).foregroundStyle(Color.primary).lineLimit(1).minimumScaleFactor(0.75)
                Spacer(minLength: 0)
            }.padding(.horizontal, 13).frame(minHeight: 50).card(13)
                .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(Color.accentColor, lineWidth: on ? 2 : 0))
        }.buttonStyle(Press()).accessibilityAddTraits(on ? .isSelected : [])
    }
}

// MARK: settings of a PC

struct PcSettingsView: View {
    let session: Session
    let pc: String
    @State private var now: [String: String]? = Sample.page == "settings" ? ["cancelPlan": "no", "cover": "all", "askOn": "both"] : nil
    @State private var mayChange = Sample.on
    @State private var busy = false
    @State private var problem: String?
    @State private var note: String?
    private let things = [("permission", "Mouse and keyboard", "cursorarrow.click"), ("screen", "See the screen", "display"), ("commands", "Run commands", "terminal"), ("files", "Open files", "folder"), ("change", "Change files", "pencil"), ("power", "Shut down and restart", "power"), ("clipboard", "Clipboard", "doc.on.clipboard"), ("sound", "Microphone and speakers", "speaker.wave.2")]

    var body: some View {
        List {
            if problem != nil { Problem(text: problem) }
            if let s = now {
                if !mayChange { Text("Only the owner of this room can change these.").foregroundStyle(.secondary) }
                Section("What may be done from outside") {
                    ForEach(things, id: \.0) { t in
                        VStack(alignment: .leading, spacing: 10) {
                            Label(t.1, systemImage: t.2).font(.callout.weight(.medium))
                            Picker(t.1, selection: choice(t.0, ["permission", "commands", "power"].contains(t.0) ? "ask" : "always")) { Text("Allow").tag("always"); Text("Ask").tag("ask"); Text("Never").tag("never") }.pickerStyle(.segmented).labelsHidden()
                        }.padding(.vertical, 4)
                    }
                    Button("Allow everything") { change(Dictionary(uniqueKeysWithValues: things.map { ($0.0, "always") })) }
                }
                Section {
                    Picker("When a shutdown is planned", selection: choice("cancelPlan", "yes")) { Text("The person can stop it").tag("yes"); Text("Only you can stop it").tag("no") }.pickerStyle(.inline).labelsHidden()
                } header: { Text("When a shutdown is planned") } footer: { Text(s["cancelPlan"] == "no" ? "No stop button on the PC. It checks every 30 seconds that the plan is still there, and sets it again." : "The warning on the PC has a button to stop it.") }
                Section("Coloured screen while it is used") {
                    Picker("Coloured screen", selection: choice("cover", "all")) { Text("For everybody").tag("all"); Text("Only for an AI").tag("ai"); Text("Never").tag("off") }.pickerStyle(.inline).labelsHidden()
                }
            } else if problem == nil { Loading().listRowBackground(Color.clear) }
        }
        .disabled(busy || (now != nil && !mayChange))
        .overlay(alignment: .bottom) { DoneNote(text: $note).padding(.bottom, 14) }
        .navigationTitle("Settings of this PC").navigationBarTitleDisplayMode(.inline)
        .task { await load() }
    }

    private func choice(_ k: String, _ normal: String) -> Binding<String> {
        Binding(get: { let v = now?[k] ?? ""; return v.isEmpty ? normal : v }, set: { change([k: $0]) })
    }

    private func load() async {
        guard !Sample.on else { return }
        do {
            let j = try await Api.call("pcSettings", ["target": pc], session: session, user: Api.owner)
            withAnimation(.lively) { now = (j["settings"] as? Json ?? [:]).compactMapValues { $0 as? String }; mayChange = j["mayChange"] as? Bool ?? false; problem = nil }
        } catch is CancellationError {}
        catch { problem = error.localizedDescription }
    }

    private func change(_ c: [String: String]) {
        tick()
        c.forEach { now?[$0.key] = $0.value }
        busy = true
        Task {
            do { _ = try await Api.call("pcSettingsSet", ["targets": [pc], "settings": c], session: session, user: Api.owner); withAnimation(.lively) { note = "Saved"; problem = nil } }
            catch { problem = error.localizedDescription }
            busy = false
            await load()
        }
    }
}

// MARK: plans

struct PlansView: View {
    let now: String
    @State private var shown = 0
    private struct P { let name: String; let price: String; let first: String?; let rows: [(String, String)] }
    // The same list as on the website (PricingDialog.tsx).
    private let plans = [
        P(name: "Free", price: "$0", first: nil, rows: [("3 rooms", "30 PCs in each room"), ("1 GB storage", "500 MB for one file"), ("Task list", "See what is open"), ("Files", "See the files of a PC, use the files of the room"), ("Copy and paste", "Send text to a PC"), ("Terminal", "Normal commands"), ("1 AI connector", "The AI can look, 100 times a day"), ("Versions", "The last 3 of every file")]),
        P(name: "Pro", price: "$8", first: "Everything in Free, plus", rows: [("30 rooms", "100 PCs in each room"), ("Up to 500 GB storage", "5 GB for one file"), ("End tasks", "Close a program"), ("Files of a PC", "See, copy, send, pack"), ("Power and links", "Shut down, restart, open a link"), ("Screen and camera", "Take a picture"), ("Terminal", "Admin mode"), ("AI connectors", "Full control, 10,000 times a day"), ("History and versions", "7 days, and the last 10 of every file")]),
        P(name: "Extended", price: "$25", first: "Everything in Pro, plus", rows: [("Unlimited rooms and PCs", "For a school or a company"), ("Up to 1 TB storage", "5 GB for one file"), ("Mouse and keyboard", "Use a PC like your own"), ("Multiple cursors", "Many PCs, one by one or all at once"), ("Messages and planned shutdown", "For one PC or for all"), ("Recordings", "Screen and camera"), ("Files of a PC", "Also move, rename and delete"), ("Terminal", "PowerShell, Node and Python"), ("AI, history, versions", "No limit, full history, last 50 versions")]),
    ]

    var body: some View {
        VStack(spacing: 0) {
            Picker("Plan", selection: $shown.animation(.lively)) { ForEach(0..<3, id: \.self) { Text(plans[$0].name).tag($0) } }.pickerStyle(.segmented).padding()
            TabView(selection: $shown.animation(.lively)) {
                ForEach(0..<3, id: \.self) { i in
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            HStack(alignment: .firstTextBaseline) { Text(plans[i].name).font(.largeTitle.weight(.heavy)); Spacer(); Text(plans[i].price).font(.largeTitle.weight(.heavy)); Text("/month").foregroundStyle(.white.opacity(0.8)) }
                                .foregroundStyle(.white).padding(20).background(i == 0 ? Color(white: 0.3) : .accentColor, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                            if now.lowercased() == plans[i].name.lowercased() { Label("Your plan", systemImage: "checkmark.seal.fill").font(.headline).foregroundStyle(Color.accentColor) }
                            if let f = plans[i].first { Text(f).font(.headline).frame(maxWidth: .infinity, minHeight: 48).background(Color.accentColor.opacity(0.15), in: RoundedRectangle(cornerRadius: 14)) }
                            if shown == i {
                                ForEach(Array(plans[i].rows.enumerated()), id: \.offset) { n, r in
                                    HStack(spacing: 13) { DrawnCheck(); VStack(alignment: .leading, spacing: 2) { Text(r.0).font(.headline); Text(r.1).font(.subheadline).foregroundStyle(.secondary) }; Spacer() }.padding(14).card().slideIn(n % 2 == 0 ? .leading : .trailing, n)
                                }
                            }
                        }.padding(.horizontal).padding(.bottom, 30)
                    }.tag(i)
                }
            }.tabViewStyle(.page(indexDisplayMode: .never))
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("Plans").navigationBarTitleDisplayMode(.inline)
        .onAppear { shown = plans.firstIndex { $0.name.lowercased() == now.lowercased() } ?? 0 }
    }
}
