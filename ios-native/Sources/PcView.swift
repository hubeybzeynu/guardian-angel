import SwiftUI

/** Everything that can be done with one PC. */
struct PcView: View {
    let session: Session
    let pc: Pc
    @State private var note: String?
    @State private var problem: String?
    @State private var message = false
    @State private var text = ""
    @State private var power: Power?

    private enum Power: String, Identifiable, CaseIterable {
        case lock, sleep, restart, shutdown
        var id: String { rawValue }
        var title: String { ["lock": "Lock", "sleep": "Sleep", "restart": "Restart", "shutdown": "Shut down"][rawValue]! }
        var icon: String { ["lock": "lock", "sleep": "moon", "restart": "arrow.clockwise", "shutdown": "power"][rawValue]! }
    }

    var body: some View {
        List {
            Section {
                NavigationLink { LiveView(session: session, pc: pc.name) } label: { Label("Live screen", systemImage: "display") }
                NavigationLink { PcFilesView(session: session, pc: pc.name, path: "/") } label: { Label("Files on this PC", systemImage: "folder") }
                NavigationLink { ProgramsView(session: session, pc: pc.name) } label: { Label("Open programs", systemImage: "macwindow.on.rectangle") }
                NavigationLink { ClipboardView(session: session, pc: pc.name) } label: { Label("Copied text", systemImage: "doc.on.clipboard") }
                Button { text = ""; message = true } label: { Label("Send a message", systemImage: "text.bubble") }
            }
            Section("Power") {
                ForEach(Power.allCases) { p in
                    Button(role: p == .shutdown ? .destructive : nil) { power = p } label: { Label(p.title, systemImage: p.icon) }
                }
            }
            if note != nil || problem != nil {
                Section { if let note { Label(note, systemImage: "checkmark.circle.fill").foregroundStyle(.green) }; Problem(text: problem) }
            }
        }
        .navigationTitle(pc.name)
        .navigationBarTitleDisplayMode(.inline)
        .alert("Message on \(pc.name)", isPresented: $message) {
            TextField("Please go back to the task", text: $text)
            Button("Cancel", role: .cancel) {}
            Button("Send") { run("Message sent") { try await Api.control(session, pc.name, "alert", ["title": "Message", "content": text, "kind": "warning"]) } }
        }
        .confirmationDialog(power.map { "\($0.title) \(pc.name)?" } ?? "", isPresented: Binding(get: { power != nil }, set: { if !$0 { power = nil } }), titleVisibility: .visible, presenting: power) { p in
            Button(p.title, role: p == .lock ? nil : .destructive) { run("\(p.title): sent to the PC") { try await Api.control(session, pc.name, p.rawValue, ["seconds": 0]) } }
        } message: { p in Text(p == .lock ? "The person there has to sign in again." : "Work that is not saved there can be lost.") }
    }

    private func run(_ done: String, _ work: @escaping () async throws -> Json) {
        note = nil
        problem = nil
        Task { do { _ = try await work(); note = done } catch { problem = error.localizedDescription } }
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
            ForEach(folders, id: \.self) { f in
                NavigationLink { PcFilesView(session: session, pc: pc, path: join(f)) } label: { Label(f, systemImage: "folder.fill") }
            }
            ForEach(files ?? [], id: \.name) { f in
                Button { get(f.name) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Label { VStack(alignment: .leading) {
                            Text(f.name).foregroundStyle(Color.primary)
                            Text(sizeText(f.size)).font(.subheadline).foregroundStyle(Color.secondary)
                        } } icon: { Image(systemName: "doc") }
                        if busy == f.name { ProgressView(value: progress) }
                    }
                }
            }
            if let files, files.isEmpty, folders.isEmpty { Text("This folder is empty.").foregroundStyle(Color.secondary) }
            else if files == nil, problem == nil { HStack { Spacer(); ProgressView(); Spacer() } }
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
            ForEach(list ?? []) { p in
                HStack {
                    VStack(alignment: .leading) { Text(p.title).lineLimit(2); Text(p.app).font(.subheadline).foregroundStyle(Color.secondary) }
                    Spacer()
                    Button("Close") { closing = p }.buttonStyle(.bordered).tint(.red)
                }
            }
            if let list, list.isEmpty { Text("No program is open.").foregroundStyle(Color.secondary) }
            else if list == nil, problem == nil { HStack { Spacer(); ProgressView(); Spacer() } }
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
            list = (r["processes"] as? [Json] ?? []).compactMap { p in
                let pid = (p["pid"] as? Int) ?? Int(p["pid"] as? String ?? "") ?? 0
                guard let t = p["windowTitle"] as? String, !t.isEmpty, pid > 0, seen.insert(pid).inserted else { return nil }
                return Program(id: pid, title: t, app: (p["name"] as? String ?? "").replacingOccurrences(of: ".exe", with: "", options: .caseInsensitive))
            }
            problem = nil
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
                        do { _ = try await Api.rpc(session, pc, "clipboardWrite", ["text": text]); note = "Ready to paste on \(pc)"; text = "" } catch { problem = error.localizedDescription }
                    }
                }.disabled(text.isEmpty)
                if let note { Label(note, systemImage: "checkmark.circle.fill").foregroundStyle(.green) }
                Problem(text: problem)
            }
            Section("Copied there") {
                ForEach(entries ?? [], id: \.id) { e in
                    Button { UIPasteboard.general.string = e.text; note = "Copied to this phone" } label: { Text(e.text).lineLimit(4).foregroundStyle(Color.primary) }
                }
                if let entries, entries.isEmpty { Text("Nothing has been copied yet.").foregroundStyle(Color.secondary) }
            }
        }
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
