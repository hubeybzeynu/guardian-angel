import SwiftUI

struct RoomView: View {
    @EnvironmentObject private var state: AppState
    @State private var pcs: [Pc]?
    @State private var problem: String?
    @State private var tab = Sample.page == "files" ? 1 : Sample.page == "ai" ? 2 : 0
    @Namespace private var space
    @State private var sample = ["many", "live", "pc", "connect", "terminal", "plan", "settings", "plans"].contains(Sample.page)

    var body: some View {
        TabView(selection: $tab) {
            computers.tabItem { Label("Computers", systemImage: "desktopcomputer") }.tag(0)
            NavigationStack { RoomFilesView(path: "/", pcs: pcs ?? []) }.tabItem { Label("Files", systemImage: "folder") }.tag(1)
            if let s = state.session { NavigationStack { AiView(session: s, pcs: pcs ?? []) }.tabItem { Label("AI", systemImage: "sparkles") }.tag(2) }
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
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if problem != nil { Problem(text: problem) }
                    if let pcs {
                        HStack(spacing: 10) {
                            LiveDot(on: !on.isEmpty)
                            Text(on.count == 1 ? "1 PC is on" : "\(on.count) PCs are on").contentTransition(.numericText())
                        }.font(.title3.weight(.semibold)).rise()
                        if on.count > 1, let s = state.session {
                            NavigationLink { ManyScreensView(session: s, pcs: on) } label: {
                                HStack(spacing: 14) {
                                    FourScreens().frame(width: 58, height: 40)
                                    VStack(alignment: .leading, spacing: 2) { Text("Multiple cursors").font(.headline).foregroundStyle(Color.primary); Text("Many PCs, one by one or all at once").font(.subheadline).foregroundStyle(Color.secondary) }
                                    Spacer()
                                    Image(systemName: "chevron.right").foregroundStyle(Color.secondary)
                                }.padding(16).card()
                            }.buttonStyle(Press()).rise(1)
                            NavigationLink { PlanView(session: s, pcs: on, pc: nil) } label: {
                                HStack(spacing: 14) {
                                    Image(systemName: "clock.badge.checkmark").font(.title).foregroundStyle(Color.accentColor).frame(width: 58)
                                    VStack(alignment: .leading, spacing: 2) { Text("Plan a shutdown").font(.headline).foregroundStyle(Color.primary); Text("For one PC or for all").font(.subheadline).foregroundStyle(Color.secondary) }
                                    Spacer()
                                    Image(systemName: "chevron.right").foregroundStyle(Color.secondary)
                                }.padding(16).card()
                            }.buttonStyle(Press()).rise(2)
                        }
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 14)], spacing: 14) {
                            ForEach(Array(pcs.enumerated()), id: \.element.id) { i, p in
                                if let s = state.session, p.isPc, p.online {
                                    NavigationLink { PcView(session: s, pc: p).zoomTo(p.id, space) } label: { tile(p, i).zoomFrom(p.id, space) }.buttonStyle(Press()).rise(i + 3).tilt()
                                } else { tile(p, i).rise(i + 3).tilt() }
                            }
                        }
                        if pcs.isEmpty {
                            LinkedPcs(count: 3).frame(height: 220).frame(maxWidth: .infinity)
                            Text("Install FileLink on your PC and enter the code \(state.session?.code ?? "").").foregroundStyle(.secondary)
                        }
                    } else if problem == nil { Loading() }
                }.padding()
            }
            .background(Color(.systemGroupedBackground))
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
                    else if ["live", "connect"].contains(Sample.page) { LiveView(session: s, pc: "HOME-PC") }
                    else if Sample.page == "terminal" { TerminalView(session: s, pc: "LAB-PC-03") }
                    else if Sample.page == "plan" { PlanView(session: s, pcs: Sample.pcs, pc: nil) }
                    else if Sample.page == "settings" { PcSettingsView(session: s, pc: "LAB-PC-03") }
                    else if Sample.page == "plans" { PlansView(now: "Extended") }
                    else { PcView(session: s, pc: Sample.pcs[4]) }
                }
            }
        }
    }

    private func tile(_ p: Pc, _ i: Int) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if p.isPc { MonitorView(name: p.name, on: p.online, order: i) }
            else { Image(systemName: "iphone").font(.system(size: 44)).foregroundStyle(Color.secondary).frame(maxWidth: .infinity, minHeight: 92) }
            VStack(alignment: .leading, spacing: 3) {
                Text(p.name).font(.headline).foregroundStyle(Color.primary).lineLimit(1)
                HStack(spacing: 7) {
                    LiveDot(on: p.online)
                    Text(p.online ? "On now" : p.seen.map { $0.formatted(.relative(presentation: .named)) } ?? "Off").font(.subheadline).foregroundStyle(Color.secondary).lineLimit(1)
                }
            }
        }
        .padding(12).card()
        .opacity(p.online ? 1 : 0.65)
        .accessibilityElement(children: .combine)
    }

    private func load() async {
        if Sample.on { pcs = Sample.pcs; return }
        guard let s = state.session else { return }
        do { let l = try await Api.pcs(s); withAnimation(.lively) { pcs = l; problem = nil } }
        catch is CancellationError {}
        catch let e as URLError where e.code == .cancelled {}
        catch { problem = error.localizedDescription }
    }
}

