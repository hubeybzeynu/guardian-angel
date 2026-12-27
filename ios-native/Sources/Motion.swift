import SwiftUI

// All movement of the app in one place. With "Reduce Motion" switched on in the phone's settings things only fade.

extension Animation {
    static let lively = Animation.spring(response: 0.5, dampingFraction: 0.72)
    static let quick = Animation.spring(response: 0.28, dampingFraction: 0.7)
}

/** Comes up from below, one after the other. */
private struct Rise: ViewModifier {
    let order: Int
    @State private var here = false
    @Environment(\.accessibilityReduceMotion) private var still
    func body(content: Content) -> some View {
        content
            .opacity(here ? 1 : 0)
            .offset(y: here || still ? 0 : 34)
            .scaleEffect(here || still ? 1 : 0.94, anchor: .bottom)
            .onAppear { withAnimation(.lively.delay(Double(min(order, 12)) * 0.055)) { here = true } }
    }
}

/** A short shake, for something that was refused. */
private struct Shake: GeometryEffect {
    var animatableData: CGFloat
    func effectValue(size: CGSize) -> ProjectionTransform {
        ProjectionTransform(CGAffineTransform(translationX: 9 * sin(animatableData * .pi * 6), y: 0))
    }
}

private struct ShakeOn<T: Equatable>: ViewModifier {
    let value: T
    let when: Bool
    @State private var n: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var still
    func body(content: Content) -> some View {
        content.modifier(Shake(animatableData: n)).onChange(of: value) { _ in
            guard when, !still else { return }
            n = 0
            withAnimation(.linear(duration: 0.45)) { n = 1 }
        }
    }
}

extension View {
    func rise(_ order: Int = 0) -> some View { modifier(Rise(order: order)) }
    func shake<T: Equatable>(on value: T, when: Bool) -> some View { modifier(ShakeOn(value: value, when: when)) }
    /** The standard surface of the app. */
    func card(_ radius: CGFloat = 16) -> some View {
        background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: radius, style: .continuous))
    }
}

/** Buttons give way under the finger. */
struct Press: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .contentShape(Rectangle())
            .scaleEffect(configuration.isPressed ? 0.95 : 1)
            .brightness(configuration.isPressed ? 0.05 : 0)
            .animation(.quick, value: configuration.isPressed)
    }
}

func tick(_ style: UIImpactFeedbackGenerator.FeedbackStyle = .light) { UIImpactFeedbackGenerator(style: style).impactOccurred() }
func cheer() { UINotificationFeedbackGenerator().notificationOccurred(.success) }

/** Something is on: a ring runs out of the dot again and again. */
struct LiveDot: View {
    var on = true
    @State private var out = false
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        Circle().fill(on ? Color.green : Color(.systemGray3)).frame(width: 9, height: 9)
            .background {
                if on, !still {
                    Circle().stroke(Color.green, lineWidth: 2).scaleEffect(out ? 2.6 : 1).opacity(out ? 0 : 0.8)
                        .animation(.easeOut(duration: 1.7).repeatForever(autoreverses: false), value: out)
                        .onAppear { out = true }
                }
            }
            .accessibilityHidden(true)
    }
}

