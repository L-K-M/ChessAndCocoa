// SPDX-License-Identifier: GPL-3.0-or-later
import CocoaCore
import SwiftUI

func pieceName(_ code: String) -> String {
    let kind: String
    switch code.lowercased() {
    case "p": kind = String(localized: "pawn")
    case "n": kind = String(localized: "knight")
    case "b": kind = String(localized: "bishop")
    case "r": kind = String(localized: "rook")
    case "q": kind = String(localized: "queen")
    default: kind = String(localized: "king")
    }
    return code == code.uppercased() ? String(localized: "White \(kind)") : String(localized: "Black \(kind)")
}

func pieceImage(_ code: String, flat: Bool) -> some View {
    let side = code == code.uppercased() ? "w" : "b"
    let asset = flat ? side + code.uppercased() : "cocoa_piece_" + side + code.lowercased()
    return Image(asset).resizable().aspectRatio(contentMode: .fit)
}

typealias Marks = [String: [String]]

private let guide = Color(0x2E5E3B)
private let halo = Color(0xFFF8EC)
private let mulberry = Color(0x7A3A63)

struct MarkIcon: View {
    let role: String
    let size: CGFloat
    private var style: (String, Color) {
        switch role {
        case "TARGET": ("circle", mulberry)
        case "ATTACKER": ("triangle.fill", guide)
        case "DEFENDER": ("square.fill", Color(0x4B3226))
        case "THREAT": ("xmark", mulberry)
        default: ("circle.fill", Color(0x946710))
        }
    }

    var body: some View {
        Image(systemName: style.0).resizable().scaledToFit().fontWeight(.bold)
            .foregroundStyle(style.1).frame(width: size, height: size)
            .background(halo.opacity(role == "TARGET" ? 0 : 0.9), in: .rect(cornerRadius: 2))
            .accessibilityHidden(true)
    }
}

private struct Corners: Shape {
    var filled: Bool
    func path(in rect: CGRect) -> Path {
        var path = Path()
        let n = rect.width * 0.22
        for x in [rect.minX, rect.maxX] {
            for y in [rect.minY, rect.maxY] {
                path.move(to: CGPoint(x: x, y: y == rect.minY ? y + n : y - n))
                path.addLine(to: CGPoint(x: x, y: y))
                path.addLine(to: CGPoint(x: x == rect.minX ? x + n : x - n, y: y))
                if filled { path.closeSubpath() }
            }
        }
        return path
    }
}

private struct Tile: View {
    let square: String
    let piece: String?
    let selected: Bool
    let last: Bool
    let canMove: Bool
    let check: Bool
    let roles: [String]
    let previousChoice: String?
    let tap: ((String) -> Void)?
    let size: CGFloat

    var body: some View {
        Group {
            if let tap {
                Button { tap(square) } label: { overlays }
                    .buttonStyle(.plain)
            } else {
                overlays.accessibilityElement(children: .ignore)
            }
        }
        .accessibilityLabel("\(square), \(piece.map(pieceName) ?? String(localized: "empty"))")
        .accessibilityValue(spoken)
        .accessibilityIdentifier("square-\(square)")
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var spoken: String {
        var labels = roles.map { canMove && $0 == "THREAT" ? String(localized: "Can be taken after moving") : $0.lowercased() }
        if let move = previousChoice {
            labels.append(String(localized: "Coach’s last choice, from \(move.prefix(2)) to \(move.dropFirst(2).prefix(2))"))
        }
        if canMove { labels.append(piece == nil ? String(localized: "you can move here") : String(localized: "you can capture here")) }
        if check { labels.append(String(localized: "in check")) }
        if last { labels.append(String(localized: "last move")) }
        return labels.joined(separator: ", ")
    }

    private var overlays: some View {
        ZStack {
            if selected { Rectangle().strokeBorder(guide, lineWidth: size * 0.07) }
            if last && !selected {
                Corners(filled: false).stroke(Color(0x6B4A1A), lineWidth: size * 0.045).padding(size * 0.03)
            }
            if canMove {
                if piece == nil {
                    Circle().fill(guide.opacity(0.85)).overlay(Circle().stroke(halo))
                        .frame(width: size * 0.31, height: size * 0.31)
                } else {
                    Corners(filled: true).fill(guide).overlay(Corners(filled: true).stroke(halo))
                }
            }
            if check || roles.contains("TARGET") {
                Circle().stroke(halo, lineWidth: size * 0.11)
                    .overlay(Circle().stroke(check ? Color(0xA3452D) : mulberry, lineWidth: size * 0.07))
                    .padding(size * 0.065)
            }
            ForEach(["ATTACKER", "DEFENDER", "THREAT", "MOVED"], id: \.self) { role in
                if roles.contains(role) {
                    MarkIcon(role: role, size: size * 0.21)
                        .offset(x: size * (["ATTACKER", "MOVED"].contains(role) ? -0.33 : 0.33),
                                y: size * (["THREAT", "MOVED"].contains(role) ? 0.33 : -0.33))
                }
            }
        }.frame(width: size, height: size).contentShape(Rectangle())
    }
}

struct ChessBoard: View {
    let board: BoardViewData
    var mini = false
    var coordinates = false
    var contrast = false
    var selected: String?
    var marks: Marks = [:]
    var arrow: String?
    var previousChoice: String?
    var replay = false
    var line = ""
    var ply = 0
    var tap: ((String) -> Void)?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var previous: [String: String] = [:]
    @State private var slide: [String: CGSize] = [:]

