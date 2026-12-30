import SwiftUI

/// The empty state's picture (Android's `NothingWaitingPicture`, Illustrations.kt; #262 review L5): a tray with a
/// tick on a soft round, and two sparkles. Like Android's drawings it is flat, drawn in code from the brand colours on
/// a 100 by 100 grid scaled to its size, keeps its light colours in both themes (like the mark, never dark fills),
/// and is hidden from VoiceOver: the words beside it say everything.
struct StarNothingWaitingPicture: View {
    var across: CGFloat = 120

    var body: some View {
        Canvas { pad, _ in
            StarSketch.nothingWaiting(pad: &pad, unit: across / 100)
        }
        .frame(width: across, height: across)
        .accessibilityHidden(true)
    }
}

/// The drawing itself, in Android's order and numbers: each figure is on the 100 by 100 grid, times [unit].
enum StarSketch {
    static func nothingWaiting(pad: inout GraphicsContext, unit: CGFloat) {
        let paper: StarColorSet = StarColorSet.lightSet
        let mint: StarTagColors = StarTags.emeraldTag(isDark: false)
        let lilac: StarTagColors = StarTags.violetTag(isDark: false)
        let sky: StarTagColors = StarTags.blueTag(isDark: false)
        pad.fill(disc(50, 52, 44, unit), with: .color(mint.soft))
        pad.fill(sparkle(22, 26, 5, unit), with: .color(lilac.ink))
        pad.fill(sparkle(80, 30, 3.5, unit), with: .color(sky.ink))
        let tray: Path = outline([(22, 62), (36, 62), (40, 70), (60, 70), (64, 62), (78, 62), (74, 80), (26, 80)],
                                 closed: true, unit)
        pad.fill(tray, with: .color(paper.surface))
        pad.stroke(tray, with: .color(paper.emerald), lineWidth: 2.2 * unit)
        pad.fill(disc(50, 40, 11, unit), with: .color(paper.emerald))
        let tick: Path = outline([(45, 40.5), (49, 44.5), (56, 36.5)], closed: false, unit)
        pad.stroke(tick, with: .color(paper.surface), style: StrokeStyle(lineWidth: 2.6 * unit, lineCap: .round))
    }

    /// A filled round of radius [r] about ([cx], [cy]).
    static func disc(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ unit: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: (cx - r) * unit, y: (cy - r) * unit, width: 2 * r * unit, height: 2 * r * unit))
    }

    /// Straight lines through [corners], closed back to the first when [closed].
    static func outline(_ corners: [(CGFloat, CGFloat)], closed: Bool, _ unit: CGFloat) -> Path {
        var line: Path = Path()
        for (n, corner) in corners.enumerated() {
            let at: CGPoint = CGPoint(x: corner.0 * unit, y: corner.1 * unit)
            if n == 0 {
                line.move(to: at)
            } else {
                line.addLine(to: at)
            }
        }
        if closed {
            line.closeSubpath()
        }
        return line
    }

    /// A four-point sparkle, the drawings' only decoration: four quarter curves through the centre's pull.
    static func sparkle(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ unit: CGFloat) -> Path {
        let middle: CGPoint = CGPoint(x: cx * unit, y: cy * unit)
        var star: Path = Path()
        star.move(to: CGPoint(x: cx * unit, y: (cy - r) * unit))
        star.addQuadCurve(to: CGPoint(x: (cx + r) * unit, y: cy * unit), control: middle)
        star.addQuadCurve(to: CGPoint(x: cx * unit, y: (cy + r) * unit), control: middle)
        star.addQuadCurve(to: CGPoint(x: (cx - r) * unit, y: cy * unit), control: middle)
        star.addQuadCurve(to: CGPoint(x: cx * unit, y: (cy - r) * unit), control: middle)
        star.closeSubpath()
        return star
    }
}
