// SPDX-License-Identifier: GPL-3.0-or-later
import CocoaCore
import SwiftUI

enum Destination: Hashable {
    case game, settings, about, review
}

@MainActor @Observable
final class GameModel {
    enum Engine { case starting, ready, failed }
    let session: AppleSession
    private(set) var snapshot: Presentation
    private(set) var engine = Engine.starting
    var path: [Destination] = []
    var choosingGame = false
    var missingGame = false
    var state: SessionState { snapshot.state }

    init(files: GameFiles = GameFiles()) {
        session = AppleSession(storage: files, transport: StockfishPipe())
        snapshot = session.initial
        session.start { [weak self] ok in
            self?.engine = ok.boolValue ? .ready : .failed
        } changed: { [weak self] update in
            self?.snapshot = update
        }
    }

    func start(_ side: SideChoice, _ difficulty: Difficulty) {
        guard engine == .ready else { return }
        session.doNewGame(side: side, difficulty: difficulty)
        snapshot = session.initial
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
                }
        }
    }
}

struct RootView: View {
    @Bindable var model: GameModel

    var body: some View {
        NavigationStack(path: $model.path) {
            Home(model: model)
                .navigationDestination(for: Destination.self) { route in
                    switch route {
                    case .game:
                        if let record = model.state.record, let board = model.snapshot.live {
                            GameScreen(model: model, record: record, board: board)
                                .id(record.gameId)
                        } else {
                            ProgressView("Opening your game…")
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
        .alert(model.state.error == .saveFailed ? "Game not saved" : "Chess engine unavailable",
               isPresented: Binding(get: { model.state.error != nil }, set: { _ in })) {
            Button(model.state.phase == .opponentThinking && model.state.error == .engineUnavailable ? "Retry" : "OK") {
                model.session.dismissError()
            }
        } message: {
            if model.state.error == .saveFailed {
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
