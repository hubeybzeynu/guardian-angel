import Security
import SwiftUI

/** The sign-in is kept in the phone's keychain, not in its plain settings. */
enum Keychain {
    static func set(_ key: String, _ data: Data?) {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "filelink", kSecAttrAccount as String: key]
        SecItemDelete(q as CFDictionary)
        guard let data else { return }
        var add = q
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }

    static func get(_ key: String) -> Data? {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "filelink", kSecAttrAccount as String: key, kSecReturnData as String: true]
        var out: AnyObject?
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }
}

@MainActor
final class AppState: ObservableObject {
    @Published var user: User? { didSet { Api.owner = user; Keychain.set("user", user.flatMap { try? JSONEncoder().encode($0) }) } }
    @Published var session: Session?

    init() {
        if Sample.on {
            if Sample.page != "rooms" { session = Sample.session }
            _user = Published(initialValue: Sample.user)
            return
        }
        let u = Keychain.get("user").flatMap { try? JSONDecoder().decode(User.self, from: $0) }
        _user = Published(initialValue: u)
        Api.owner = u
    }

    private var deviceKey: String {
        if let k = Keychain.get("deviceKey").flatMap({ String(data: $0, encoding: .utf8) }) { return k }
        let k = "ios-" + UUID().uuidString.lowercased()
        Keychain.set("deviceKey", Data(k.utf8))
        return k
    }

    func open(_ code: String) async throws {
        guard let user else { return }
        let key = "session-" + code
        if let s = Keychain.get(key).flatMap({ try? JSONDecoder().decode(Session.self, from: $0) }), (try? await Api.pcs(s)) != nil {
            session = s
            return
        }
        let s = try await Api.join(code, user, deviceKey: deviceKey, system: "iOS " + UIDevice.current.systemVersion)
        Keychain.set(key, try? JSONEncoder().encode(s))
        session = s
    }

    func leave() {
        let s = session
        session = nil
        if let s, !Sample.on { Task { _ = try? await Api.call("leaveRoom", session: s, timeout: 8) } }
    }

    func signOut() {
        leave()
        user = nil
    }
}

/** Invented PCs for the pictures of the app: only in test builds, with the argument -sample. */
enum Sample {
    #if DEBUG
    static let on = ProcessInfo.processInfo.arguments.contains("-sample")
    static let page = UserDefaults.standard.string(forKey: "page") ?? ""
    #else
    static let on = false
    static let page = ""
    #endif
    static let user = User(userId: "", userToken: "", username: "hubeyb", nickname: "Hubeyb", tierLabel: "Extended")
    static let session = Session(code: "LAB204", name: "Computer Lab", deviceId: "", deviceToken: "", deviceName: "Hubeyb")
    static let rooms = [Room(code: "LAB204", name: "Computer Lab", devices: 6, online: 5), Room(code: "HOME11", name: "Home", devices: 2, online: 1), Room(code: "DSGN77", name: "Design Studio", devices: 3, online: 0)]
    static let pcs = ["LAB-PC-01", "LAB-PC-02", "LAB-PC-03", "LAB-PC-04", "HOME-PC", "DESIGN-PC", "LAB-PC-05", "LAB-PC-06", "LAB-PC-07", "LAB-PC-08"].enumerated().map { i, n in
        Pc(id: n, name: n, platform: "win32", online: i != 5, kind: "desktop-app", system: "Windows 11", seen: Date(timeIntervalSinceNow: -7200))
    }
}
