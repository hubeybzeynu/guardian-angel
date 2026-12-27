import SwiftUI

struct RoomView: View {
    @EnvironmentObject private var state: AppState
    @State private var pcs: [Pc]?
    @State private var problem: String?
    @State private var tab = Sample.page == "files" ? 1 : 0
    @State private var sample = ["many", "live", "pc"].contains(Sample.page)

    var body: some View {
        TabView(selection: $tab) {
            computers.tabItem { Label("Computers", systemImage: "desktopcomputer") }.tag(0)
            NavigationStack { RoomFilesView(path: "/", pcs: pcs ?? []) }.tabItem { Label("Files", systemImage: "folder") }.tag(1)
        }
        .task {
            while !Task.isCancelled {
                await load()
                try? await Task.sleep(nanoseconds: 8_000_000_000)
            }
        }
    }

    private var on: [Pc] { (pcs ?? []).filter { $0.online && $0.isPc } }

    private var computers: some View {
        NavigationStack {
            List {
                if problem != nil { Problem(text: problem) }
                if on.count > 1, let s = state.session {
                    NavigationLink { ManyScreensView(session: s, pcs: on) } label: {
                        Label("Several screens at once", systemImage: "rectangle.split.2x2").font(.headline).padding(.vertical, 6)
                    }
                }
                if let pcs {
                    Section(on.isEmpty ? "No PC is on" : "\(on.count) on") {
                        ForEach(pcs) { p in
                            if let s = state.session, p.isPc {
                                NavigationLink { PcView(session: s, pc: p) } label: { row(p) }.disabled(!p.online)
                            } else { row(p) }
                        }
                    }
                    if pcs.isEmpty {
                        Text("Install FileLink on your PC and enter the code \(state.session?.code ?? "").").foregroundStyle(Color.secondary)
                    }
                } else if problem == nil { HStack { Spacer(); ProgressView(); Spacer() } }
            }
            .navigationTitle(state.session?.name ?? "Room")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Rooms") { state.leave() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { UIPasteboard.general.string = state.session?.code } label: {
                        Label(state.session?.code ?? "", systemImage: "doc.on.doc").labelStyle(.titleAndIcon)
                    }.accessibilityLabel("Copy the room code")
                }
            }
            .refreshable { await load() }
            .navigationDestination(isPresented: $sample) {
                if let s = state.session {
                    if Sample.page == "many" { ManyScreensView(session: s, pcs: Sample.pcs.filter(\.online)) }
                    else if Sample.page == "live" { LiveView(session: s, pc: "HOME-PC") }
                    else { PcView(session: s, pc: Sample.pcs[4]) }
                }
            }
        }
    }

    private func row(_ p: Pc) -> some View {
        HStack(spacing: 14) {
            Image(systemName: p.isPc ? "desktopcomputer" : "iphone").font(.title2).foregroundStyle(p.online ? Color.accentColor : .secondary).frame(width: 34)
            VStack(alignment: .leading, spacing: 2) {
                Text(p.name).font(.headline)
                Text(p.online ? "On now" : p.seen.map { "Last on " + $0.formatted(.relative(presentation: .named)) } ?? "Off").font(.subheadline).foregroundStyle(Color.secondary)
            }
        }
        .padding(.vertical, 5)
        .opacity(p.online ? 1 : 0.6)
    }

    private func load() async {
        if Sample.on { pcs = Sample.pcs; return }
        guard let s = state.session else { return }
        do { pcs = try await Api.pcs(s); problem = nil }
        catch is CancellationError {}
        catch let e as URLError where e.code == .cancelled {}
        catch { problem = error.localizedDescription }
    }
}

/** The files kept in the room itself. */
struct RoomFilesView: View {
    @EnvironmentObject private var state: AppState
    let path: String
    let pcs: [Pc]
    @State private var folders: [(name: String, path: String)] = []
    @State private var files: [RoomFile]?
    @State private var problem: String?
    @State private var busy: String?
    @State private var shared: Shared?
    @State private var picking = false
    @State private var target: String?

    var body: some View {
        List {
            if problem != nil { Problem(text: problem) }
            ForEach(folders, id: \.path) { f in
                NavigationLink { RoomFilesView(path: f.path, pcs: pcs) } label: { Label(f.name, systemImage: "folder.fill") }
            }
            ForEach(files ?? []) { f in
                Button { get(f) } label: {
                    HStack {
                        Label { VStack(alignment: .leading) {
                            Text(f.name).foregroundStyle(Color.primary)
                            Text(f.from.isEmpty ? sizeText(f.size) : "\(sizeText(f.size)), from \(f.from)").font(.subheadline).foregroundStyle(Color.secondary)
                        } } icon: { Image(systemName: "doc") }
                        Spacer()
                        if busy == f.id { ProgressView() } else { Image(systemName: "square.and.arrow.down").foregroundStyle(Color.secondary) }
                    }
                }
            }
            if let files, files.isEmpty, folders.isEmpty { Text("No files here yet. Send one with the plus button.").foregroundStyle(Color.secondary) }
            else if files == nil, problem == nil { HStack { Spacer(); ProgressView(); Spacer() } }
            if busy == "up" { HStack { ProgressView(); Text("Sending") } }
        }
        .navigationTitle(path == "/" ? "Files" : path.split(separator: "/").last.map(String.init) ?? "Files")
        .toolbar {
            Menu {
                Button("Into this room") { target = nil; picking = true }
                ForEach(pcs.filter { $0.isPc }) { p in Button("To \(p.name)") { target = p.name; picking = true } }
            } label: { Image(systemName: "plus") }.accessibilityLabel("Send a file")
        }
        .refreshable { await load() }
        .task { await load() }
        .sheet(item: $shared) { ShareSheet(url: $0.url) }
        .fileImporter(isPresented: $picking, allowedContentTypes: [.item], allowsMultipleSelection: true) { r in
            guard let s = state.session, case let .success(urls) = r else { return }
            busy = "up"
            problem = nil
            Task {
                defer { busy = nil }
                do { for u in urls { try await Api.upload(s, file: u, folder: path, to: target) } } catch { problem = error.localizedDescription }
                await load()
            }
        }
    }

    private func load() async {
        if Sample.on {
            folders = path == "/" ? [("Homework", "/Homework"), ("Exams", "/Exams")] : []
            files = [RoomFile(id: "1", name: "Project_Report.pdf", size: 2_411_520, from: "HOME-PC"), RoomFile(id: "2", name: "Budget_2026.xlsx", size: 61_440, from: "LAB-PC-04"), RoomFile(id: "3", name: "Lab_Schedule.docx", size: 52_224, from: "LAB-PC-01")]
            return
        }
        guard let s = state.session else { return }
        do { (folders, files) = try await Api.files(s, path: path); problem = nil }
        catch is CancellationError {}
        catch let e as URLError where e.code == .cancelled {}
        catch { problem = error.localizedDescription }
    }

    private func get(_ f: RoomFile) {
        guard let s = state.session, busy == nil else { return }
        busy = f.id
        Task {
            defer { busy = nil }
            do { shared = Shared(url: try await Api.download(s, f)) } catch { problem = error.localizedDescription }
        }
    }
}
