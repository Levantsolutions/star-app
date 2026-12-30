import StarCore
import SwiftUI

/// The first iOS screen (step I2b): the wordmark and one amount formatted by the shared core, so a build shows that
/// the app links the Kotlin framework and calls it. Since I7a (D-340) it draws in the app's own colours and fonts:
/// the canvas and ink of the light or dark set, the wordmark in Plus Jakarta Sans.
struct ShellView: View {
    @Environment(\.colorScheme) private var scheme
    /// The shared core's app model (I8a, D-344), from the window's first frame: every screen shows the wordmark until its
    /// own view comes (the welcome and sign-in screens in I8b, the shell in I9b).
    @StateObject private var state = StarAppState()
    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""

    var body: some View {
        let colors: StarColorSet = StarColorSet.of(isDark: scheme == .dark)
        let wordmark: StarTextStyle = StarType.style(StarTextRole.headlineMedium, friendly: false, arabic: false)
        let amount: StarTextStyle = StarType.style(StarTextRole.titleMedium, friendly: false, arabic: false)
        VStack(spacing: StarSpace.lg) {
            Text(verbatim: "STARUCATION")
                .font(wordmark.starFont)
                .foregroundColor(colors.ink)
            Text(verbatim: sample)
                .font(amount.starFont)
                .foregroundColor(colors.textMuted)
                .environment(\.layoutDirection, .leftToRight)
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(colors.canvas.ignoresSafeArea())
    }
}

/// The cover (I5a, D-321): the wordmark on the system background, filling the window, over whatever screen is open
/// while the scene is not active. System colours and fonts only until the design system (I7).
struct ShellCover: View {
    var body: some View {
        Text(verbatim: "STARUCATION")
            .font(.largeTitle.bold())
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(.background)
    }
}
