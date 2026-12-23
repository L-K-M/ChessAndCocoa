// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CocoaCore

struct SettingsScreen: View {
    let model: GameModel
    private var prefs: ExperiencePreferences { model.state.preferences }

    var body: some View {
        Form {
            Section("Coaching") {
                Text("How much I explain").bold().accessibilityAddTraits(.isHeader)
                choice("Quiet", "Only serious moments.", prefs.commentary == .quiet) { update(commentary: .quiet) }
                choice("Normal", "Compare your move with the coach’s pick, see possible captures and learn how you affected my plans.", prefs.commentary == .normal) {
                    update(commentary: .normal)
                }
                choice("Detailed", "Also notes on good moves and my plan changes.", prefs.commentary == .detailed) {
                    update(commentary: .detailed)
                }
                Text("My intentions").bold().accessibilityAddTraits(.isHeader)
                choice("After your move", "I reveal what I was planning once your move has touched it.",
                       prefs.disclosure == .afterChoice) { update(disclosure: .afterChoice) }
                choice("With my move", "See my recorded aim as I play, then choose your reply. Your reply counts as assisted.",
                       prefs.disclosure == .withMove) { update(disclosure: .withMove) }
                choice("Only in the review", "I keep my plans to myself until the review.",
                       prefs.disclosure == .reviewOnly) { update(disclosure: .reviewOnly) }
                Toggle(isOn: Binding(get: { prefs.keepPractice }, set: { update(practice: $0) })) {
                    Text("Bring back your mistakes")
                    detail("Positions where you went wrong return for practice after a day, then after longer pauses. Turning this off deletes them.")
                }
                Toggle(isOn: Binding(get: { prefs.showNumbers }, set: { update(numbers: $0) })) {
                    Text("Show engine numbers")
                    detail("Adds rough pawn values to explanations.")
                }
            }.listRowBackground(Color.surface)
            Section {
                Toggle("Board coordinates", isOn: Binding(get: { prefs.showCoordinates }, set: { update(coordinates: $0) }))
                Toggle("High-contrast board", isOn: Binding(get: { prefs.highContrastBoard }, set: { update(contrast: $0) }))
                Picker("Board position", selection: Binding(get: { prefs.boardSide }, set: { update(side: $0) })) {
                    Text("Left").tag(BoardSide.left)
                    Text("Right").tag(BoardSide.right)
                }
            } header: {
                Text("Board")
            } footer: {
                Text("Board position applies in landscape and on wide screens. These settings never change how strongly I play or how carefully moves are checked.")
            }.listRowBackground(Color.surface)
        }
        .scrollContentBackground(.hidden).background(Color.page)
        .navigationTitle("Settings").navigationBarTitleDisplayMode(.inline)
    }

    private func choice(_ title: LocalizedStringKey, _ detail: LocalizedStringKey,
                        _ selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                    self.detail(detail)
                }
                Spacer()
                if selected { Image(systemName: "checkmark").foregroundStyle(Color.sage) }
            }.frame(minHeight: 44).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func detail(_ text: LocalizedStringKey) -> some View {
        Text(text).foregroundStyle(Color.muted).font(.reading(15)).fixedSize(horizontal: false, vertical: true)
    }

    private func update(commentary: CommentaryLevel? = nil, disclosure: DisclosureSetting? = nil,
                        numbers: Bool? = nil, coordinates: Bool? = nil, contrast: Bool? = nil, side: BoardSide? = nil,
                        practice: Bool? = nil) {
        let current = model.session.initial.state.preferences
        model.session.configure(preferences: current.doCopy(
            commentary: commentary ?? current.commentary, disclosure: disclosure ?? current.disclosure,
            showNumbers: numbers ?? current.showNumbers, showCoordinates: coordinates ?? current.showCoordinates,
            highContrastBoard: contrast ?? current.highContrastBoard, boardSide: side ?? current.boardSide,
            keepPractice: practice ?? current.keepPractice, schemaVersion: current.schemaVersion))
    }
}

struct AboutScreen: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Brand()
                if let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String {
                    Text("Version \(version)").foregroundStyle(Color.muted)
                }
                Text("License").font(.titleFace())
                Text("Chess & Cocoa is free software under the GNU General Public License, version 3 or later. It comes with no warranty.")
                Link("Complete source code, including the engine", destination: URL(string: "https://github.com/L-K-M/ChessAndCocoa")!)
                    .underline().frame(minHeight: 44)
                Text("Credits").font(.titleFace())
                Text("Stockfish 19 is © the Stockfish developers and licensed GPL-3.0-or-later. Its neural network was trained on Leela Chess Zero data under the Open Database License.")
                Text("Chess pieces by Colin M.L. Burnett, GPL-2.0-or-later.")
                Text("Fraunces and Atkinson Hyperlegible Next fonts, SIL Open Font License 1.1.")
                Text("Kotlin and kotlinx libraries, Apache License 2.0.")
                document("Read the GPL", "LICENSE")
                document("Third-party notices", "THIRD_PARTY_NOTICES.md")
            }.padding(22).frame(maxWidth: 600)
        }
        .frame(maxWidth: .infinity).background(Color.page)
        .navigationTitle("About & Licenses").navigationBarTitleDisplayMode(.inline)
    }

    private func document(_ title: LocalizedStringKey, _ file: String) -> some View {
        NavigationLink {
            ScrollView {
                if let url = Bundle.main.url(forResource: file, withExtension: nil),
                   let contents = try? String(contentsOf: url, encoding: .utf8) {
                    Text(verbatim: contents).textSelection(.enabled).font(.reading(15)).padding()
                } else {
                    ContentUnavailableView("Document unavailable", systemImage: "doc")
                }
            }.background(Color.page).navigationTitle(title).navigationBarTitleDisplayMode(.inline)
        } label: {
            Label(title, systemImage: "doc.text").frame(minHeight: 44)
        }
    }
}
