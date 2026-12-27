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
            List {
                if problem != nil { Problem(text: problem) }
                if let rooms {
                    ForEach(rooms) { r in
                        Button { open(r.code) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(r.name).font(.headline).foregroundStyle(Color.primary)
                                    Text(r.online == 0 ? "No PC is on" : "\(r.online) of \(r.devices) on").foregroundStyle(.secondary)
                                }
                                Spacer()
                                if opening == r.code { ProgressView() } else { Image(systemName: "chevron.right").foregroundStyle(.tertiary) }
                            }
                            .padding(.vertical, 6)
                        }
                    }
                    if rooms.isEmpty {
                        Text("You have no room yet. Create one, then connect your PC with its code.").foregroundStyle(.secondary)
                    }
                } else if problem == nil {
                    HStack { Spacer(); ProgressView(); Spacer() }
                }
                Section {
                    Button { text = ""; asking = .join } label: { Label("Join with a code", systemImage: "number") }
                    Button { text = ""; asking = .create } label: { Label("Create a room", systemImage: "plus") }
                }
            }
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

    private func load() async {
        guard let u = state.user else { return }
        do { rooms = try await Api.rooms(u); problem = nil }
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
                    LabeledContent("Plan", value: state.user?.tierLabel ?? "")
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
