import SwiftUI

@main
struct FileLinkApp: App {
    @StateObject private var state = AppState()

    var body: some Scene {
        WindowGroup {
            ZStack {
                if state.user == nil { SignInView().transition(.opacity.combined(with: .scale(scale: 1.08))) }
                else if state.session == nil { RoomsView().transition(.asymmetric(insertion: .opacity.combined(with: .scale(scale: 0.92)), removal: .opacity.combined(with: .scale(scale: 1.1)))) }
                else { RoomView().transition(.asymmetric(insertion: .opacity.combined(with: .scale(scale: 0.86)), removal: .opacity.combined(with: .scale(scale: 0.9)))) }
            }
            .animation(.lively, value: state.user == nil)
            .animation(.lively, value: state.session)
            .environmentObject(state)
            .tint(.accentColor)
        }
    }
}

/** What went wrong, in words, where it happened. */
struct Problem: View {
    let text: String?
    var body: some View {
        if let text {
            Label(text, systemImage: "exclamationmark.circle.fill")
                .foregroundStyle(.red)
                .font(.callout)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isStaticText)
                .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}

struct WideButton: View {
    let title: String
    var busy = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            ZStack {
                Text(title).opacity(busy ? 0 : 1)
                if busy { ProgressView().tint(.white) }
            }
            .font(.headline)
            .frame(maxWidth: .infinity, minHeight: 34)
        }
        .buttonStyle(.borderedProminent)
        .buttonBorderShape(.roundedRectangle(radius: 14))
        .controlSize(.large)
        .disabled(busy)
    }
}

/** The system's sheet to save or send a file. */
struct ShareSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ c: UIActivityViewController, context: Context) {}
}

struct Shared: Identifiable {
    let url: URL
    var id: String { url.path }
}

func sizeText(_ n: Int64) -> String { ByteCountFormatter.string(fromByteCount: n, countStyle: .file) }