/** A tick that draws itself. */
struct DrawnCheck: View {
    @State private var done: CGFloat = 0
    var body: some View {
        ZStack {
            Circle().trim(from: 0, to: done).stroke(Color.green, style: .init(lineWidth: 2.5, lineCap: .round)).rotationEffect(.degrees(-90))
            Path { p in p.move(to: .init(x: 6.5, y: 12.5)); p.addLine(to: .init(x: 10.5, y: 16.5)); p.addLine(to: .init(x: 17.5, y: 8.5)) }
                .trim(from: 0, to: done).stroke(Color.green, style: .init(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
        }
        .frame(width: 24, height: 24)
        .onAppear { withAnimation(.easeOut(duration: 0.55)) { done = 1 } }
        .accessibilityHidden(true)
    }
}

/** What was done, with the tick. It leaves by itself. */
struct DoneNote: View {
    @Binding var text: String?
    var body: some View {
        if let t = text {
            HStack(spacing: 10) { DrawnCheck(); Text(t).font(.callout.weight(.medium)) }
                .padding(.horizontal, 18).padding(.vertical, 12)
                .background(.thickMaterial, in: Capsule())
                .shadow(color: .black.opacity(0.18), radius: 14, y: 6)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .task(id: t) {
                    cheer()
                    try? await Task.sleep(nanoseconds: 2_600_000_000)
                    if !Task.isCancelled { withAnimation(.lively) { text = nil } }
                }
        }
    }
}

/** A PC as the monitor it is. Its screen lights up when the PC is on, like an old picture tube: first a line, then the picture. */
struct MonitorView: View {
    let name: String
    let on: Bool
    var order = 0
    @State private var line: CGFloat = 0
    @State private var open: CGFloat = 0.02
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                RoundedRectangle(cornerRadius: 9, style: .continuous).fill(Color(white: 0.3))
                RoundedRectangle(cornerRadius: 5, style: .continuous).fill(.black).padding(5)
                if on {
                    MiniDesktop(seed: name.unicodeScalars.reduce(0) { $0 + Int($1.value) })
                        .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                        .scaleEffect(x: line, y: open)
                        .padding(5)
                }
            }
            .aspectRatio(16 / 10, contentMode: .fit)
            .shadow(color: on ? Color.accentColor.opacity(0.35 * open) : .clear, radius: 14)
            Rectangle().fill(Color(white: 0.36)).frame(width: 22, height: 8)
            Capsule().fill(Color(white: 0.42)).frame(width: 46, height: 5)
        }
        .onAppear(perform: light)
        .onChange(of: on) { _ in line = 0; open = 0.02; light() }
        .accessibilityHidden(true)
    }

    private func light() {
        guard on else { return }
        if still { line = 1; open = 1; return }
        let wait = 0.25 + Double(min(order, 12)) * 0.09
        withAnimation(.easeOut(duration: 0.18).delay(wait)) { line = 1 }
        withAnimation(.spring(response: 0.42, dampingFraction: 0.75).delay(wait + 0.18)) { open = 1 }
    }
}

/** A small moving desktop: text is written, a chart grows. */
struct MiniDesktop: View {
    let seed: Int
    @Environment(\.accessibilityReduceMotion) private var still
    private static let walls: [[Color]] = [
        [Color(red: 0.04, green: 0.15, blue: 0.27), Color(red: 0.11, green: 0.39, blue: 0.72)],
        [Color(red: 0.06, green: 0.23, blue: 0.2), Color(red: 0.18, green: 0.56, blue: 0.42)],
        [Color(red: 0.17, green: 0.09, blue: 0.28), Color(red: 0.63, green: 0.29, blue: 0.54)],
    ]
    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 20, paused: still)) { t in
            Canvas { g, size in
                let now = still ? 3 : t.date.timeIntervalSinceReferenceDate + Double(seed)
                let w = size.width, h = size.height
                let wall = Self.walls[seed % 3]
                g.fill(Path(CGRect(origin: .zero, size: size)), with: .linearGradient(Gradient(colors: wall), startPoint: .zero, endPoint: CGPoint(x: w, y: h)))
                let dark = seed % 2 == 0
                g.fill(Path(roundedRect: CGRect(x: w * 0.09, y: h * 0.1, width: w * 0.82, height: h * 0.76), cornerRadius: w * 0.025), with: .color(dark ? Color(white: 0.1) : .white))
                let written = now.truncatingRemainder(dividingBy: 9) / 7
                let colors: [Color] = dark ? [.blue, .purple, .green, .orange] : [Color(white: 0.6), Color(white: 0.7)]
                for i in 0..<6 {
                    let full = w * (0.18 + 0.05 * Double((seed + i * 3) % 5))
                    let part = min(1, max(0, written * 6 - Double(i)))
                    if part > 0 { g.fill(Path(roundedRect: CGRect(x: w * 0.15, y: h * (0.2 + 0.095 * Double(i)), width: full * part, height: h * 0.04), cornerRadius: 1), with: .color(colors[i % colors.count])) }
                }
                for i in 0..<4 {
                    let bar = h * (0.16 + 0.12 * (1 + sin(now * 0.8 + Double(i + seed))))
                    g.fill(Path(CGRect(x: w * (0.58 + 0.07 * Double(i)), y: h * 0.76 - bar, width: w * 0.045, height: bar)), with: .color(.accentColor))
                }
            }
        }
    }
}

/** Phone and PCs that find each other: light runs along the lines between them. Used while signing in and while connecting. */
struct LinkedPcs: View {
    var centre = "iphone"
    var count = 5
    @State private var began = Date()
    @Environment(\.accessibilityReduceMotion) private var still

    private func place(_ i: Int, _ s: CGSize, _ t: Double) -> CGPoint {
        let a = Double(i) / Double(count) * 2 * .pi - .pi / 2 + (still ? 0 : sin(t * 0.25) * 0.16)
        return CGPoint(x: s.width / 2 + cos(a) * s.width * 0.39, y: s.height / 2 + sin(a) * s.height * 0.37 + (still ? 0 : sin(t * 1.3 + Double(i)) * 4))
    }

