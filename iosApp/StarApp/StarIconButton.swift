import SwiftUI

/// A button drawn as one symbol (Android's IconButton): StarTouch.minTarget at least, the symbol in ink, muted and
/// doing nothing when not usable; VoiceOver reads [saying] and "dimmed" then. The symbols point the reading way, so
/// they turn in Arabic (I10c, D-374: the calendar's month arrows).
struct StarIconButton: View {
    let symbol: String
    let saying: String
    let usable: Bool
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the screens' files can build one; its labels are no member's name (D-341).
    init(drawing: String, telling: String, allowed: Bool, onTap: @escaping () -> Void) {
        self.symbol = drawing
        self.saying = telling
        self.usable = allowed
        self.onTap = onTap
    }

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        Button {
            onTap()
        } label: {
            Image(systemName: symbol)
                .foregroundColor(usable ? colors.ink : colors.textMuted)
                .frame(minWidth: StarTouch.minTarget, minHeight: StarTouch.minTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .disabled(!usable)
        .accessibilityLabel(saying)
    }
}
