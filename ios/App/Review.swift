// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CocoaCore

struct ReviewScreen: View {
    let model: GameModel
    @Environment(\.dismiss) private var dismiss
    @State private var review: GameReview?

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
                    if !review.moments.isEmpty {
                        heading("Moments to look at")
                        ForEach(review.moments, id: \.ply) { moment in
                            MoveHeading(label: moment.label, title: moment.title, tone: moment.tone)
                            Text(moment.text)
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
