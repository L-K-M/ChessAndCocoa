// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CocoaCore

struct MarkLegend: View {
    let marks: Marks

    var body: some View {
        let roles = Set(marks.values.flatMap { $0 }).sorted()
        if !roles.isEmpty {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), alignment: .leading)]) {
                ForEach(roles, id: \.self) { role in
                    HStack {
                        MarkIcon(role: role, size: 14)
                        Text(role.lowercased()).font(.reading(14))
                    }
                }
            }
        }
    }
}

struct Notation: View {
    let label: String
    let tone: Tone
    var body: some View {
        Text(label).font(.reading(16).bold()).monospacedDigit()
            .padding(.horizontal, 10).padding(.vertical, 4)
            .background(tone == .serious ? Color.clay : tone == .encouraging ? .leaf : .border, in: Capsule())
    }
}

/// A move and, when it has one, the usual name of the idea behind it. Tapping the name asks what it means;
/// `IdeaMeaning` belongs below the heading while it is `explained`.
struct MoveHeading: View {
    let label: String
    let idea: Idea?
    let tone: Tone
    @Binding var explained: Bool

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack { parts }
            VStack(alignment: .leading, spacing: 4) { parts }
        }
    }

    @ViewBuilder private var parts: some View {
        Notation(label: label, tone: tone)
        if let idea, idea.meaning != nil {
            Button { explained.toggle() } label: {
                HStack(spacing: 5) {
                    Text(idea.name).bold()
                    Image(systemName: "questionmark.circle").foregroundStyle(Color.muted).accessibilityHidden(true)
                }.frame(minHeight: 44).contentShape(.rect)
            }.buttonStyle(.plain).accessibilityAddTraits(.isHeader)
                .accessibilityHint(explained ? "Closes the explanation" : "Explains the word")
        } else if let idea {
            Text(idea.name).bold().accessibilityAddTraits(.isHeader)
        }
    }
}

/// What the name in a `MoveHeading` stands for.
struct IdeaMeaning: View {
    let idea: Idea?

    var body: some View {
        if let meaning = idea?.meaning { Text(meaning).font(.reading(16)).foregroundStyle(Color.muted) }
    }
}

/// The habit that would have prevented the mistake, set apart from what happened in this position.
struct Advice: View {
    var label: LocalizedStringKey = "Next time:"
    let text: String

    var body: some View {
        Text("\(Text(label).bold()) \(text)").font(.reading(16))
    }
}

struct CoachPanel: View {
    let state: SessionState
    let selection: String?
    let defenders: [String]
    let attackers: [String]
    let replies: [String: String]
    let comparison: MoveComparison?
    let compare: () -> Void
    let pieces: [String: String]
    @Binding var hidden: Bool
    /// The note whose idea is being explained.
    @State private var explained: String?
    let show: (TeachingEvent) -> Void

