// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import CocoaCore

/// Drive the production Swift, Kotlin/Native, storage and Stockfish boundaries
/// on Apple silicon without modifying the phone's game.
@main
enum SessionTests {
    @MainActor static func main() async throws {
        let id = UUID().uuidString
        let url = URL(fileURLWithPath: CommandLine.arguments[1]).appending(path: id)
        let defaults = UserDefaults(suiteName: id)!
        let files = GameFiles(folder: url, defaults: defaults)
        defer {
            defaults.removePersistentDomain(forName: id)
            try? FileManager.default.removeItem(at: url)
        }
        precondition(!files.writeGame(id: "../outside", contents: ""))
        let app = AppleApp(storage: files, transport: StockfishPipe())
        let session = app.game
        var ready = false
        var testingFailure = false
        var current = session.initial
        app.start { success in
            precondition(success.boolValue)
            ready = true
        }
        session.observe { snapshot in
            precondition(snapshot.state.error == nil || testingFailure)
            current = snapshot
        }

        func wait(_ condition: () -> Bool, line: UInt = #line) async throws {
            for _ in 0..<1500 {
                if condition() { return }
                try await Task.sleep(for: .milliseconds(20))
            }
            fatalError("Timed out at \(line) in \(current.state.phase)")
        }

        try await wait { ready }
        session.doNewGame(side: .white, difficulty: .gentle)
        try await wait { current.state.phase == .humanTurn }
        precondition(current.live?.moves.count == 20 && current.live?.pieces["e2"] == "P")
        precondition(current.live?.defenders["e2"]?.contains("e1") == true)
        await withCheckedContinuation { done in session.flush { done.resume() } }
        let initial = files.readGame(id: current.state.record!.gameId)!
        let prefs = ExperiencePreferences(commentary: .detailed, disclosure: .afterChoice, showNumbers: true,
                                          showCoordinates: false, highContrastBoard: true, boardSide: .right,
                                          keepPractice: true, schemaVersion: 1)
        session.configure(preferences: prefs)
        precondition(PreferencesStore(storage: files).load() == prefs)
        session.play(uci: "e2e5")
        precondition(session.initial.state.record?.ply == 0)
        for level in [HintLevel.threat, .idea, .move] {
            session.hint()
            try await wait { current.state.hint?.level == level }
        }
        precondition(session.preview(index: 0).first?.board.pieces["e2"] == "P")
        precondition(session.initial.suggestion != nil && session.initial.previousChoice == nil)
        session.play(uci: "e2e4")
        try await wait { current.state.phase == .humanTurn && current.state.record?.ply == 2 }
        let record = current.state.record!
        precondition(record.decisions.count == 1 && session.review()?.assistedMoves == 1)
        precondition(current.state.moves.first?.white == "e4")
        precondition(current.state.reading?.changes.count == 2)
        precondition(current.previousChoice == record.assessments.first?.quality.bestMove.uci)
        precondition(current.compare(index: 0).last?.board.pieces == current.live?.pieces)
        precondition(session.preview(index: 0).isEmpty)
        await withCheckedContinuation { done in session.flush { done.resume() } }
        precondition(files.writeGame(id: UUID().uuidString, contents: "{"))
        let restored = GameStore(storage: files).latestUnfinished()
        precondition(restored == record)
        session.takeBack()
        try await wait { current.state.record?.ply == 0 && current.state.record?.abandoned.count == 1 }
        precondition(session.initial.previousChoice == nil)
        session.play(uci: "d2d4")
        session.doNewGame(side: .black, difficulty: .steady)
        try await wait { current.state.phase == .humanTurn && current.state.record?.ply == 1 }
        precondition(current.live?.whiteBelow == false)
        session.resign()
        try await wait { current.state.phase == .gameOver }
        precondition(session.review()?.outcome?.reason == .resignation)
        await withCheckedContinuation { done in session.flush { done.resume() } }
        // Resume the same pawn-loss and promotion positions used in the Android UI tests.
        func loadPosition(_ fen: String) async throws {
            var document = try JSONSerialization.jsonObject(with: Data(initial.utf8)) as! [String: Any]
            let id = UUID().uuidString
            document["gameId"] = id
            document["initialFen"] = fen
            document["difficulty"] = "STEADY"
            let data = try JSONSerialization.data(withJSONObject: document)
            precondition(files.writeGame(id: id, contents: String(decoding: data, as: UTF8.self)))
            session.resume { fatalError("Saved position missing") }
            try await wait { current.state.record?.gameId == id }
        }
        try await loadPosition("6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1")
        precondition(current.live?.attackers["e4"]?.contains("d5") == true)
        precondition(session.captureReplies(origin: "e4")["d5"] == nil)
        session.play(uci: "a2a3")
        try await wait { current.state.phase == .humanTurn && current.state.record?.ply == 2 }
        let live = current.state.record!
        precondition(current.previousChoice == "f2f3")
        precondition(current.state.comparison?.playedSan == "a3")
        let actual = current.compare(index: 0)
        let hypothetical = current.compare(index: 1)
        precondition(actual.first?.board.pieces == hypothetical.first?.board.pieces)
        precondition(actual.last?.board.pieces == current.live?.pieces)
        precondition(hypothetical.map { $0.san ?? "" } == ["", "f3", "dxe4", "fxe4"])
        let event = current.state.events.first { $0.ply == 1 }!
        let line = session.evidence(event: event, line: .main)
        let defense = session.evidence(event: event, line: .alternative)
        precondition(line.first?.marks["e4"]?.contains("TARGET") == true)
        precondition(line.last?.board.pieces["e4"] == "p")
        precondition(defense.count == 4 && defense.last?.board.pieces["e4"] == "P")
        precondition(session.initial.state.record == live)

        // The same mistake as a position to try again, in a session that leaves the game alone.
        let practice = app.practice
        var tried = practice.initial
        practice.observe { tried = $0 }
        precondition(session.practiceCard(ply: 1) == nil)
        practice.startPractice(cards: [session.practiceCard(ply: 0)!])
        try await wait { tried.state.phase == .humanTurn }
        precondition(tried.state.practice?.playedSan == "a3" && tried.state.practice?.isKept == false)
        practice.play(uci: "h2h3")
        try await wait { tried.state.phase == .judged }
        precondition(tried.state.practice?.result == .missed && tried.previousChoice == nil)
        precondition(tried.state.events.first?.brief.contains("f3") == false)
        practice.showAnswer()
        try await wait { tried.state.practice?.answerShown == true }
        precondition(tried.previousChoice == "f2f3")
        practice.takeBack()
        try await wait { tried.state.phase == .humanTurn }
        practice.play(uci: "f2f3")
        try await wait { tried.state.phase == .judged }
        precondition(tried.state.practice?.result == .solved)
        precondition(tried.state.events.first?.brief == "f3 guards your pawn on e4, so dxe4 no longer works.")
        precondition(session.initial.state.record == live)

        // The game that ends keeps its mistake for another day, on disk and apart from the games.
        precondition(app.kept(gameId: live.gameId) == 0)
        session.resign()
        await withCheckedContinuation { done in session.flush { done.resume() } }
        precondition(app.kept(gameId: live.gameId) == 1 && app.due().isEmpty)
        precondition(PracticeStore(storage: files).load().first?.gameId == live.gameId)
        precondition(!files.savedGames().contains("practice"))
        session.configure(preferences: prefs.doCopy(
            commentary: prefs.commentary, disclosure: prefs.disclosure, showNumbers: prefs.showNumbers,
            showCoordinates: prefs.showCoordinates, highContrastBoard: prefs.highContrastBoard,
            boardSide: prefs.boardSide, keepPractice: false, schemaVersion: prefs.schemaVersion))
        await withCheckedContinuation { done in session.flush { done.resume() } }
        precondition(app.kept(gameId: live.gameId) == 0 && PracticeStore(storage: files).load().isEmpty)

        try await loadPosition("6k1/8/8/3p4/8/5P2/4P3/6K1 w - - 0 1")
        precondition(session.captureReplies(origin: "e2")["e4"]?.contains("fxe4") == true)
        await withCheckedContinuation { done in session.flush { done.resume() } }
        try await loadPosition("8/4P3/8/8/8/8/k7/4K3 w - - 0 1")
        precondition(current.live?.moves.filter { $0.hasPrefix("e7e8") }.count == 4)
        session.play(uci: "e7e8n")
        try await wait { current.state.phase == .gameOver }
        precondition(current.live?.pieces["e8"] == "N" && current.state.record?.outcome?.reason == .insufficientMaterial)
        await withCheckedContinuation { done in session.flush { done.resume() } }

        // Replace the isolated test folder with a regular file to force a write error.
        try FileManager.default.removeItem(at: url)
        try Data().write(to: url)
        var missing = false
        session.resume { missing = true }
        try await wait { missing }
        testingFailure = true
        session.doNewGame(side: .white, difficulty: .keen)
        try await wait { current.state.error == .saveFailed }
        try FileManager.default.removeItem(at: url)
        session.dismissError()
        session.resign()
        await withCheckedContinuation { done in session.flush { done.resume() } }
        precondition(files.savedGames().count == 1 && session.initial.state.error == nil)
        FileHandle.standardError.write(Data("Apple session and Stockfish checks passed\n".utf8))
    }
}
