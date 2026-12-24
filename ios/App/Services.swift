// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import CocoaCore

/// Only the shared UCI client calls this transport, serially on a worker.
final class StockfishPipe: UciTransport {
    private var connected = cocoaStart()

    func send(line: String) {
        if connected { connected = cocoaSend(line) }
    }

    func receive(millis: Int64) -> String? {
        guard connected, let bytes = cocoaReceive(Int32(clamping: millis)) else { return nil }
        return String(cString: bytes)
    }
}

final class GameFiles: Storage {
    private let folder: URL
    private let defaults: UserDefaults

    init(folder: URL = .applicationSupportDirectory.appending(path: "Games"), defaults: UserDefaults = .standard) {
        self.folder = folder
        self.defaults = defaults
    }

    var preferences: String? {
        get { defaults.string(forKey: "experience") }
        set { defaults.set(newValue, forKey: "experience") }
    }

    func savedGames() -> [String] {
        let key = URLResourceKey.contentModificationDateKey
        let files = try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [key])
        return (files ?? []).filter { $0.pathExtension == "json" }.map { file in
            (file.deletingPathExtension().lastPathComponent,
             (try? file.resourceValues(forKeys: [key]).contentModificationDate) ?? .distantPast)
        }.sorted { $0.1 > $1.1 }.map(\.0)
    }

    func readGame(id: String) -> String? {
        guard UUID(uuidString: id) != nil else { return nil }
        return read(id + ".json")
    }

    func writeGame(id: String, contents: String) -> Bool {
        guard UUID(uuidString: id) != nil else { return false }
        return write(contents, to: id + ".json")
    }

    // Without the extension of a game, so it is never listed as one.
    func readPractice() -> String? { read("practice") }

    func writePractice(contents: String) -> Bool { write(contents, to: "practice") }

    func readNewPositions() -> String? {
        Bundle.main.url(forResource: "new-positions", withExtension: "json").flatMap { try? String(contentsOf: $0, encoding: .utf8) }
    }

    private func read(_ name: String) -> String? {
        try? String(contentsOf: folder.appending(path: name), encoding: .utf8)
    }

    private func write(_ contents: String, to name: String) -> Bool {
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try contents.write(to: folder.appending(path: name), atomically: true, encoding: .utf8)
            return true
        } catch {
            return false
        }
    }
}