    var body: some View {
        if let selection, let piece = pieces[selection] {
            VStack(alignment: .leading, spacing: 6) {
                Text("\(pieceName(piece)) on \(selection)").bold().accessibilityAddTraits(.isHeader)
                if !attackers.isEmpty {
                    Text("Attacked by")
                    participants(attackers, role: "ATTACKER")
                }
                if defenders.isEmpty {
                    Text("Not protected by any piece.")
                } else {
                    Text(defenders.count == 1 ? "Protected by one piece" : "Protected by \(defenders.count) pieces")
                    participants(defenders, role: "DEFENDER")
                }
                if !replies.isEmpty {
                    HStack {
                        MarkIcon(role: "THREAT", size: 14)
                        Text("Can be taken after moving").font(.reading(15).bold())
                    }
                    ForEach(replies.keys.sorted(), id: \.self) { key in
                        if let reply = replies[key] { Text(reply).font(.reading(16)) }
                    }
                }
            }.padding(14).background(Color.surface, in: .rect(cornerRadius: 16))
        }

        if let hint = state.hint {
            VStack(alignment: .leading, spacing: 8) {
                Label("Hint", systemImage: "lightbulb").bold()
                Text(hint.text)
                ForEach(hint.examples.dropFirst().map { $0.annotations[0] }, id: \.self) { note in
                    Text("Compare · \(note)").font(.reading(16))
                }
                Text("Moves made after a hint are marked as assisted in the review.").font(.reading(14))
            }.padding(14).foregroundStyle(Color.umber).background(Color.honey, in: .rect(cornerRadius: 16))
        }

        // A note on the same move offers the comparison itself.
        if let choice = comparison, !state.events.contains(where: choice.belongsTo) {
            Button(action: compare) {
                HStack(spacing: 8) {
                    ChoiceArrow().frame(width: 38, height: 24)
                    Group {
                        if choice.alternative == nil {
                            Text("You and the coach chose \(choice.playedSan)")
                        } else if choice.similarScores {
                            Text("Coach chose \(choice.choiceSan)\nYour \(choice.playedSan) scored similarly")
                        } else {
                            Text("You played \(choice.playedSan)\nCoach chose \(choice.choiceSan)")
                        }
                    }.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    Text(choice.alternative == nil ? "Replay" : "Compare").bold()
                    Image(systemName: "chevron.right").accessibilityHidden(true)
                }
                .font(.reading(15)).padding(.horizontal, 10).padding(.vertical, 4)
                .frame(minHeight: 44).foregroundStyle(Color.forest)
                .background(Color.leaf, in: .rect(cornerRadius: 12))
            }.buttonStyle(.plain)
        }

        if let idea = state.opponentIntent {
            VStack(alignment: .leading, spacing: 6) {
                Text("My idea · \(idea.moveLabel)").bold()
                Text(idea.text)
                Text("Your reply is marked as assisted.").font(.reading(14))
            }.padding(14).foregroundStyle(Color.forest).background(Color.leaf, in: .rect(cornerRadius: 16))
        }

        if let first = state.events.first {
            VStack(alignment: .leading, spacing: 8) {
                if state.practice == nil {
                    ViewThatFits(in: .horizontal) {
                        HStack { heading(first); Spacer(); hideButton }
                        VStack(alignment: .leading, spacing: 4) { heading(first); hideButton }
                    }
                } else {
                    // In practice the explanation is the point, so there is nothing to hide.
                    heading(first).padding(.top, 6)
                }
                ForEach(state.events, id: \.id) { event in
                    if event.id != first.id { heading(event) }
                    if !hidden, explained == event.id { IdeaMeaning(idea: event.idea) }
                    if !hidden { note(event) }
                }
            }.padding(.horizontal, 14).padding(.vertical, 8)
                .background(Color.surface, in: .rect(cornerRadius: 16))
        } else if let advice = state.practice?.advice {
            Advice(label: "Remember:", text: advice)
        }
        if let reading = state.reading, state.preferences.commentary != .quiet,
           !hidden, state.hint == nil, selection == nil {
            // Seeing what my last move did is half of a practice position, so there it takes a hint to be told.
            if state.practice == nil {
                Text(reading.question)
                ForEach(reading.changes, id: \.self) { Text($0).font(.reading(16)) }
            }
            Text(reading.material).font(.reading(15).bold()).foregroundStyle(Color.sage)
            if state.practice != nil || reading.changes.isEmpty {
                Text("Tap a piece to see its attackers and defenders.").font(.reading(14))
            }
        }
    }

    /// The name of the idea would give away what "Hide" is meant to hide.
    private func heading(_ event: TeachingEvent) -> some View {
        MoveHeading(label: event.moveLabel, idea: hidden ? nil : event.idea, tone: event.tone,
                    explained: Binding(get: { explained == event.id }, set: { explained = $0 ? event.id : nil }))
    }

    private var hideButton: some View {
        Button(hidden ? "Show" : "Hide", systemImage: hidden ? "eye" : "eye.slash") { hidden.toggle() }
            .frame(minHeight: 44).fixedSize()
    }

    @ViewBuilder private func note(_ event: TeachingEvent) -> some View {
        let explains = !event.expanded.isEmpty || event.evidence != nil || !event.marks.isEmpty
        if explains {
            Button { show(event) } label: {
                Text(event.brief).multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }.buttonStyle(.plain).accessibilityHint("Show Me Why")
        } else {
            Text(event.brief)
        }
        if let advice = event.nextTime { Advice(text: advice) }
        if let advice = state.practice?.advice { Advice(label: "Remember:", text: advice) }
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 4) { actions(event, explains: explains) }
            VStack(alignment: .leading, spacing: 4) { actions(event, explains: explains) }
        }
    }

    @ViewBuilder private func actions(_ event: TeachingEvent, explains: Bool) -> some View {
        if explains {
            Button { show(event) } label: {
                Label("Show Me Why", systemImage: "arrow.right")
                    .padding(.horizontal, 16).frame(minHeight: 44).background(Color.leaf, in: Capsule())
            }.buttonStyle(.plain).font(.reading(16).bold()).foregroundStyle(Color.forest)
        }
        if let choice = comparison, choice.belongsTo(event: event) {
            Button(action: compare) {
                HStack(spacing: 8) {
                    // The dashed arrow is the one on the board, so it says which move this is.
                    ChoiceArrow().frame(width: 38, height: 24)
                    Text("Compare \(choice.choiceSan)")
                }.padding(.horizontal, 10).frame(minHeight: 44).contentShape(.rect)
            }.buttonStyle(.plain).font(.reading(16).bold()).foregroundStyle(Color.forest)
        }
    }

    private func participants(_ squares: [String], role: String) -> some View {
        ForEach(squares, id: \.self) { square in
            if let code = pieces[square] {
                HStack {
                    MarkIcon(role: role, size: 12)
                    Text("\(pieceName(code)) on \(square)")
                }
            }
        }
    }
}

