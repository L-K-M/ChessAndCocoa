// SPDX-License-Identifier: GPL-3.0-or-later
import CocoaCore
import SwiftUI

enum Destination: Hashable {
    case game, settings, about, review, practice
}

/// A session and what it last showed: the game in progress, or practice.
@MainActor @Observable
final class BoardModel {
    let session: AppleSession
    private(set) var snapshot: Presentation
    var state: SessionState { snapshot.state }

    init(_ session: AppleSession) {
        self.session = session
        snapshot = session.initial
        session.observe { [weak self] update in self?.snapshot = update }
    }

    /// An intent shows its first effect at once, before the observer hears of it.
    func refresh() { snapshot = session.initial }
}

@MainActor @Observable
final class GameModel {
    enum Engine { case starting, ready, failed }
    private let app: AppleApp
    let game: BoardModel
    let practice: BoardModel
    private(set) var due: [PracticeCard] = []
    private(set) var engine = Engine.starting
    var path: [Destination] = []
    var choosingGame = false
    var missingGame = false
    var session: AppleSession { game.session }
    var snapshot: Presentation { game.snapshot }
    var state: SessionState { game.state }

    init(files: GameFiles = GameFiles()) {
        app = AppleApp(storage: files, transport: StockfishPipe())
        game = BoardModel(app.game)
        practice = BoardModel(app.practice)
        app.start { [weak self] ok in
            self?.engine = ok.boolValue ? .ready : .failed
        }
        app.observePractice { [weak self] in self?.countDue() }
    }

    /// Positions come due while the app is away, so this runs again when it is back.
    func countDue() { due = app.due() }

    func kept(from record: GameRecord) -> Int { Int(app.kept(gameId: record.gameId)) }

    /// Positions from other games to practice the lesson of this one in.
    func newPositions(for lesson: Lesson, in record: GameRecord) -> [PracticeCard] {
        app.roundAbout(lesson: lesson, gameId: record.gameId)
    }

    func startPractice(_ cards: [PracticeCard]) {
        guard engine == .ready, !cards.isEmpty else { return }
        practice.session.startPractice(cards: cards)
        practice.refresh()
        // A second tap while the screen opens finds it there already.
        if path.last != .practice { path.append(.practice) }
    }

    /// On to the next position, or back to where the round started.
    func leavePosition() {
        if practice.state.practice?.isLast == false {
            practice.session.nextPosition()
            practice.refresh()
        } else if path.last == .practice {
            // Likewise, it may be gone already.
            path.removeLast()
        }
    }

    func start(_ side: SideChoice, _ difficulty: Difficulty) {
        guard engine == .ready else { return }
        session.doNewGame(side: side, difficulty: difficulty)
        game.refresh()
        choosingGame = false
        path = [.game]
    }

    func resume() {
        if state.record == nil {
            session.resume { [weak self] in
                self?.path = []
                self?.missingGame = true
            }
        }
        path = [.game]
    }

    func flush() {
        var token = UIBackgroundTaskIdentifier.invalid
        func finish() {
            guard token != .invalid else { return }
            UIApplication.shared.endBackgroundTask(token)
            token = .invalid
        }
        token = UIApplication.shared.beginBackgroundTask(withName: "Save chess game", expirationHandler: { finish() })
        session.flush(done: finish)
    }
}

@main
struct ChessAndCocoaApp: App {
    @State private var model = GameModel()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView(model: model)
                .onChange(of: phase) { _, phase in
                    if phase == .background { model.flush() }
                    if phase == .active { model.countDue() }
                }
        }
    }
}

struct RootView: View {
    @Bindable var model: GameModel

    /// The session with something to report.
    private var failing: BoardModel? {
        [model.game, model.practice].first { $0.state.error != nil }
    }

    var body: some View {
        NavigationStack(path: $model.path) {
            Home(model: model)
                .navigationDestination(for: Destination.self) { route in
                    switch route {
                    case .game:
                        if let record = model.state.record, let board = model.snapshot.live {
                            GameScreen(model: model, play: model.game, record: record, board: board)
                                .id(record.gameId)
                        } else {
                            ProgressView("Opening your game…")
                        }
                    case .practice:
                        if let record = model.practice.state.record, let board = model.practice.snapshot.live {
                            GameScreen(model: model, play: model.practice, record: record, board: board)
                                .id(record.gameId)
                        }
                    case .settings: SettingsScreen(model: model)
                    case .about: AboutScreen()
                    case .review: ReviewScreen(model: model)
                    }
                }
        }
        .sheet(isPresented: $model.choosingGame) {
            NewGame(model: model, difficulty: model.state.resumable?.difficulty ?? model.state.record?.difficulty ?? .gentle)
                .presentationDragIndicator(.visible)
        }
        .alert("Couldn’t open the saved game", isPresented: $model.missingGame) {
            Button("OK") {}
        } message: {
            Text("The save is missing or unreadable. You can start a new game.")
        }
        .alert(failing?.state.error == .saveFailed ? "Game not saved" : "Chess engine unavailable",
               isPresented: Binding(get: { failing != nil }, set: { _ in })) {
            Button(failing?.state.phase == .opponentThinking && failing?.state.error == .engineUnavailable ? "Retry" : "OK") {
                failing?.session.dismissError()
            }
        } message: {
            if failing?.state.error == .saveFailed {
                Text("Your game is still open. Free up space before leaving the app.")
            } else {
                Text("I couldn’t check this move. Your last position is safe.")
            }
        }
        .font(.reading())
        .foregroundStyle(Color.ink)
        .tint(.cocoa)
    }
}
