import SwiftUI

struct RoomsView: View {
    @EnvironmentObject private var state: AppState
    @State private var rooms: [Room]?
    @State private var problem: String?
    @State private var opening: String?
    @State private var asking: Ask?
    @State private var text = ""
    @State private var settings = false

    private enum Ask: Identifiable { case join, create; var id: Self { self } }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if problem != nil { Problem(text: problem) }
                    if let rooms {
                        ForEach(Array(rooms.enumerated()), id: \.element.id) { i, r in
                            Button { tick(); open(r.code) } label: { room(r, i) }.buttonStyle(Press()).rise(i)
                        }
                        if rooms.isEmpty {
                            LinkedPcs(centre: "house", count: 3).frame(height: 220).frame(maxWidth: .infinity)
                            Text("You have no room yet. Create one, then connect your PC with its code.").foregroundStyle(.secondary).rise(3)
                        }
                    } else if problem == nil { Loading() }
                    HStack(spacing: 12) {
                        action("Join with a code", "number") { text = ""; asking = .join }
                        action("Create a room", "plus") { text = ""; asking = .create }
                    }.rise((rooms?.count ?? 0) + 2)
                }.padding()
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Rooms")
            .toolbar { Button { settings = true } label: { Image(systemName: "person.crop.circle") }.accessibilityLabel("Account") }
            .refreshable { await load() }
            .task { await load() }
            .sheet(isPresented: $settings) { AccountView() }
            .alert(asking == .create ? "Name of the room" : "Room code", isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), presenting: asking) { a in
                TextField(a == .create ? "Computer Lab" : "ABC123", text: $text)
                    .textInputAutocapitalization(a == .create ? .words : .characters)
                Button("Cancel", role: .cancel) {}
                Button(a == .create ? "Create" : "Join") {
                    let t = text.trimmingCharacters(in: .whitespaces)
                    if !t.isEmpty { a == .create ? create(t) : open(t.uppercased()) }
                }
            }
        }
    }

    private func room(_ r: Room, _ i: Int) -> some View {
        HStack(spacing: 16) {
            MonitorView(name: r.code, on: r.online > 0, order: i).frame(width: 74)
            VStack(alignment: .leading, spacing: 5) {
                Text(r.name).font(.title3.weight(.bold)).foregroundStyle(Color.primary)
                HStack(spacing: 8) {
                    LiveDot(on: r.online > 0)
                    Text(r.online == 0 ? "No PC is on" : "\(r.online) of \(r.devices) on").foregroundStyle(Color.secondary)
                }
            }
            Spacer()
            if opening == r.code { ProgressView() } else { Image(systemName: "chevron.right").foregroundStyle(Color.secondary) }
        }
        .padding(16).card()
        .scaleEffect(opening == r.code ? 1.03 : 1).animation(.lively, value: opening)
    }

    private func action(_ title: String, _ icon: String, _ go: @escaping () -> Void) -> some View {
        Button { tick(); go() } label: {
            VStack(spacing: 8) { Image(systemName: icon).font(.title2.weight(.semibold)); Text(title).font(.subheadline.weight(.semibold)) }
                .frame(maxWidth: .infinity, minHeight: 84).card()
        }.buttonStyle(Press())
    }

    private func load() async {
        if Sample.on { rooms = Sample.rooms; return }
        guard let u = state.user else { return }
        do { let r = try await Api.rooms(u); withAnimation(.lively) { rooms = r; problem = nil } }
        catch is CancellationError {}
        catch let e as ApiError where e.status == 401 { state.signOut() }
        catch { problem = error.localizedDescription }
    }

    private func open(_ code: String) {
        opening = code
        Task {
            defer { opening = nil }
            do { try await state.open(code) } catch { problem = error.localizedDescription }
        }
    }

    private func create(_ name: String) {
        guard let u = state.user else { return }
        Task {
            do { open(try await Api.createRoom(name, u)) } catch { problem = error.localizedDescription }
        }
    }
}

struct AccountView: View {
    @EnvironmentObject private var state: AppState
    @Environment(\.dismiss) private var dismiss
    @State private var deleting = false
    @State private var password = ""
    @State private var problem: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent("Name", value: state.user?.shown ?? "")
                    NavigationLink { PlansView(now: state.user?.tierLabel ?? "") } label: { LabeledContent("Plan", value: state.user?.tierLabel ?? "") }
                }
                Section {
                    Link("Terms", destination: URL(string: Api.site + "/terms")!)
                    Link("Privacy", destination: URL(string: Api.site + "/privacy")!)
                }
                Section {
                    Button("Sign out") { dismiss(); state.signOut() }
                    Button("Delete account", role: .destructive) { password = ""; deleting = true }
                    Problem(text: problem)
                }
            }
            .navigationTitle("Account")
            .toolbar { Button("Done") { dismiss() } }
            .alert("Delete your account?", isPresented: $deleting) {
                SecureField("Password", text: $password)
                Button("Cancel", role: .cancel) {}
                Button("Delete", role: .destructive) {
                    Task {
                        do {
                            _ = try await Api.call("deleteAccount", ["password": password], user: state.user)
                            dismiss()
                            state.signOut()
                        } catch { problem = error.localizedDescription }
                    }
                }
            } message: { Text("Your account and the rooms you own are deleted. This cannot be undone.") }
        }
    }
}
