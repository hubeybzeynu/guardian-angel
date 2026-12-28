import CryptoKit
import Foundation

typealias Json = [String: Any]

struct ApiError: LocalizedError {
    let text: String
    let status: Int
    var errorDescription: String? { text }
}

struct User: Codable, Equatable {
    var userId: String
    var userToken: String
    var username: String
    var nickname: String?
    var tierLabel: String
    var shown: String { nickname.flatMap { $0.isEmpty ? nil : $0 } ?? username }
}

struct Room: Identifiable, Equatable {
    let code: String
    let name: String
    let devices: Int
    let online: Int
    var id: String { code }
}

/** This phone inside one room. */
struct Session: Codable, Equatable {
    let code: String
    let name: String
    let deviceId: String
    let deviceToken: String
    let deviceName: String
}

struct Pc: Identifiable, Equatable, Hashable {
    let id: String
    let name: String
    let platform: String
    let online: Bool
    let kind: String
    let system: String
    let seen: Date?
    /** Phones and browser tabs are in the room too, but they cannot be controlled. */
    var isPc: Bool { ["desktop-app", "agent", "cli"].contains(kind) || platform.lowercased().contains("win") }
}

struct RoomFile: Identifiable, Equatable {
    let id: String
    let name: String
    let size: Int64
    let from: String
}

/** Talks to the FileLink service, with the same calls as the website and the Android app. */
enum Api {
    static let site = "https://filelinkhub.netlify.app"
    /** The signed-in account: the server then knows that the owner of the room is asking. */
    static var owner: User?

