import SwiftUI

/// A list's loading block (Android's Skeleton): [rows] quiet cards in the muted surface, hidden from VoiceOver, as tall
/// as the list's rows (72 pt on family screens, 60 otherwise). Tokens only (I10a, D-372).
struct StarLoadingBlock: View {
    let rows: Int
    let look: StarLook

    var body: some View {
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        ForEach(0..<rows, id: \.self) { _ in
            Rectangle()
                .fill(colors.surfaceMuted)
                .frame(height: seen.friendly ? 72 : 60)
                .cornerRadius(StarRadius.xxl)
                .accessibilityHidden(true)
        }
    }
}
