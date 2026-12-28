import SwiftUI

/** Everything that can be done with one PC. */
struct PcView: View {
    let session: Session
    let pc: Pc
    @State private var link = false
    @State private var note: String?
    @State private var problem: String?
    @State private var message = false
    @State private var text = ""
    @State private var power: Power?
    @State private var gone: String?
    @State private var flying = false

    private enum Power: String, Identifiable, CaseIterable {
        case lock, sleep, restart, shutdown
        var id: String { rawValue }
        var title: String { ["lock": "Lock", "sleep": "Sleep", "restart": "Restart", "shutdown": "Shut down"][rawValue]! }
        var icon: String { ["lock": "lock", "sleep": "moon", "restart": "arrow.clockwise", "shutdown": "power"][rawValue]! }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                NavigationLink { LiveView(session: session, pc: pc.name) } label: {
                    VStack(spacing: 14) {
                        MonitorView(name: pc.name, on: pc.online).frame(maxWidth: 250)
                            .saturation(gone == nil ? 1 : 0).brightness(gone == nil ? 0 : -0.35).animation(.easeInOut(duration: 0.8), value: gone)
                        HStack(spacing: 9) { LiveDot(); Text("Open the live screen").font(.headline) }
                    }.frame(maxWidth: .infinity).padding(18).card(20)
                }.buttonStyle(Press()).rise()
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible())], spacing: 12) {
                    NavigationLink { PcFilesView(session: session, pc: pc.name, path: "/") } label: { tile("Files", "folder.fill", .blue) }.buttonStyle(Press()).rise(1)
                    NavigationLink { ProgramsView(session: session, pc: pc.name) } label: { tile("Open programs", "macwindow.on.rectangle", .indigo) }.buttonStyle(Press()).rise(2)
                    NavigationLink { ClipboardView(session: session, pc: pc.name) } label: { tile("Copied text", "doc.on.clipboard.fill", .teal) }.buttonStyle(Press()).rise(3)
                    Button { tick(); text = ""; message = true } label: { tile("Send a message", "text.bubble.fill", .orange, flying) }.buttonStyle(Press()).rise(4)
                    NavigationLink { TerminalView(session: session, pc: pc.name) } label: { tile("Terminal", "terminal.fill", Color(white: 0.25)) }.buttonStyle(Press()).rise(5)
                    Button { tick(); text = ""; link = true } label: { tile("Open a link", "link", .cyan) }.buttonStyle(Press()).rise(6)
                    NavigationLink { PlanView(session: session, pcs: [pc], pc: pc.name) } label: { tile("Plan a shutdown", "clock.fill", .red) }.buttonStyle(Press()).rise(7)
                    NavigationLink { PcSettingsView(session: session, pc: pc.name) } label: { tile("Settings of this PC", "gearshape.fill", .gray) }.buttonStyle(Press()).rise(8)
                }
                Text("Power").font(.title3.weight(.bold)).padding(.top, 6).rise(5)
                HStack(spacing: 10) {
                    ForEach(Array(Power.allCases.enumerated()), id: \.element.id) { i, p in
                        Button { tick(.medium); power = p } label: {
                            VStack(spacing: 9) {
                                Image(systemName: p.icon).font(.title2.weight(.semibold))
                                    .rotationEffect(.degrees(gone == p.rawValue ? 360 : 0)).scaleEffect(gone == p.rawValue ? 1.25 : 1)
                                    .animation(.spring(response: 0.8, dampingFraction: 0.6), value: gone)
                                Text(p.title).font(.caption.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.8)
                            }
                            .foregroundStyle(p == .shutdown ? Color.red : Color.accentColor)
                            .frame(maxWidth: .infinity, minHeight: 78).card()
                        }.buttonStyle(Press()).rise(6 + i)
                    }
                }
                Problem(text: problem)
            }.padding()
        }
        .background(Color(.systemGroupedBackground))
        .overlay(alignment: .bottom) { DoneNote(text: $note).padding(.bottom, 14) }
        .navigationTitle(pc.name)
        .navigationBarTitleDisplayMode(.inline)
        .alert("Message on \(pc.name)", isPresented: $message) {
            TextField("Please go back to the task", text: $text)
            Button("Cancel", role: .cancel) {}
            Button("Send") { fly(); run("Message sent") { try await Api.control(session, pc.name, "alert", ["title": "Message", "content": text, "kind": "warning"]) } }
        }
        .alert("Open on \(pc.name)", isPresented: $link) {
            TextField("https://", text: $text).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
            Button("Cancel", role: .cancel) {}
            Button("Open") {
                let t = text.trimmingCharacters(in: .whitespaces)
                let url = t.contains("://") ? t : "https://" + t
                // Only a real web address goes into the command.
                guard let u = URL(string: url), ["http", "https"].contains(u.scheme ?? ""), u.host != nil, url.rangeOfCharacter(from: CharacterSet(charactersIn: "\"^|<>`\n")) == nil else { withAnimation(.lively) { problem = "This is not a web address." }; return }
                run("Opened on \(pc.name)") { try await Api.exec(session, pc.name, "start \"\" \"\(url)\"") { _ in }; return [:] }
            }
        }
        .confirmationDialog(power.map { "\($0.title) \(pc.name)?" } ?? "", isPresented: Binding(get: { power != nil }, set: { if !$0 { power = nil } }), titleVisibility: .visible, presenting: power) { p in
            Button(p.title, role: p == .lock ? nil : .destructive) { gone = p.rawValue; run("\(p.title): sent to the PC") { try await Api.control(session, pc.name, p.rawValue, ["seconds": 0]) } }
        } message: { p in Text(p == .lock ? "The person there has to sign in again." : "Work that is not saved there can be lost.") }
    }

    private func tile(_ title: String, _ icon: String, _ color: Color, _ away: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Image(systemName: icon).font(.title2).foregroundStyle(.white).frame(width: 46, height: 46).background(color, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                .offset(x: away ? 90 : 0, y: away ? -70 : 0).scaleEffect(away ? 0.4 : 1).opacity(away ? 0 : 1)
            Text(title).font(.headline).foregroundStyle(Color.primary).multilineTextAlignment(.leading)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(15).card()
    }

    /** The message leaves its place and a new one is there. */
    private func fly() {
        withAnimation(.easeIn(duration: 0.45)) { flying = true }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.75) { withAnimation(.lively) { flying = false } }
    }

    private func run(_ done: String, _ work: @escaping () async throws -> Json) {
        withAnimation(.lively) { note = nil; problem = nil }
        Task {
            do { _ = try await work(); withAnimation(.lively) { note = done } } catch { withAnimation(.lively) { problem = error.localizedDescription; gone = nil } }
        }
    }
}

