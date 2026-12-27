import SwiftUI

struct SignInView: View {
    @EnvironmentObject private var state: AppState
    @State private var creating = false
    @State private var name = ""
    @State private var password = ""
    @State private var agreed = false
    @State private var busy = false
    @State private var problem: String?
    @State private var created: (User, String)?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                LinkedPcs().frame(height: 250).frame(maxWidth: .infinity)
                Text(creating ? "Create your account" : "Your PCs, on your phone")
                    .font(.system(size: 34, weight: .heavy)).fixedSize(horizontal: false, vertical: true)
                    .id(creating).transition(.push(from: .trailing)).rise(2)
                Text(creating ? "One account for all your rooms and PCs." : "Sign in with your FileLink account.")
                    .foregroundStyle(.secondary).rise(3)
                VStack(spacing: 12) {
                    TextField("Username", text: $name)
                        .textContentType(.username).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Divider()
                    SecureField("Password", text: $password)
                        .textContentType(creating ? .newPassword : .password)
                        .onSubmit(go)
                }
                .padding(16)
                .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .shake(on: problem, when: problem != nil).rise(4)
                if creating {
                    Toggle("I am 13 or older and accept the terms", isOn: $agreed).font(.callout)
                    HStack(spacing: 20) {
                        Link("Terms", destination: URL(string: Api.site + "/terms")!)
                        Link("Privacy", destination: URL(string: Api.site + "/privacy")!)
                    }.font(.callout)
                }
                Problem(text: problem)
                WideButton(title: creating ? "Create account" : "Sign in", busy: busy, action: go)
                    .disabled(name.count < 3 || password.count < 6 || (creating && !agreed)).rise(5)
                Button(creating ? "I have an account" : "Create an account") {
                    withAnimation(.lively) { creating.toggle(); problem = nil }
                }
                .frame(maxWidth: .infinity, minHeight: 44)
            }
            .padding(24)
            .frame(maxWidth: 460)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .alert("Keep this code", isPresented: Binding(get: { created != nil }, set: { _ in })) {
            Button("Copy and go on") {
                UIPasteboard.general.string = created?.1
                state.user = created?.0
            }
        } message: {
            Text("\(created?.1 ?? "")\n\nIt is the only way back into your account when you forget the password.")
        }
    }

    private func go() {
        guard !busy else { return }
        busy = true
        problem = nil
        Task {
            defer { busy = false }
            do {
                let n = name.trimmingCharacters(in: .whitespaces)
                if creating {
                    let r = try await Api.signup(n, password)
                    if r.1.isEmpty { state.user = r.0 } else { created = r }
                } else {
                    state.user = try await Api.login(n, password)
                }
            } catch { withAnimation(.lively) { problem = error.localizedDescription }; UINotificationFeedbackGenerator().notificationOccurred(.error) }
        }
    }
}
