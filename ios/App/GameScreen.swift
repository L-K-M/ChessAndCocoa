// SPDX-License-Identifier: GPL-3.0-or-later
import CocoaCore
import SwiftUI

struct GameScreen: View {
    let model: GameModel
    /// The game itself, or practice with positions to try again.
    let play: BoardModel
    let record: GameRecord
    let board: BoardViewData
    @State private var selection: String?
    @State private var replies: [String: String] = [:]
    @State private var promotions: [String] = []
    @State private var resigning = false
    @State private var hidden = false
    @State private var replay: Replay?
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorSchemeContrast) private var systemContrast

    private var state: SessionState { play.state }
    private var practice: PracticeState? { state.practice }
    private var prefs: ExperiencePreferences { state.preferences }
    private var playable: Bool { state.phase == .humanTurn && replay == nil }
    private var contrast: Bool { prefs.highContrastBoard || systemContrast == .increased }
    private var defenders: [String] {
        guard let selection, playable else { return [] }
        return board.defenders[selection] ?? []
    }

    private var attackers: [String] {
        guard let selection, playable else { return [] }
        return board.attackers[selection] ?? []
    }

    private var comparison: MoveComparison? {
        selection == nil && !hidden ? state.comparison : nil
    }

    private var marks: Marks {
        if let replay { return replay.frame.marks }
        var result = selection == nil ? play.snapshot.hintMarks : [:]
        if !hidden && selection == nil { result.merge(play.snapshot.marks, uniquingKeysWith: +) }
        for square in defenders { result[square, default: []].append("DEFENDER") }
        for square in attackers { result[square, default: []].append("ATTACKER") }
        for square in replies.keys { result[square, default: []].append("THREAT") }
        return result
    }

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let wide = size.width > size.height || (size.width >= 600 && size.height - size.width < 330)
            if wide {
                let edge = min(size.height - 12, size.width * 0.52, 560)
                HStack(spacing: 12) {
                    if prefs.boardSide == .left { gameBoard.frame(width: edge, height: edge) }
                    VStack(spacing: 4) {
                        panel(withStatus: true)
                        if !typeSize.isAccessibilitySize { actions }
                    }
                    if prefs.boardSide == .right { gameBoard.frame(width: edge, height: edge) }
                }.padding(.horizontal, 8)
            } else if typeSize.isAccessibilitySize || size.height < 585 {
                ScrollView {
                    VStack(spacing: 10) {
                        status
                        gameBoard
                        if showsHistory { history }
                        notes
                        actions
                    }.padding(.horizontal, 8)
                }
            } else {
                let edge = min(size.width - 16, size.height - 255, 560)
                VStack(spacing: 6) {
                    status
                    gameBoard.frame(width: edge, height: edge)
                    if showsHistory { history }
                    panel(withStatus: false)
                    actions
                }.padding(.horizontal, 8).padding(.bottom, 4)
            }
        }
        .background(Color.page.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { toolbar }
        .onChange(of: record.revision) { clearSelection() }
        .onChange(of: state.phase) {
            clearSelection()
            if state.phase == .humanTurn || state.phase == .gameOver || state.phase == .judged {
                let news = state.hint?.text ?? state.events.last?.brief
                let message = practice?.result == nil ? news ?? turn : [turn, news].compactMap { $0 }.joined(separator: " ")
                if replay == nil { UIAccessibility.post(notification: .announcement, argument: message) }
            }
        }
        .onChange(of: state.events.first?.id) { hidden = false }
        .onChange(of: record.assessments.count) { hidden = false }
        .onChange(of: prefs.commentary) { clearSelection() }
        .onChange(of: record.branchId) { replay = nil }
        .alert("Resign this game?", isPresented: $resigning) {
            Button("Keep Playing", role: .cancel) {}
            Button("Resign", role: .destructive) { play.session.resign() }
        } message: {
            Text("You can also take back moves and try something else.")
        }
        .sheet(isPresented: Binding(get: { !promotions.isEmpty }, set: { if !$0 { promotions = [] } })) {
            promotionSheet
        }
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .principal) {
            VStack(spacing: 1) {
                if let practice {
                    Text("Practice").font(.titleFace(18))
                    if practice.cards.count > 1 {
                        Text("Position \(practice.index + 1) of \(practice.cards.count), you play \(record.humanSide.label)")
                            .font(.reading(13)).foregroundStyle(Color.muted)
                    } else {
                        Text("You play \(record.humanSide.label)").font(.reading(13)).foregroundStyle(Color.muted)
                    }
                } else {
                    Text("\(record.difficulty.label) opponent").font(.titleFace(18))
                    Text("You play \(record.humanSide.label)").font(.reading(13)).foregroundStyle(Color.muted)
                }
            }.dynamicTypeSize(...DynamicTypeSize.xLarge)
        }
        ToolbarItem(placement: .topBarTrailing) {
            if practice == nil { gameMenu } else if practice?.isKept == true { practiceMenu }
        }
    }

    private var practiceMenu: some View {
        Menu {
            Button("Remove from Practice", systemImage: "xmark") {
                replay = nil
                play.session.forgetPosition()
                model.leavePosition()
            }
        } label: { Label("More options", systemImage: "ellipsis") }
    }

    private var gameMenu: some View {
        Menu {
            Button("Review", systemImage: "book") { replay = nil; model.path.append(.review) }
            Button("Settings", systemImage: "gearshape") { replay = nil; model.path.append(.settings) }
            Button("New Game", systemImage: "plus") { replay = nil; model.choosingGame = true }
            if record.outcome == nil {
                Button("Resign", systemImage: "flag", role: .destructive) { replay = nil; resigning = true }
            }
        } label: { Label("More options", systemImage: "ellipsis") }
    }

    private var gameBoard: some View {
        ChessBoard(board: replay?.frame.board ?? board, coordinates: prefs.showCoordinates,
                   contrast: contrast, selected: playable ? selection : nil, marks: marks,
                   arrow: replay == nil && selection == nil ? play.snapshot.suggestion : replay?.next?.board.last,
                   previousChoice: replay == nil && comparison != nil ? play.snapshot.previousChoice : nil,
                   replay: replay != nil,
                   line: replay?.key ?? record.branchId,
                   ply: replay?.step ?? Int(record.ply) + (state.pendingMove == nil ? 0 : 1),
                   tap: playable ? tap : nil)
            .accessibilitySortPriority(-1)
    }

    private func clearSelection() {
        selection = nil
        replies = [:]
        promotions = []
    }

    private func tap(_ square: String) {
        guard playable else { return }
        if let selection {
            let choices = board.moves.filter { $0.hasPrefix(selection + square) }
            if let move = choices.first {
                if choices.count > 1 { promotions = choices }
                else {
                    clearSelection()
                    play.session.play(uci: move)
                }
                return
            }
        }
        selection = selection != square && board.pieces[square] != nil ? square : nil
        replies = selection.map { play.session.captureReplies(origin: $0) } ?? [:]
    }

    private var promotionSheet: some View {
        NavigationStack {
            List(promotions, id: \.self) { move in
                let code = record.humanSide == .white ? move.suffix(1).uppercased() : move.suffix(1).lowercased()
                Button {
                    clearSelection()
                    play.session.play(uci: move)
                } label: {
                    HStack {
                        pieceImage(code, flat: contrast).frame(width: 52, height: 52).accessibilityHidden(true)
                        Text(pieceName(code))
                    }
                }
            }
            .scrollContentBackground(.hidden).background(Color.page)
            .navigationTitle("Promote the pawn to").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { promotions = [] } } }
        }.presentationDetents([.medium, .large])
    }

    private var turn: String {
        if let practice, state.phase == .judged { return verdict(practice) }
        if let practice, state.phase == .humanTurn { return String(localized: "Find a better move than \(practice.playedSan).") }
        if let outcome = record.outcome { return "\(outcome.result(for: record.humanSide)) · \(outcome.ending)" }
        switch state.phase {
        case .hinting: return String(localized: "Finding a hint…")
        case .assessing: return String(localized: "Looking at your move…")
        case .opponentThinking: return String(localized: "Thinking about my move…")
        default: return board.check == nil ? String(localized: "Your move") : String(localized: "Your move. You are in check.")
        }
    }

    private func verdict(_ practice: PracticeState) -> String {
        if practice.result == .solved { return String(localized: "That works.") }
        if practice.answerShown, let choice = state.comparison {
            return String(localized: "The stronger move was \(choice.choiceSan).")
        }
        switch practice.result {
        case .better: return String(localized: "Better than \(practice.playedSan), but there is a stronger move.")
        case .repeated:
            return practice.card.isOwn ? String(localized: "That is the move from your game.") : String(localized: "That is the move to improve on.")
        default: return String(localized: "Not yet. There is a stronger move.")
        }
    }

    @ViewBuilder private var status: some View {
        if replay != nil {
            Label("Show me why · Your game is unchanged.", systemImage: "eye")
                .font(.reading(15).bold()).padding(10).frame(maxWidth: .infinity)
                .background(Color.leaf, in: .rect(cornerRadius: 12))
        } else {
            HStack {
                if state.phase == .judged {
                    EmptyView()
                } else if record.outcome == nil && !playable {
                    ProgressView().controlSize(.small)
                } else {
                    Circle().fill(record.sideToMove == .white ? Color.white : .black)
                        .overlay(Circle().stroke(Color.muted)).frame(width: 15, height: 15).accessibilityHidden(true)
                }
                Text(turn).font(.reading(18).bold())
                Spacer()
            }.padding(.horizontal, 10).padding(.vertical, 5)
        }
    }

    /// A practice position set up from scratch has no moves before it, and none will follow.
    private var showsHistory: Bool { replay == nil && (practice == nil || !state.moves.isEmpty) }

    private var history: some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    if state.moves.isEmpty { Text("No moves yet").foregroundStyle(Color.muted) }
                    ForEach(state.moves, id: \.number) { row in
                        HStack(spacing: 6) {
                            Text("\(row.number).").foregroundStyle(Color.muted)
                            Text(row.white ?? "…")
                            if let black = row.black { Text(black) }
                        }.accessibilityElement(children: .combine)
                    }
                    Color.clear.frame(width: 1, height: 1).id("last")
                }.font(.reading(15)).monospacedDigit().padding(.horizontal, 6)
            }
            .fixedSize(horizontal: false, vertical: true)
            .onChange(of: record.ply, initial: true) { reader.scrollTo("last", anchor: .trailing) }
        }
    }

    private func panel(withStatus: Bool) -> some View {
        ScrollView {
            if withStatus { status }
            notes
            if withStatus {
                if showsHistory {
                    Text("Moves").foregroundStyle(Color.sage).bold().frame(maxWidth: .infinity, alignment: .leading)
                    history
                }
                if typeSize.isAccessibilitySize { actions }
            }
        }
        .id("\(state.phase.name)-\(record.revision)-\(selection ?? "")-\(replay?.key ?? "")")
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var notes: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let replay {
                switch replay.source {
                case let .evidence(event, line):
                    EvidencePanel(event: event, line: line, replay: replay, step: { self.replay?.step = $0 },
                                  choose: { show(event, line: $0) })
                case let .examples(source, examples, index):
                    ExamplePanel(source: source, examples: examples, index: index, step: replay.step,
                                 choose: { explore(source, index: $0) })
                }
            } else {
                CoachPanel(state: state, selection: selection, defenders: defenders, attackers: attackers,
                           replies: replies, comparison: comparison,
                           compare: { explore(.lastMove, index: comparison?.alternative == nil ? 0 : 1) },
                           pieces: board.pieces, hidden: $hidden, show: { show($0, line: .main) })
            }
            if selection == nil { MarkLegend(marks: marks) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 6).padding(.horizontal, 8)
    }

    private func show(_ event: TeachingEvent, line: EvidenceLine) {
        let frames = play.session.evidence(event: event, line: line)
        guard !frames.isEmpty else { return }
        clearSelection()
        replay = Replay(source: .evidence(event, line), frames: frames)
    }

    private func explore(_ source: ExampleSource, index: Int) {
        let examples = source == .hint ? state.hint?.examples : state.comparison?.lines
        guard let examples, examples.indices.contains(index) else { return }
        let frames = source == .hint ? play.session.preview(index: Int32(index)) : play.snapshot.compare(index: Int32(index))
        guard !frames.isEmpty else { return }
        clearSelection()
        replay = Replay(source: .examples(source, examples, index), frames: frames)
    }

    private var hintTitle: LocalizedStringKey {
        if state.hint?.examples.isEmpty == false { return "Explore Moves" }
        if state.hint?.level == .threat { return "Find an Idea" }
        if state.hint?.level == .idea { return "Suggest Moves" }
        return play.snapshot.hasHint ? "Another Hint" : "Hint"
    }

    @ViewBuilder private var actions: some View {
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout()) : AnyLayout(HStackLayout())
        layout {
            if let replay {
                action(practice == nil ? "Back to Game" : "Back to Position", "xmark", .cocoa, .cream) { self.replay = nil }
                if replay.frames.count > 1 {
                    action("Previous", "chevron.left") { self.replay?.step = max(0, replay.step - 1) }
                        .disabled(replay.step == 0)
                    action("Next", "chevron.right") { self.replay?.step = min(replay.frames.count - 1, replay.step + 1) }
                        .disabled(replay.next == nil)
                }
            } else if let practice, state.phase == .judged {
                let open = practice.isAnswerOpen
                if practice.result != .solved {
                    action("Try Again", "arrow.uturn.backward", open ? .surface : .cocoa, open ? .ink : .cream) { play.session.takeBack() }
                }
                if !open { action("Show Answer", "eye") { play.session.showAnswer() } }
                action(practice.isLast ? "Done" : "Next Position", "arrow.right", open ? .cocoa : .surface, open ? .cream : .ink) { model.leavePosition() }
            } else {
                if practice == nil && record.outcome != nil {
                    action("Review Game", "book", .cocoa, .cream) { replay = nil; model.path.append(.review) }
                    action("New Game", "plus") { replay = nil; model.choosingGame = true }
                } else {
                    action(hintTitle, "lightbulb", .honey, .umber) {
                        if state.hint?.examples.isEmpty == false { explore(.hint, index: 0) }
                        else { play.session.hint() }
                    }.disabled(!playable)
                }
                if practice == nil {
                    action("Take Back", "arrow.uturn.backward") { play.session.takeBack() }
                        .disabled(record.assessments.isEmpty || state.phase == .assessing)
                } else {
                    action("Skip", "arrow.right") { model.leavePosition() }
                }
            }
        }.padding(.vertical, 4)
    }

    private func action(_ label: LocalizedStringKey, _ symbol: String, _ fill: Color = .surface,
                        _ color: Color = .ink, run: @escaping () -> Void) -> some View {
        Button(action: run) {
            VStack(spacing: 3) {
                // Symbols differ in height; the buttons beside each other should not.
                Image(systemName: symbol).frame(height: 22).accessibilityHidden(true)
                Text(label).font(.reading(14).bold()).multilineTextAlignment(.center)
            }
            .padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 52)
            .background(fill, in: .rect(cornerRadius: 18)).foregroundStyle(color)
        }.buttonStyle(.plain)
    }
}