/** Four little screens that light up in turn. */
struct FourScreens: View {
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.6)) { t in
            let n = still ? -1 : Int(t.date.timeIntervalSinceReferenceDate / 0.6) % 4
            Grid(horizontalSpacing: 4, verticalSpacing: 4) {
                ForEach(0..<2, id: \.self) { y in GridRow { ForEach(0..<2, id: \.self) { x in
                    RoundedRectangle(cornerRadius: 4).fill(Color.accentColor.opacity(still || n == [0, 1, 3, 2][y * 2 + x] ? 1 : 0.3)).animation(.easeInOut(duration: 0.4), value: n)
                } } }
            }
        }.accessibilityHidden(true)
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
    @State private var sent: String?

    var body: some View {
        List {
            if problem != nil { Problem(text: problem) }
            ForEach(Array(folders.enumerated()), id: \.element.path) { i, f in
                NavigationLink { RoomFilesView(path: f.path, pcs: pcs) } label: { FolderRow(name: f.name) }.rise(i)
            }
            ForEach(Array((files ?? []).enumerated()), id: \.element.id) { i, f in
                Button { tick(); get(f) } label: {
                    HStack {
                        Label { VStack(alignment: .leading) {
                            Text(f.name).foregroundStyle(Color.primary)
                            Text(f.from.isEmpty ? sizeText(f.size) : "\(sizeText(f.size)), from \(f.from)").font(.subheadline).foregroundStyle(Color.secondary)
                        } } icon: { FileIcon(name: f.name) }
                        Spacer()
                        Arriving(busy: busy == f.id)
                    }
                }.rise(folders.count + i)
            }
            if let files, files.isEmpty, folders.isEmpty { Text("No files here yet. Send one with the plus button.").foregroundStyle(Color.secondary) }
            else if files == nil, problem == nil { Loading().listRowBackground(Color.clear) }
        }
        .overlay(alignment: .bottom) {
            VStack { if busy == "up" { Sending().transition(.move(edge: .bottom).combined(with: .opacity)) }; DoneNote(text: $sent) }.padding(.bottom, 14).animation(.lively, value: busy)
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
                do { for u in urls { try await Api.upload(s, file: u, folder: path, to: target) }; withAnimation(.lively) { sent = target.map { "Sent to \($0)" } ?? "In the room" } } catch { problem = error.localizedDescription }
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

struct FolderRow: View {
    let name: String
    @State private var open = false
    var body: some View {
        HStack(spacing: 14) {
            ZStack(alignment: .bottom) {
                RoundedRectangle(cornerRadius: 5).fill(Color.accentColor.opacity(0.6)).frame(width: 34, height: 26)
                RoundedRectangle(cornerRadius: 2).fill(.white).frame(width: 24, height: 18).offset(y: open ? -10 : -4)
                RoundedRectangle(cornerRadius: 5).fill(Color.accentColor).frame(width: 34, height: 20).rotation3DEffect(.degrees(open ? -28 : 0), axis: (1, 0, 0), anchor: .bottom)
            }.frame(width: 38, height: 34, alignment: .bottom).accessibilityHidden(true)
            Text(name)
        }
        .padding(.vertical, 3)
        .onAppear { withAnimation(.lively.delay(0.35)) { open = true }; withAnimation(.lively.delay(0.9)) { open = false } }
    }
}

struct FileIcon: View {
    let name: String
    private var kind: (String, Color) {
        switch (name as NSString).pathExtension.lowercased() {
        case "pdf": return ("doc.richtext.fill", .red)
        case "xlsx", "csv", "xls": return ("tablecells.fill", .green)
        case "pptx", "ppt": return ("rectangle.on.rectangle.angled.fill", .orange)
        case "jpg", "jpeg", "png", "heic", "gif": return ("photo.fill", .purple)
        case "mp4", "mov", "mkv": return ("film.fill", .pink)
        case "zip", "rar", "7z": return ("doc.zipper", .brown)
        default: return ("doc.fill", .blue)
        }
    }
    var body: some View { Image(systemName: kind.0).font(.title2).foregroundStyle(kind.1).frame(width: 34).accessibilityHidden(true) }
}

/** The arrow that brings a file: it falls into its tray again and again while the file is on the way. */
struct Arriving: View {
    let busy: Bool
    @State private var down = false
    var body: some View {
        ZStack {
            Image(systemName: "tray").font(.body.weight(.medium)).offset(y: 5)
            Image(systemName: "arrow.down").font(.footnote.weight(.bold)).offset(y: busy ? (down ? 3 : -13) : -5).opacity(busy && down ? 0 : 1)
        }
        .foregroundStyle(busy ? Color.accentColor : Color.secondary)
        .frame(width: 30, height: 34)
        .onChange(of: busy) { b in
            down = false
            if b { withAnimation(.easeIn(duration: 0.6).repeatForever(autoreverses: false)) { down = true } }
        }
        .accessibilityLabel(busy ? "Downloading" : "Download")
    }
}

/** A paper plane that crosses the line while files are sent. */
struct Sending: View {
    @State private var over = false
    var body: some View {
        HStack(spacing: 14) {
            ZStack(alignment: .leading) {
                Capsule().fill(Color.accentColor.opacity(0.2)).frame(width: 96, height: 4)
                Image(systemName: "paperplane.fill").foregroundStyle(Color.accentColor).rotationEffect(.degrees(45)).offset(x: over ? 80 : -6)
            }
            Text("Sending").font(.callout.weight(.medium))
        }
        .padding(.horizontal, 20).padding(.vertical, 13).background(.thickMaterial, in: Capsule())
        .onAppear { withAnimation(.easeInOut(duration: 1.1).repeatForever(autoreverses: false)) { over = true } }
    }
}