    private var squares: [String] {
        let names = (1...8).reversed().flatMap { rank in "abcdefgh".map { "\($0)\(rank)" } }
        return board.whiteBelow ? names : names.reversed()
    }

    var body: some View {
        GeometryReader { proxy in
            let edge = min(proxy.size.width, proxy.size.height)
            let rim = edge * 0.017
            let cell = (edge - 2 * rim) / 8
            let names = squares
            let pieces = board.pieces
            let last = board.last ?? ""
            let destinations = board.moves.filter { String($0.prefix(2)) == selected }.map { String($0.dropFirst(2).prefix(2)) }
            ZStack(alignment: .topLeading) {
                RoundedRectangle(cornerRadius: rim * 1.7)
                    .fill(replay ? Color(0x6E9470) : contrast ? Color(0x2A2F33) : Color(0x4B3226, 0x3D2C22))
                ZStack(alignment: .topLeading) {
                    ForEach(0..<64, id: \.self) { i in
                        let square = names[i]
                        background(i, square, cell, isLast(square, last))
                            .offset(dx: point(i, cell))
                    }
                    ForEach(0..<64, id: \.self) { i in
                        let square = names[i]
                        if let code = pieces[square] {
                            let flat = contrast || mini
                            let side = cell * (flat ? 0.9 : 1.2)
                            pieceImage(code, flat: flat)
                                .frame(width: side, height: side)
                                .offset(x: (cell - side) / 2, y: flat ? cell * 0.05 : cell * (i < 8 ? -0.17 : -0.205))
                                .offset(dx: point(i, cell))
                                .offset(slide[square] ?? .zero)
                                .allowsHitTesting(false).accessibilityHidden(true)
                        }
                    }
                    if !mini {
                        ForEach(0..<64, id: \.self) { i in
                            let square = names[i]
                            Tile(square: square, piece: pieces[square], selected: square == selected,
                                 last: isLast(square, last), canMove: destinations.contains(square),
                                 check: board.check == square, roles: marks[square] ?? [],
                                 previousChoice: isLast(square, previousChoice ?? "") ? previousChoice : nil,
                                 tap: tap, size: cell)
                                .offset(dx: point(i, cell))
                        }
                    }
                    if let move = previousChoice,
                       let from = names.firstIndex(of: String(move.prefix(2))),
                       let to = names.firstIndex(of: String(move.dropFirst(2).prefix(2))) {
                        let start = point(from, cell)
                        let end = point(to, cell)
                        ChoiceArrow(start: CGPoint(x: start.x + cell / 2, y: start.y + cell / 2),
                                    end: CGPoint(x: end.x + cell / 2, y: end.y + cell / 2), cell: cell)
                            .frame(width: cell * 8, height: cell * 8)
                    }
                    if let arrow, let from = names.firstIndex(of: String(arrow.prefix(2))),
                       let to = names.firstIndex(of: String(arrow.dropFirst(2).prefix(2))) {
                        direction(point(from, cell), point(to, cell), cell)
                    }
                }
                .frame(width: cell * 8, height: cell * 8, alignment: .topLeading)
                .padding(rim)
            }
            .frame(width: edge, height: edge)
            .environment(\.layoutDirection, .leftToRight)
            .onChange(of: ply, initial: true) { old, value in
                defer { previous = pieces }
                guard value == old + 1, !reduceMotion, let move = board.last,
                      let from = names.firstIndex(of: String(move.prefix(2))),
                      let to = names.firstIndex(of: String(move.dropFirst(2).prefix(2))) else { return }
                func delta(_ origin: Int, _ destination: Int) -> CGSize {
                    let start = point(origin, cell), end = point(destination, cell)
                    return CGSize(width: start.x - end.x, height: start.y - end.y)
                }
                var offsets = [names[to]: delta(from, to)]
                // Match a companion piece by comparing snapshots (castling).
                if let left = names.indices.first(where: { $0 != from && previous[names[$0]] != nil && pieces[names[$0]] == nil }),
                   let arrived = names.indices.first(where: {
                       $0 != to && previous[names[$0]] == nil && pieces[names[$0]] == previous[names[left]]
                   }) {
                    offsets[names[arrived]] = delta(left, arrived)
                }
                slide = offsets
                DispatchQueue.main.async {
                    withAnimation(.easeOut(duration: 0.22)) { slide = [:] }
                }
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .id(line)
    }

    private func point(_ i: Int, _ cell: CGFloat) -> CGPoint {
        CGPoint(x: CGFloat(i % 8) * cell, y: CGFloat(i / 8) * cell)
    }

    private func isLast(_ square: String, _ last: String) -> Bool {
        last.prefix(2) == square || last.dropFirst(2).prefix(2) == square
    }

    private func background(_ i: Int, _ square: String, _ size: CGFloat, _ last: Bool) -> some View {
        let light = (i / 8 + i % 8).isMultiple(of: 2)
        let normal = light ? Color(0xEFDFC5, 0xDCC6A6) : Color(0xB4886A, 0x9C7357)
        return ZStack {
            Rectangle().fill(contrast ? (light ? Color.white : Color(0x7D8C99)) : normal)
            if last { Color(0xE2B85A).opacity(0.5) }
            if selected == square { guide.opacity(0.28) }
            if board.check == square { Color(0xA3452D).opacity(0.3) }
            if coordinates {
                if i % 8 == 0 {
                    Text(String(square.suffix(1))).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                }
                if i >= 56 {
                    Text(String(square.prefix(1))).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                }
            }
        }
        .font(.system(size: size * 0.21, weight: .bold)).foregroundStyle(light || contrast ? Color(0x493224) : Color.white)
        .frame(width: size, height: size).accessibilityHidden(true)
    }

    private func direction(_ start: CGPoint, _ end: CGPoint, _ cell: CGFloat) -> some View {
        let angle = atan2(end.y - start.y, end.x - start.x)
        let tip = CGPoint(x: end.x + cell / 2, y: end.y + cell / 2)
        let path = Path { p in
            p.move(to: CGPoint(x: start.x + cell / 2, y: start.y + cell / 2))
            p.addLine(to: tip)
            for a in [angle + 0.6, angle - 0.6] {
                p.move(to: tip)
                p.addLine(to: CGPoint(x: tip.x - 0.4 * cell * cos(a), y: tip.y - 0.4 * cell * sin(a)))
            }
        }
        return path.stroke(halo, lineWidth: cell * 0.16)
            .overlay(path.stroke(guide, style: StrokeStyle(lineWidth: cell * 0.12, lineCap: .round)))
            .allowsHitTesting(false).accessibilityHidden(true)
    }
}

private extension View {
    func offset(dx point: CGPoint) -> some View { offset(x: point.x, y: point.y) }
}

/// The previous choice has a hollow tail and dashed shaft, unlike a hint or replay.
struct ChoiceArrow: View {
    var start = CGPoint(x: 5, y: 12)
    var end = CGPoint(x: 36, y: 12)
    var cell: CGFloat = 30

    var body: some View {
        Canvas { context, _ in
            let angle = atan2(end.y - start.y, end.x - start.x)
            func point(_ origin: CGPoint, _ along: CGFloat, _ across: CGFloat = 0) -> CGPoint {
                CGPoint(x: origin.x + cell * (along * cos(angle) - across * sin(angle)),
                        y: origin.y + cell * (along * sin(angle) + across * cos(angle)))
            }
            var shaft = Path()
            shaft.move(to: point(start, 0.13))
            shaft.addLine(to: point(end, -0.37))
            let ring = Path(ellipseIn: CGRect(x: start.x - cell * 0.12, y: start.y - cell * 0.12,
                                               width: cell * 0.24, height: cell * 0.24))
            var head = Path()
            head.move(to: point(end, -0.07))
            head.addLine(to: point(end, -0.37, 0.19))
            head.addLine(to: point(end, -0.37, -0.19))
            head.closeSubpath()
            for outline in [true, false] {
                let ink = GraphicsContext.Shading.color(outline ? halo : guide)
                let extra = outline ? cell * 0.065 : 0
                context.stroke(shaft, with: ink, style: StrokeStyle(lineWidth: cell * 0.09 + extra,
                               lineCap: .round, dash: [cell * 0.16, cell * 0.19]))
                context.stroke(ring, with: ink, lineWidth: cell * 0.07 + extra)
                if outline { context.stroke(head, with: ink, lineWidth: extra) }
                context.fill(head, with: ink)
            }
        }.allowsHitTesting(false).accessibilityHidden(true)
    }
}