/// A replay holds its own frames even if a pending opponent reply arrives.
struct Replay {
    enum Source {
        case evidence(TeachingEvent, EvidenceLine)
        case examples(ExampleSource, [MoveExample], Int)
    }
    let source: Source
    let frames: [ReplayFrame]
    var step = 0
    var key: String {
        switch source {
        case let .evidence(event, line): event.id + line.name
        case let .examples(kind, _, index): "\(kind)-\(index)"
        }
    }
    var frame: ReplayFrame { frames[step] }
    var next: ReplayFrame? { step + 1 < frames.count ? frames[step + 1] : nil }
}

enum ExampleSource { case hint, lastMove }

struct ExamplePanel: View {
    let source: ExampleSource
    let examples: [MoveExample]
    let index: Int
    let step: Int
    let choose: (Int) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let example = examples[index]
        if examples.count > 1 {
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout()) : AnyLayout(HStackLayout())
            layout {
                ForEach(examples.indices, id: \.self) { i in
                    let san = examples[i].line.sans[0]
                    let label = source == .hint ? san : i == 0 ? String(localized: "You · \(san)") : String(localized: "Coach · \(san)")
                    Button(label) { choose(i) }
                        .font(.reading(16).bold()).padding(.horizontal, 10).frame(minHeight: 44)
                        .foregroundStyle(i == index ? Color.cream : Color.ink)
                        .background(i == index ? Color.cocoa : Color.surface, in: .rect(cornerRadius: 12))
                        .accessibilityAddTraits(i == index ? .isSelected : [])
                }
            }
        }
        let moves = example.line.sans.joined(separator: "  ")
        if source == .lastMove && index == 0 {
            Text("Played in your game · \(moves)").bold()
        } else {
            Text("One possible line · \(moves)").bold()
        }
        let note = example.annotations[max(0, step - 1)]
        if step == 0 {
            if source == .hint { Text("Try this · \(note)") }
            else {
                Text("Before your move · \(note)")
                if examples.count == 2 {
                    let other = examples[1 - index].annotations[0]
                    if index == 0 { Text("Coach · \(other)").font(.reading(16)) }
                    else { Text("You · \(other)").font(.reading(16)) }
                }
            }
        } else {
            if step.isMultiple(of: 2) { Text("My reply · \(note)") }
            else { Text("You · \(note)") }
            if step < example.annotations.count {
                Text("Next · \(example.annotations[step])").font(.reading(16))
            }
        }
    }
}

struct EvidencePanel: View {
    @State private var explained = false
    let event: TeachingEvent
    let line: EvidenceLine
    let replay: Replay
    let step: (Int) -> Void
    let choose: (EvidenceLine) -> Void

    var body: some View {
        MoveHeading(label: event.moveLabel, idea: event.idea, tone: event.tone, explained: $explained)
        if explained { IdeaMeaning(idea: event.idea) }
        Text(event.brief)
        if event.alternative != nil {
            Picker("Line", selection: Binding(get: { line }, set: choose)) {
                Text("Your Move").tag(EvidenceLine.main)
                Text("Better Alternative").tag(EvidenceLine.alternative)
            }.pickerStyle(.segmented)
            if line == .alternative { Text("If the same capture is tried, you can recapture.") }
        }
        if replay.frames.count > 1 {
            Text("The line · Step \(replay.step + 1) of \(replay.frames.count)").bold().foregroundStyle(Color.sage)
            ScrollViewReader { reader in
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(replay.frames.indices, id: \.self) { index in
                            let active = index == replay.step
                            Button(replay.frames[index].san ?? start) { step(index) }
                                .padding(.horizontal, 12).frame(minHeight: 44)
                                .background(active ? Color.cocoa : Color.surface, in: .rect(cornerRadius: 12))
                                .foregroundStyle(active ? Color.cream : Color.ink)
                                .accessibilityAddTraits(active ? .isSelected : [])
                                .id(index)
                        }
                    }
                }.onChange(of: replay.step) { reader.scrollTo(replay.step) }
            }
        }
        if let next = replay.next, let move = next.board.last,
           let piece = replay.frame.board.pieces[String(move.prefix(2))] {
            Text("Next, \(pieceName(piece)) from \(String(move.prefix(2))) to \(String(move.dropFirst(2).prefix(2))) (\(next.san ?? ""))")
                .font(.reading(16))
        }
        ForEach(event.expanded.indices, id: \.self) { Text(event.expanded[$0]) }
        if let advice = event.nextTime { Advice(text: advice) }
    }

    private var start: String {
        let continuation = line == .alternative ? event.alternative : event.evidence
        return continuation?.fromPly == event.ply ? String(localized: "After your move") : String(localized: "Before your move")
    }
}
