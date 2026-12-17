// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CocoaCore

extension Color {
    init(_ day: Int, _ night: Int? = nil) {
        self.init(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? night ?? day : day
            return UIColor(red: CGFloat(hex >> 16) / 255, green: CGFloat(hex >> 8 & 255) / 255,
                           blue: CGFloat(hex & 255) / 255, alpha: 1)
        })
    }

    static let page = Color(0xFBF6EF, 0x17110E)
    static let ink = Color(0x2A1F19, 0xF0E4D7)
    static let muted = Color(0x5E4F44, 0xD3C2B2)
    static let cocoa = Color(0x5C3D2E, 0xE6BEA2)
    static let cream = Color(0xFFF8F1, 0x3F2517)
    static let surface = Color(0xF6EFE5, 0x251D18)
    static let border = Color(0xDCCFBF, 0x4A3D34)
    static let sage = Color(0x4A6A4C, 0xB0CBA6)
    static let leaf = Color(0xD6E5CF, 0x354B36)
    static let forest = Color(0x1C301E, 0xD2E8C8)
    static let honey = Color(0xF6E2B3, 0x574000)
    static let umber = Color(0x3A2A00, 0xFFE3A1)
    static let clay = Color(0xF7DBD1, 0x76301D)
}

extension Font {
    static func titleFace(_ size: CGFloat = 23) -> Font {
        .custom("Fraunces-9ptBlack", size: size, relativeTo: .title2)
    }

    static func reading(_ size: CGFloat = 17) -> Font {
        .custom("AtkinsonHyperlegibleNext-Regular", size: size, relativeTo: .body)
    }
}

struct CocoaButton: ButtonStyle {
    var fill: Color = .cocoa
    var text: Color = .cream
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.reading(17).bold())
            .multilineTextAlignment(.center)
            .foregroundStyle(text)
            .frame(maxWidth: .infinity, minHeight: 44)
            .padding(.vertical, 5)
            .background(fill, in: Capsule())
            .opacity(enabled ? (configuration.isPressed ? 0.72 : 1) : 0.5)
    }
}

struct Brand: View {
    var body: some View {
        HStack(spacing: 12) {
            Image("hero_cocoa").resizable().frame(width: 50, height: 50)
                .clipShape(.rect(cornerRadius: 14)).accessibilityHidden(true)
            Text("Chess & Cocoa").font(.titleFace()).accessibilityAddTraits(.isHeader)
        }
    }
}

extension Side {
    var label: String { self == .white ? String(localized: "White") : String(localized: "Black") }
}

extension Difficulty {
    var label: String { name.capitalized }

    var detail: LocalizedStringKey {
        switch self {
        case .gentle: "Thinks less deeply and sometimes picks an easier move on purpose."
        case .steady: "A fair challenge once you know how the pieces move."
        default: "Plays its plans carefully and rarely gives anything away."
        }
    }
}

extension GameOutcome {
    func result(for human: Side) -> String {
        guard let winner else { return String(localized: "Draw") }
        return winner == human ? String(localized: "You won") : String(localized: "I won this one")
    }

    var ending: String {
        switch reason {
        case .checkmate: String(localized: "Checkmate")
        case .stalemate: String(localized: "Stalemate")
        case .insufficientMaterial: String(localized: "Not enough material to mate")
        case .fiftyMoveRule: String(localized: "Fifty-move rule")
        case .threefoldRepetition: String(localized: "Threefold repetition")
        default: String(localized: "Resigned")
        }
    }
}