    var body: some View {
        TimelineView(.animation(paused: still)) { line in
            let t = still ? 9 : line.date.timeIntervalSince(began)
            Canvas { g, s in
                let mid = CGPoint(x: s.width / 2, y: s.height / 2)
                for i in 0..<count {
                    let p = place(i, s, t)
                    let reach = min(1, max(0, (t - 0.3 - Double(i) * 0.16) / 0.6))
                    let end = CGPoint(x: mid.x + (p.x - mid.x) * reach, y: mid.y + (p.y - mid.y) * reach)
                    g.stroke(Path { $0.move(to: mid); $0.addLine(to: end) }, with: .color(.accentColor.opacity(0.35)), lineWidth: 2)
                    if reach >= 1 {
                        let k = (t * 0.55 + Double(i) * 0.37).truncatingRemainder(dividingBy: 1)
                        let q = i % 2 == 0 ? k : 1 - k
                        let at = CGPoint(x: mid.x + (p.x - mid.x) * q, y: mid.y + (p.y - mid.y) * q)
                        g.fill(Path(ellipseIn: CGRect(x: at.x - 9, y: at.y - 9, width: 18, height: 18)), with: .color(.accentColor.opacity(0.2)))
                        g.fill(Path(ellipseIn: CGRect(x: at.x - 4, y: at.y - 4, width: 8, height: 8)), with: .color(.accentColor))
                    }
                    draw("desktopcomputer", at: p, size: 34, scale: pop(t - 0.55 - Double(i) * 0.16), in: &g)
                }
                for i in 0..<2 where !still {
                    let k = (t * 0.45 + Double(i) * 0.5).truncatingRemainder(dividingBy: 1)
                    let r = 30 + 46 * k
                    g.stroke(Path(ellipseIn: CGRect(x: mid.x - r, y: mid.y - r, width: r * 2, height: r * 2)), with: .color(.accentColor.opacity(0.4 * (1 - k))), lineWidth: 2)
                }
                draw(centre, at: mid, size: 40, scale: pop(t), in: &g)
            }
        }
        .accessibilityHidden(true)
    }

    /** From nothing to full size, a little too far, and back. */
    private func pop(_ t: Double) -> Double { t <= 0 ? 0 : min(1.15, 1 - exp(-7 * t) * cos(9 * t)) }

    private func draw(_ symbol: String, at p: CGPoint, size: CGFloat, scale: Double, in g: inout GraphicsContext) {
        guard scale > 0.01 else { return }
        let r = size * 0.86 * scale
        g.fill(Path(ellipseIn: CGRect(x: p.x - r, y: p.y - r, width: r * 2, height: r * 2)), with: .color(Color(.secondarySystemBackground)))
        g.draw(Text(Image(systemName: symbol)).font(.system(size: size * 0.72 * scale, weight: .medium)).foregroundColor(.accentColor), at: p)
    }
}

/** Where the finger touched the PC: a ring that opens. */
struct Ripple: Identifiable {
    let id = UUID()
    let at: CGPoint
    let right: Bool
}

struct RippleView: View {
    let right: Bool
    @State private var out = false
    var body: some View {
        Circle().strokeBorder(right ? Color.orange : Color.accentColor, lineWidth: out ? 1 : 5).frame(width: 58, height: 58)
            .scaleEffect(out ? 1 : 0.2).opacity(out ? 0 : 1)
            .onAppear { withAnimation(.easeOut(duration: 0.55)) { out = true } }
            .allowsHitTesting(false)
    }
}

/** Grey rows with light running over them, while the PC answers. */
struct Loading: View {
    var rows = 5
    @State private var x: CGFloat = -1
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        VStack(spacing: 12) {
            ForEach(0..<rows, id: \.self) { i in
                HStack(spacing: 14) {
                    RoundedRectangle(cornerRadius: 9).frame(width: 40, height: 40)
                    VStack(alignment: .leading, spacing: 8) { Capsule().frame(width: 150 + CGFloat((i * 37) % 80), height: 11); Capsule().frame(width: 90, height: 9) }
                    Spacer()
                }.rise(i)
            }
        }
        .foregroundStyle(Color(.systemGray5))
        .overlay {
            GeometryReader { g in
                LinearGradient(colors: [.clear, .white.opacity(0.35), .clear], startPoint: .leading, endPoint: .trailing)
                    .frame(width: g.size.width * 0.6).offset(x: x * g.size.width)
            }.blendMode(.plusLighter)
        }
        .clipped()
        .onAppear { if !still { withAnimation(.linear(duration: 1.3).repeatForever(autoreverses: false)) { x = 1.2 } } }
        .accessibilityElement().accessibilityLabel("Loading")
    }
}