struct PcFilesView: View {
    let session: Session
    let pc: String
    let path: String
    @State private var folders: [String] = []
    @State private var files: [(name: String, size: Int64)]?
    @State private var problem: String?
    @State private var busy: String?
    @State private var progress = 0.0
    @State private var shared: Shared?
    @State private var job: Task<Void, Never>?

    var body: some View {
        List {
            if problem != nil { Problem(text: problem) }
            ForEach(Array(folders.enumerated()), id: \.element) { i, f in
                NavigationLink { PcFilesView(session: session, pc: pc, path: join(f)) } label: { FolderRow(name: f) }.rise(i)
            }
            ForEach(Array((files ?? []).enumerated()), id: \.element.name) { i, f in
                Button { tick(); get(f.name) } label: {
                    HStack {
                        Label { VStack(alignment: .leading) {
                            Text(f.name).foregroundStyle(Color.primary)
                            Text(sizeText(f.size)).font(.subheadline).foregroundStyle(Color.secondary)
                        } } icon: { FileIcon(name: f.name) }
                        Spacer()
                        if busy == f.name {
                            ZStack {
                                Circle().stroke(Color.accentColor.opacity(0.2), lineWidth: 4)
                                Circle().trim(from: 0, to: progress).stroke(Color.accentColor, style: .init(lineWidth: 4, lineCap: .round)).rotationEffect(.degrees(-90)).animation(.easeOut, value: progress)
                                Image(systemName: "arrow.down").font(.caption.weight(.bold)).foregroundStyle(Color.accentColor)
                            }.frame(width: 32, height: 32).transition(.scale.combined(with: .opacity))
                        } else { Arriving(busy: false) }
                    }
                }.rise(folders.count + i)
            }
            if let files, files.isEmpty, folders.isEmpty { Text("This folder is empty.").foregroundStyle(Color.secondary) }
            else if files == nil, problem == nil { Loading().listRowBackground(Color.clear) }
        }
        .navigationTitle(path == "/" ? pc : path.split(separator: "/").last.map(String.init) ?? pc)
        .refreshable { await load() }
        .task { await load() }
        .onDisappear { job?.cancel() }
        .sheet(item: $shared) { ShareSheet(url: $0.url) }
    }

    private func join(_ n: String) -> String { path == "/" ? "/" + n : path + "/" + n }

    private func load() async {
        do {
            let r = try await Api.rpc(session, pc, "list", ["path": path])
            folders = (r["folders"] as? [Json] ?? []).compactMap { $0["name"] as? String }
            files = (r["files"] as? [Json] ?? []).compactMap { f in (f["name"] as? String).map { ($0, (f["size"] as? NSNumber)?.int64Value ?? 0) } }
            problem = nil
        } catch is CancellationError {}
        catch let e as URLError where e.code == .cancelled {}
        catch { problem = error.localizedDescription }
    }

