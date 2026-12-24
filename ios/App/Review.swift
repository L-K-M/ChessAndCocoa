// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CocoaCore

struct ReviewScreen: View {
    let model: GameModel
    @Environment(\.dismiss) private var dismiss
    @State private var review: GameReview?
    /// The move whose idea is being explained.
    @State private var explained: Int32?

    var body: some View {
        ScrollView {
            if let record = model.state.record, let review {
                VStack(alignment: .leading, spacing: 14) {
                    if let outcome = review.outcome {
                        Text(outcome.ending).foregroundStyle(Color.sage).bold()
                        Text(outcome.result(for: record.humanSide)).font(.titleFace(30))
                    } else {
                        Text("Game in progress").font(.titleFace(30))
                        Text("The game is still going. Spoilers about my plans are shown here.")
                    }
                    Text("\(record.difficulty.label) opponent · You played \(record.humanSide.label)").foregroundStyle(Color.muted)
                    if review.humanMoves > 0 {
                        Label("\(review.assistedMoves) of \(review.humanMoves) of your moves were played with help.", systemImage: "lightbulb")
                    }
                    if review.moments.isEmpty && review.episodes.isEmpty && review.concessions.isEmpty {
                        Text("Nothing stood out in this game.")
                    }
                    if let lesson = review.lesson {
                        heading("What to work on")
                        Text(lesson.advice).font(.reading(19).bold())
                        Text(lesson.evidence).foregroundStyle(Color.muted)
                        let positions = model.newPositions(for: lesson, in: record)
                        if !positions.isEmpty {
                            Button { model.startPractice(positions) } label: {
                                HStack(spacing: 8) {
                                    Text("Try It in \(positions.count) New Positions")
                                    Image(systemName: "arrow.right").accessibilityHidden(true)
                                }.padding(.horizontal, 16).frame(minHeight: 44).background(Color.leaf, in: Capsule())
                            }.buttonStyle(.plain).font(.reading(16).bold()).foregroundStyle(Color.forest)
                                .disabled(model.engine != .ready)
                        }
                    }
                    if !review.moments.isEmpty {
                        heading("Moments to look at")
                        ForEach(review.moments, id: \.ply) { moment in
                            MoveHeading(label: moment.label, idea: moment.idea, tone: moment.tone,
                                        explained: Binding(get: { explained == moment.ply }, set: { explained = $0 ? moment.ply : nil }))
                            if explained == moment.ply { IdeaMeaning(idea: moment.idea) }
                            Text(moment.text)
                            if moment.canTryAgain {
                                Button("Try Again", systemImage: "arrow.uturn.backward") {
                                    if let card = model.session.practiceCard(ply: moment.ply) { model.startPractice([card]) }
                                }.bold().frame(minHeight: 44).disabled(model.engine != .ready)
                            }
                        }
                        let kept = model.kept(from: record)
                        if kept > 0 {
                            Group {
                                if kept == 1 { Text("1 position from this game comes back for practice tomorrow.") }
                                else { Text("\(kept) positions from this game come back for practice tomorrow.") }
                            }.foregroundStyle(Color.muted)
                        }
                    }
                    if !review.episodes.isEmpty {
                        heading("My plans")
                        ForEach(review.episodes, id: \.episodeId) { episode in
                            VStack(alignment: .leading, spacing: 6) {
                                Text(family(episode.family)).bold()
                                Text("Target \(model.session.target(episode: episode)) · \(status(episode.status))")
                                    .foregroundStyle(Color.muted)
                                ForEach(episode.steps.indices, id: \.self) { Text(episode.steps[$0]) }
                            }
                        }
                    }
                    if !review.concessions.isEmpty {
                        heading("Easier moves I chose on purpose")
                        ForEach(review.concessions.indices, id: \.self) { Text(review.concessions[$0]) }
                    }
                }.frame(maxWidth: 600, alignment: .leading).padding(22)
            }
        }
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 8) {
                if review?.outcome != nil {
                    Button("New Game") { model.choosingGame = true }.buttonStyle(CocoaButton())
                }
                Button("Back to the Board") { dismiss() }
                    .buttonStyle(review?.outcome == nil ? CocoaButton() : CocoaButton(fill: .surface, text: .cocoa))
            }.frame(maxWidth: 510).padding().background(Color.page)
        }
        .frame(maxWidth: .infinity).background(Color.page)
        .navigationTitle("Review").navigationBarTitleDisplayMode(.inline)
        .onChange(of: model.state.record?.revision, initial: true) { review = model.session.review() }
    }

    private func heading(_ title: LocalizedStringKey) -> some View {
        Text(title).font(.titleFace(21)).foregroundStyle(Color.sage).padding(.top, 10).accessibilityAddTraits(.isHeader)
    }

    private func family(_ family: PlanFamily) -> LocalizedStringKey {
        switch family {
        case .attackKingSquare: "Attack a weak king square"
        case .winWeakUnit: "Win a weak unit"
        case .promotePassedPawn: "Promote a passed pawn"
        default: "Invade through an open file"
        }
    }

    private func status(_ value: PlanStatus) -> String {
        switch value {
        case .proposed: String(localized: "Considered")
        case .active: String(localized: "Still going")
        case .suspended: String(localized: "Set aside")
        case .completed: String(localized: "It worked")
        case .abandoned: String(localized: "Dropped")
        default: String(localized: "Replaced")
        }
    }
}
