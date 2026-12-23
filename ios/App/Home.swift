// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CocoaCore

struct Home: View {
    let model: GameModel
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    Spacer(minLength: 0)
                    Brand().padding(.bottom, 20)
                    VStack(alignment: .leading, spacing: 8) {
                        Text("a cozy chess teaching app").font(.reading(16).bold()).foregroundStyle(Color.sage)
                        Text("Play a game.\nUnderstand the moves.").font(.titleFace(30))
                            .lineLimit(typeSize.isAccessibilitySize ? nil : 2).minimumScaleFactor(0.72)
                    }
                    if let game = model.state.resumable, let preview = model.snapshot.preview {
                        savedGame(game, preview)
                    } else {
                        VStack(alignment: .leading, spacing: 15) {
                            benefit("hourglass", "Untimed. Take as long as you like.")
                            benefit("book", "After your move, I explain what it changed.")
                            benefit("lightbulb", "Hints and take-backs whenever you want.")
                        }
                    }
                    Button { model.choosingGame = true } label: {
                        Label("New Game", systemImage: model.state.canContinue ? "plus" : "play.fill")
                    }
                    .buttonStyle(model.state.canContinue ? CocoaButton(fill: .surface, text: .cocoa) : CocoaButton())
                    .overlay(Capsule().stroke(model.state.canContinue ? Color.border : .clear))
                    .disabled(model.engine == .failed)

                    if !model.due.isEmpty {
                        Button { model.startPractice(model.due) } label: {
                            Label(model.due.count == 1 ? "Practice 1 position from your games" : "Practice \(model.due.count) positions from your games",
                                  systemImage: "arrow.uturn.backward")
                        }
                        .buttonStyle(CocoaButton(fill: .surface, text: .cocoa))
                        .overlay(Capsule().stroke(Color.border))
                        .disabled(model.engine != .ready)
                    }

                    if model.engine == .starting {
                        ProgressView("Warming up the chess engine…").frame(maxWidth: .infinity)
                    } else if model.engine == .failed {
                        Label("Chess engine unavailable. Close and reopen the app to try again.", systemImage: "exclamationmark.triangle")
                    }
                    Spacer(minLength: 0)
                    ViewThatFits {
                        HStack(spacing: 24) { links }.fixedSize()
                        VStack { links }
                    }.frame(maxWidth: .infinity)
                }
                .padding(.horizontal, 24).padding(.vertical, 10)
                .frame(maxWidth: 510, minHeight: proxy.size.height)
                .frame(maxWidth: .infinity)
            }
        }
        .background(Color.page.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .onAppear(perform: model.countDue)
    }

    @ViewBuilder private var links: some View {
        NavigationLink(value: Destination.settings) {
            Label("Settings", systemImage: "gearshape").frame(minHeight: 44)
        }
        NavigationLink(value: Destination.about) {
            Label("About & Licenses", systemImage: "info.circle").frame(minHeight: 44)
        }
    }

    private func benefit(_ symbol: String, _ label: LocalizedStringKey) -> some View {
        HStack(spacing: 12) {
            Image(systemName: symbol).foregroundStyle(Color.forest).frame(width: 38, height: 38)
                .background(Color.leaf, in: Circle()).accessibilityHidden(true)
            Text(label)
        }
    }

    private func savedGame(_ game: GameSummary, _ preview: BoardViewData) -> some View {
        VStack(spacing: 16) {
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout(spacing: 14))
            layout {
                ChessBoard(board: preview, mini: true)
                    .frame(width: 100, height: 100).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text("Your game").foregroundStyle(Color.sage).font(.reading(15).bold())
                    Text("\(game.difficulty.label) opponent").font(.titleFace(20))
                    Text("You play \(game.humanSide.label) · Move \(game.moveNumber)").font(.reading(15))
                    Text(game.humanToMove ? "Your move" : "My move next").bold()
                }
                Spacer(minLength: 0)
            }
            Button(action: model.resume) { Label("Continue", systemImage: "play.fill") }
                .buttonStyle(CocoaButton()).disabled(model.engine != .ready)
        }
        .padding(16).background(Color.surface, in: .rect(cornerRadius: 24))
    }
}

struct NewGame: View {
    let model: GameModel
    @State var difficulty: Difficulty
    @State private var side = SideChoice.white
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Play as").foregroundStyle(Color.sage).bold()
                    Picker("Play as", selection: $side) {
                        Text("White").tag(SideChoice.white)
                        Text("Black").tag(SideChoice.black)
                        Text("Either").tag(SideChoice.random)
                    }.pickerStyle(.segmented)
                    Text("Opponent").foregroundStyle(Color.sage).bold().padding(.top, 12)
                    ForEach([Difficulty.gentle, .steady, .keen], id: \.name) { choice in
                        let selected = choice == difficulty
                        Button { difficulty = choice } label: {
                            HStack(alignment: .top, spacing: 14) {
                                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                VStack(alignment: .leading, spacing: 5) {
                                    HStack {
                                        Text(choice.label).font(.reading(18).bold())
                                        Spacer()
                                        HStack(alignment: .bottom, spacing: 3) {
                                            ForEach(0..<3) { level in
                                                Capsule().fill(level <= Int(choice.ordinal) ? Color.cocoa : .border)
                                                    .frame(width: 5, height: CGFloat(level + 1) * 6)
                                            }
                                        }.accessibilityHidden(true)
                                    }
                                    Text(choice.detail).font(.reading(16))
                                }
                            }
                            .padding(16).foregroundStyle(selected ? Color.forest : .ink)
                            .background(selected ? Color.leaf : .surface, in: .rect(cornerRadius: 16))
                            .overlay(RoundedRectangle(cornerRadius: 16).stroke(selected ? Color.sage : .border))
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                    Text("Games are untimed. The opponent only changes how I play. Hints and explanations stay just as careful.")
                        .font(.reading(15)).foregroundStyle(Color.muted)
                    if model.engine == .failed { Text("Chess engine unavailable. Close and reopen the app to try again.") }
                }.padding(22).frame(maxWidth: 560)
            }
            .safeAreaInset(edge: .bottom) {
                Button { model.start(side, difficulty) } label: {
                    Label("Start Game", systemImage: "play.fill")
                }
                .buttonStyle(CocoaButton()).disabled(model.engine != .ready)
                .frame(maxWidth: 510).padding().background(Color.page)
            }
            .background(Color.page.ignoresSafeArea())
            .navigationTitle("New Game").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }.font(.reading()).foregroundStyle(Color.ink).tint(.cocoa)
    }
}
