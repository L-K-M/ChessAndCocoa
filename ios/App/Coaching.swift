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

struct CoachPanel: View {
    let state: SessionState
    let selection: String?
    let defenders: [String]
    let pieces: [String: String]
    @Binding var hidden: Bool
    let show: (TeachingEvent) -> Void

    var body: some View {
        if let selection, let piece = pieces[selection] {
            VStack(alignment: .leading, spacing: 6) {
                Text("\(pieceName(piece)) on \(selection)").bold().accessibilityAddTraits(.isHeader)
                if defenders.isEmpty {
                    Text("Not protected by any piece.")
                } else {
                    Text(defenders.count == 1 ? "Protected by one piece" : "Protected by \(defenders.count) pieces")
                    ForEach(defenders, id: \.self) { square in
                        if let code = pieces[square] {
                            HStack {
                                MarkIcon(role: "DEFENDER", size: 12)
                                Text("\(pieceName(code)) on \(square)")
                            }
                        }
                    }
                }
            }.padding(14).background(Color.surface, in: .rect(cornerRadius: 16))
        }

        if let hint = state.hint {
            VStack(alignment: .leading, spacing: 8) {
                Label("Hint", systemImage: "lightbulb").bold()
                Text(hint.text)
                Text("Moves made after a hint are marked as assisted in the review.").font(.reading(14))
            }.padding(14).foregroundStyle(Color.umber).background(Color.honey, in: .rect(cornerRadius: 16))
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
                HStack {
                    Notation(label: first.moveLabel, tone: first.tone)
                    Spacer()
                    Button(hidden ? "Show" : "Hide", systemImage: hidden ? "eye" : "eye.slash") { hidden.toggle() }
                        .frame(minHeight: 44)
                }
                if !hidden {
                    ForEach(state.events, id: \.id) { event in
                        if event.id != first.id { Notation(label: event.moveLabel, tone: event.tone) }
                        if !event.expanded.isEmpty || event.evidence != nil || !event.marks.isEmpty {
                            Button { show(event) } label: {
                                VStack(alignment: .leading, spacing: 10) {
                                    Text(event.brief).multilineTextAlignment(.leading)
                                    Label("Show Me Why", systemImage: "arrow.right")
                                        .font(.reading(16).bold()).foregroundStyle(Color.forest)
                                        .padding(.horizontal, 16).frame(minHeight: 44)
                                        .background(Color.leaf, in: Capsule())
                                }
                            }.buttonStyle(.plain)
                        } else {
                            Text(event.brief)
                        }
                    }
                }
            }.padding(.horizontal, 14).padding(.vertical, 8)
                .background(Color.surface, in: .rect(cornerRadius: 16))
        } else if state.hint == nil && state.opponentIntent == nil && selection == nil {
            Text("When a move matters, I explain it here.").foregroundStyle(Color.muted)
        }
    }
}

/// A replay holds its own frames even if a pending opponent reply arrives.
struct Replay {
    let event: TeachingEvent
    let frames: [ReplayFrame]
    let line: EvidenceLine
    var step = 0
    var key: String { event.id + line.name }
    var frame: ReplayFrame { frames[step] }
    var next: ReplayFrame? { step + 1 < frames.count ? frames[step + 1] : nil }
}

struct EvidencePanel: View {
    let replay: Replay
    let step: (Int) -> Void
    let choose: (EvidenceLine) -> Void

    var body: some View {
        let event = replay.event
        Notation(label: event.moveLabel, tone: event.tone)
        Text(event.brief)
        if event.alternative != nil {
            Picker("Line", selection: Binding(get: { replay.line }, set: choose)) {
                Text("Your Move").tag(EvidenceLine.main)
                Text("Better Alternative").tag(EvidenceLine.alternative)
            }.pickerStyle(.segmented)
            if replay.line == .alternative { Text("If the same capture is tried, you can recapture.") }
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
    }

    private var start: String {
        let continuation = replay.line == .alternative ? replay.event.alternative : replay.event.evidence
        return continuation?.fromPly == replay.event.ply ? String(localized: "After your move") : String(localized: "Before your move")
    }
}
