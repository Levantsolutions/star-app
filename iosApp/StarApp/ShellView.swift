import StarCore
import SwiftUI

/// The first iOS screen (step I2b): the wordmark and one amount formatted by the shared core, so a build shows that
/// the app links the Kotlin framework and calls it. System colours and fonts only until the design system (I7).
struct ShellView: View {
    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""

    var body: some View {
        VStack(spacing: 16) {
            Text(verbatim: "STARUCATION")
                .font(.largeTitle.bold())
            Text(verbatim: sample)
                .font(.title2)
                .environment(\.layoutDirection, .leftToRight)
        }
        .padding()
    }
}