    static func call(_ action: String, _ fields: Json = [:], session: Session? = nil, user: User? = nil, timeout: TimeInterval = 60) async throws -> Json {
        var body = fields
        body["action"] = action
        if let s = session { body["deviceId"] = s.deviceId; body["deviceToken"] = s.deviceToken }
        let asked = user ?? (["rpc", "control", "rpcExec"].contains(action) ? owner : nil)
        if let u = asked { body["userId"] = u.userId; body["userToken"] = u.userToken }
        var r = URLRequest(url: URL(string: site + "/api/public/link")!, timeoutInterval: timeout)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "content-type")
        r.setValue("application/json", forHTTPHeaderField: "accept")
        r.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await URLSession.shared.data(for: r)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        // A paused site answers with a web page instead of data.
        guard let j = (try? JSONSerialization.jsonObject(with: data)) as? Json else {
            throw ApiError(text: "FileLink cannot be reached right now. Try again in a moment.", status: code)
        }
        if let said = j["error"] as? String, !said.isEmpty { throw ApiError(text: said, status: code) }
        if code >= 400 { throw ApiError(text: "The service answered with an error (\(code)).", status: code) }
        return j
    }

    // MARK: account

    private static func user(_ j: Json) throws -> User {
        guard let id = j["userId"] as? String, let token = j["userToken"] as? String else {
            throw ApiError(text: "The service sent an answer this app does not understand.", status: 0)
        }
        return User(userId: id, userToken: token, username: j["username"] as? String ?? "", nickname: j["nickname"] as? String, tierLabel: j["tierLabel"] as? String ?? "")
    }

    static func login(_ name: String, _ password: String) async throws -> User {
        try user(await call("userLogin", ["username": name, "password": password]))
    }

    static func signup(_ name: String, _ password: String) async throws -> (User, String) {
        let j = try await call("signup", ["username": name, "password": password])
        return (try user(j), j["recoveryCode"] as? String ?? "")
    }

    // MARK: rooms

    static func rooms(_ u: User) async throws -> [Room] {
        let j = try await call("myRooms", user: u)
        return (j["rooms"] as? [Json] ?? []).compactMap { r in
            guard let code = r["code"] as? String else { return nil }
            return Room(code: code, name: r["name"] as? String ?? "Room", devices: r["devices"] as? Int ?? 0, online: r["onlineDevices"] as? Int ?? 0)
        }
    }

    static func createRoom(_ name: String, _ u: User) async throws -> String {
        let j = try await call("createRoom", ["name": name, "visibility": "private"], user: u)
        return (j["room"] as? Json)?["code"] as? String ?? ""
    }

    static func join(_ code: String, _ u: User, deviceKey: String, system: String) async throws -> Session {
        let j = try await call("register", [
            "code": code, "deviceName": String(u.shown.prefix(23)), "platform": "iOS", "clientKind": "web",
            "deviceKey": deviceKey, "takeover": true, "osInfo": system,
        ], user: u)
        guard let room = j["room"] as? Json, let d = j["device"] as? Json, let id = d["id"] as? String, let token = d["token"] as? String else {
            throw ApiError(text: "The room could not be opened.", status: 0)
        }
        if d["approved"] as? Bool == false {
            throw ApiError(text: "The owner of the room has to let this phone in first. Ask them, then try again.", status: 403)
        }
        return Session(code: room["code"] as? String ?? code, name: room["name"] as? String ?? "Room", deviceId: id, deviceToken: token, deviceName: d["name"] as? String ?? u.shown)
    }

    private static let iso: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()

    static func date(_ t: String) -> Date? { iso.date(from: t) ?? ISO8601DateFormatter().date(from: t) ?? iso.date(from: t.replacingOccurrences(of: #"\.(\d{3})\d+"#, with: ".$1", options: .regularExpression)) }

    static func pcs(_ s: Session) async throws -> [Pc] {
        let j = try await call("devices", session: s)
        return (j["devices"] as? [Json] ?? []).compactMap { d in
            guard let id = d["id"] as? String, id != s.deviceId else { return nil }
            let system = d["osInfo"] as? String ?? ""
            let seen = (d["lastSeen"] as? String).flatMap { iso.date(from: $0) ?? ISO8601DateFormatter().date(from: $0) }
            return Pc(id: id, name: d["name"] as? String ?? "PC", platform: d["platform"] as? String ?? "", online: d["online"] as? Bool ?? false,
                      kind: d["clientKind"] as? String ?? "", system: system, seen: seen.flatMap { $0.timeIntervalSince1970 < 86400 ? nil : $0 })
        }
        .sorted { ($0.online ? 0 : 1, $0.name) < ($1.online ? 0 : 1, $1.name) }
    }

    // MARK: files of the room

    static func files(_ s: Session, path: String) async throws -> (folders: [(name: String, path: String)], files: [RoomFile]) {
        let j = try await call("ls", ["path": path], session: s, user: owner)
        let folders = (j["folders"] as? [Json] ?? []).compactMap { f -> (name: String, path: String)? in
            guard let n = f["name"] as? String, let p = f["path"] as? String else { return nil }
            return (n, p)
        }
        let files = (j["files"] as? [Json] ?? []).compactMap { f -> RoomFile? in
            guard let id = f["id"] as? String, let n = f["file_name"] as? String else { return nil }
            return RoomFile(id: id, name: n, size: (f["size_bytes"] as? NSNumber)?.int64Value ?? 0, from: f["from_name"] as? String ?? "")
        }
        return (folders, files)
    }

    static func download(_ s: Session, _ f: RoomFile) async throws -> URL {
        let j = try await call("download", ["transferId": f.id], session: s, user: owner)
        guard let text = j["url"] as? String, let url = URL(string: text) ?? URL(string: text.replacingOccurrences(of: " ", with: "%20")) else {
            throw ApiError(text: "This file cannot be downloaded.", status: 0)
        }
        let (tmp, response) = try await URLSession.shared.download(from: url)
        guard (response as? HTTPURLResponse)?.statusCode ?? 200 < 400 else { throw ApiError(text: "The download did not work. Try again.", status: 0) }
        return try keep(tmp, as: f.name)
    }

    /** A file with its real name, so that sharing and saving show it. */
    static func keep(_ tmp: URL, as name: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let to = dir.appendingPathComponent(name.replacingOccurrences(of: "/", with: "-"))
        try FileManager.default.moveItem(at: tmp, to: to)
        return to
    }

    /** Sends a file into the room, or through the room to one PC. It is read from disk in pieces, so a big one fits too. */
    static func upload(_ s: Session, file: URL, folder: String, to pc: String?) async throws {
        let opened = file.startAccessingSecurityScopedResource()
        defer { if opened { file.stopAccessingSecurityScopedResource() } }
        let name = file.lastPathComponent
        let size = (try FileManager.default.attributesOfItem(atPath: file.path)[.size] as? NSNumber)?.int64Value ?? 0
        var start: Json = ["folderPath": folder, "fileName": name, "size": size, "direct": true]
        if let pc { start["to"] = pc }
        let begin = try await call("uploadInit", start, session: s)
        guard let id = begin["transferId"] as? String, let text = begin["uploadUrl"] as? String, let url = URL(string: text) else {
            throw ApiError(text: "The upload could not start.", status: 0)
        }
        do {
            let boundary = "filelink-" + UUID().uuidString
            let whole = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
            defer { try? FileManager.default.removeItem(at: whole) }
            FileManager.default.createFile(atPath: whole.path, contents: nil)
            let out = try FileHandle(forWritingTo: whole)
            let safe = name.replacingOccurrences(of: "\"", with: "'")
            try out.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"cacheControl\"\r\n\r\n3600\r\n--\(boundary)\r\nContent-Disposition: form-data; name=\"\"; filename=\"\(safe)\"\r\nContent-Type: application/octet-stream\r\n\r\n".utf8))
            var sum = SHA256()
            let from = try FileHandle(forReadingFrom: file)
            while let piece = try from.read(upToCount: 1 << 20), !piece.isEmpty {
                sum.update(data: piece)
                try out.write(contentsOf: piece)
            }
            try from.close()
            try out.write(contentsOf: Data("\r\n--\(boundary)--\r\n".utf8))
            try out.close()
            var r = URLRequest(url: url, timeoutInterval: 3600)
            r.httpMethod = "PUT"
            r.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "content-type")
            r.setValue("false", forHTTPHeaderField: "x-upsert")
            if let k = begin["apikey"] as? String { r.setValue(k, forHTTPHeaderField: "apikey") }
            let (_, response) = try await URLSession.shared.upload(for: r, fromFile: whole)
            guard (response as? HTTPURLResponse)?.statusCode ?? 0 < 300 else { throw ApiError(text: "The file did not arrive. Try again.", status: 0) }
            let hex = sum.finalize().map { String(format: "%02x", $0) }.joined()
            _ = try await call("uploadDone", ["transferId": id, "sha256": hex, "size": size], session: s)
        } catch {
            _ = try? await call("uploadCancel", ["transferId": id], session: s)
            throw error
        }
    }

    // MARK: one PC

    static func rpc(_ s: Session, _ pc: String, _ method: String, _ params: Json = [:], timeout: TimeInterval = 75) async throws -> Json {
        let j = try await call("rpc", ["target": pc, "method": method, "params": params], session: s, timeout: timeout)
        let r = j["result"] as? Json ?? [:]
        if let said = r["error"] as? String, !said.isEmpty { throw ApiError(text: said, status: 500) }
        return r
    }

    @discardableResult
    static func control(_ s: Session, _ pc: String, _ command: String, _ extra: Json = [:]) async throws -> Json {
        try await call("control", extra.merging(["target": pc, "command": command]) { a, _ in a }, session: s, timeout: 75)
    }

    /** Copies a file of the PC onto this phone, piece by piece. */
    static func read(_ s: Session, _ pc: String, path: String, progress: @escaping (Double) -> Void) async throws -> URL {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        FileManager.default.createFile(atPath: tmp.path, contents: nil)
        let out = try FileHandle(forWritingTo: tmp)
        var offset = 0
        while true {
            try Task.checkCancellation()
            let r = try await rpc(s, pc, "read", ["path": path, "offset": offset, "length": 262_144])
            let piece = Data(base64Encoded: r["chunk"] as? String ?? "") ?? Data()
            try out.write(contentsOf: piece)
            offset += piece.count
            let size = (r["size"] as? NSNumber)?.doubleValue ?? 0
            progress(size > 0 ? min(1, Double(offset) / size) : 1)
            if r["eof"] as? Bool == true || piece.isEmpty { break }
        }
        try out.close()
        return try keep(tmp, as: path.split(separator: "/").last.map(String.init) ?? "file")
    }
}