    private func get(_ name: String) {
        guard busy == nil else { return }
        busy = name
        progress = 0
        job = Task {
            defer { busy = nil }
            do { shared = Shared(url: try await Api.read(session, pc, path: join(name)) { p in Task { @MainActor in progress = p } }) }
            catch is CancellationError {}
            catch { problem = error.localizedDescription }
        }
    }
}

struct ProgramsView: View {
    let session: Session
    let pc: String
    private struct Program: Identifiable { let id: Int; let title: String; let app: String }
    @State private var list: [Program]?
    @State private var problem: String?
    @State private var closing: Program?

    var body: some View {
        List {
            if problem != nil { Problem(text: problem) }
            ForEach(Array((list ?? []).enumerated()), id: \.element.id) { i, p in
                HStack(spacing: 12) {
                    Image(systemName: "macwindow").font(.title2).foregroundStyle(Color.accentColor)
                    VStack(alignment: .leading) { Text(p.title).lineLimit(2); Text(p.app).font(.subheadline).foregroundStyle(Color.secondary) }
                    Spacer()
                    Button("Close") { tick(.medium); closing = p }.buttonStyle(.bordered).tint(.red)
                }
                .rise(i)
                .transition(.asymmetric(insertion: .opacity, removal: .scale(scale: 0.6).combined(with: .opacity)))
            }
            if let list, list.isEmpty { Text("No program is open.").foregroundStyle(Color.secondary) }
            else if list == nil, problem == nil { Loading().listRowBackground(Color.clear) }
        }
        .navigationTitle("Open programs")
        .refreshable { await load() }
        .task { await load() }
        .confirmationDialog("Close \(closing?.app ?? "")?", isPresented: Binding(get: { closing != nil }, set: { if !$0 { closing = nil } }), titleVisibility: .visible, presenting: closing) { p in
            Button("Close", role: .destructive) {
                Task {
                    do { try await Api.control(session, pc, "windowAction", ["pid": p.id, "what": "close"]); try await Task.sleep(nanoseconds: 800_000_000) } catch { problem = error.localizedDescription }
                    await load()
                }
            }
        } message: { _ in Text("The program may still ask to save.") }
    }

    private func load() async {
        do {
            let r = try await Api.rpc(session, pc, "tasklist")
            var seen = Set<Int>()
            let open: [Program] = (r["processes"] as? [Json] ?? []).compactMap { p in
                let pid = (p["pid"] as? Int) ?? Int(p["pid"] as? String ?? "") ?? 0
                guard let t = p["windowTitle"] as? String, !t.isEmpty, pid > 0, seen.insert(pid).inserted else { return nil }
                return Program(id: pid, title: t, app: (p["name"] as? String ?? "").replacingOccurrences(of: ".exe", with: "", options: .caseInsensitive))
            }
            withAnimation(.lively) { list = open; problem = nil }
        } catch is CancellationError {}
        catch let e as URLError where e.code == .cancelled {}
        catch { problem = error.localizedDescription }
    }
}

struct ClipboardView: View {
    let session: Session
    let pc: String
    @State private var entries: [(id: Int, text: String)]?
    @State private var text = ""
    @State private var problem: String?
    @State private var note: String?

    var body: some View {
        List {
            Section("Send text to \(pc)") {
                TextField("Text", text: $text, axis: .vertical).lineLimit(1...6)
                Button("Copy it on the PC") {
                    Task {
                        do { _ = try await Api.rpc(session, pc, "clipboardWrite", ["text": text]); withAnimation(.lively) { note = "Ready to paste on \(pc)"; text = "" } } catch { problem = error.localizedDescription }
                    }
                }.disabled(text.isEmpty)
                Problem(text: problem)
            }
            Section("Copied there") {
                ForEach(entries ?? [], id: \.id) { e in
                    Button { UIPasteboard.general.string = e.text; withAnimation(.lively) { note = "Copied to this phone" } } label: { Text(e.text).lineLimit(4).foregroundStyle(Color.primary) }.rise(e.id)
                }
                if let entries, entries.isEmpty { Text("Nothing has been copied yet.").foregroundStyle(Color.secondary) }
            }
        }
        .overlay(alignment: .bottom) { DoneNote(text: $note).padding(.bottom, 14) }
        .navigationTitle("Copied text")
        .refreshable { await load() }
        .task { await load() }
    }

    private func load() async {
        do {
            let r = try await Api.rpc(session, pc, "clipboardHistory")
            entries = (r["entries"] as? [Json] ?? []).enumerated().compactMap { i, e in (e["text"] as? String).map { (i, $0) } }
        } catch is CancellationError {}
        catch let e as URLError where e.code == .cancelled {}
        catch { problem = error.localizedDescription }
    }
}
