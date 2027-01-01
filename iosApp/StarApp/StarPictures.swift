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

/// The adopted STARUCATION mark (Android's `StarMark`, Components.kt:305-334; I9b2b, D-348), drawn from the brand kit's
/// own paths on its 64 by 64 grid: the light tile with its emerald edge, the emerald star and the open folio in the
/// classic brand blue. Never mirrored, recoloured or themed: the same in light and dark, and in Arabic. Decorative
/// beside the school's name, so VoiceOver skips it.
struct StarMark: View {
    let across: CGFloat

    /// Explicit, so the shell's file can build it at its size (memberwise labels are this file's alone, D-341).
    init(_ side: CGFloat = 48) {
        across = side
    }

    var body: some View {
        Canvas { pad, _ in
            StarSketch.mark(pad: &pad, unit: across / 64)
        }
        .frame(width: across, height: across)
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityHidden(true)
    }
}

extension StarSketch {
    /// The star's ten corners and the folio's two leaves, the kit's numbers, inside the tile at 9.6 and scale 0.7.
    static let markStar: [(CGFloat, CGFloat)] = [(32, 4), (36.06, 16.42), (49.12, 16.44), (38.56, 24.13), (42.58, 36.56),
                                                  (32, 28.9), (21.42, 36.56), (25.44, 24.13), (14.88, 16.44), (27.94, 16.42)]
    static let markFolioLeft: [(CGFloat, CGFloat)] = [(12, 40), (30, 49), (30, 59), (12, 50)]
    static let markFolioRight: [(CGFloat, CGFloat)] = [(52, 40), (34, 49), (34, 59), (52, 50)]

    static func mark(pad: inout GraphicsContext, unit: CGFloat) {
        let paper: StarColorSet = StarColorSet.lightSet
        let folio: StarThemeAccentColors = StarThemes.accents(StarThemeName.classic)
        let tile: Path = Path(roundedRect: CGRect(x: 2 * unit, y: 2 * unit, width: 60 * unit, height: 60 * unit),
                              cornerRadius: 14 * unit)
        pad.fill(tile, with: .color(paper.canvas))
        pad.stroke(tile, with: .color(paper.emerald), lineWidth: 4 * unit)
        let inner: CGFloat = 0.7 * unit
        pad.fill(markOutline(markStar, inner, 9.6 * unit), with: .color(paper.emerald))
        pad.fill(markOutline(markFolioLeft, inner, 9.6 * unit), with: .color(folio.brand))
        pad.fill(markOutline(markFolioRight, inner, 9.6 * unit), with: .color(folio.brand))
    }

    /// A closed outline through [corners], scaled by [scale] and moved by [shift] on both axes.
    static func markOutline(_ corners: [(CGFloat, CGFloat)], _ scale: CGFloat, _ shift: CGFloat) -> Path {
        var line: Path = Path()
        for (n, corner) in corners.enumerated() {
            let at: CGPoint = CGPoint(x: shift + corner.0 * scale, y: shift + corner.1 * scale)
            if n == 0 {
                line.move(to: at)
            } else {
                line.addLine(to: at)
            }
        }
        line.closeSubpath()
        return line
    }
}
