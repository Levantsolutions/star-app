import SwiftUI

/// I9c2a (D-352): the kit's choices and the family tile, for the Appearance sheet (I9c2b), after Android's Kit.kt.
/// Each is its own VoiceOver element: a chip and a segment read as selected buttons, a tile as one button with its
/// label, and nothing here holds a person's words.

/// A selectable chip (Android's StarChip, Kit.kt:330-358): a pill at least a touch target tall, the brand's soft fill
/// and a 2 pt brand edge when chosen with a tick beside the label, so colour is not the only signal; the surface and
/// a 1 pt faint edge when not.
struct StarChip: View {
    let words: String
    let chosen: Bool
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the screens' files can build a chip; its labels are no member's name (D-341).
    init(saying: String, marked: Bool, onTap: @escaping () -> Void) {
        self.words = saying
        self.chosen = marked
        self.onTap = onTap
    }

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let accent: StarThemeAccentColors = look.accent
        Button {
            onTap()
        } label: {
            HStack(spacing: StarSpace.sm) {
                if chosen {
                    Image(systemName: StarSymbols.check)
                        .resizable()
                        .scaledToFit()
                        .foregroundColor(accent.brand)
                        .frame(width: 14, height: 14)
                        .frame(width: 18, height: 18)
                        .accessibilityHidden(true)
                }
                StarText(words: words, which: StarTextRole.labelMedium, paint: chosen ? accent.brand : colors.ink, look: look)
            }
            .padding(.horizontal, StarSpace.lg)
            .frame(minHeight: StarTouch.minTarget)
            .background(Capsule().fill(chosen ? accent.brandSoft : colors.surface))
            .overlay(Capsule().strokeBorder(chosen ? accent.brand : colors.textFaint, lineWidth: chosen ? 2 : 1))
            .contentShape(Capsule())
        }
        .buttonStyle(StarPressStyle())
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

/// A large segmented choice (Android's SegmentedChoice, Kit.kt:395-425, its accent tone): each segment at least 56 pt
/// tall, the chosen one filled with the theme's brand and a white tick and label, in dark with a light edge that
/// sets it apart from the card. Side by side while every label fits its equal share on one line, with room for the
/// tick (each segment sized to the widest label chosen: Android decides on the equal share too, Kit.kt:404);
/// otherwise one segment per row, so no label
/// is cut (Android allows two lines side by side first; iOS chooses between the two layouts only).
struct StarSegmentedChoice: View {
    let labels: [String]
    let chosen: Int?
    let onPick: (Int) -> Void

    /// Explicit, so the screens' files can build one (D-341).
    init(picks: [String], marked: Int?, onPick: @escaping (Int) -> Void) {
        self.labels = picks
        self.chosen = marked
        self.onPick = onPick
    }

    var body: some View {
        let slots: [Int] = Array(labels.indices)
        ViewThatFits(in: .horizontal) {
            // Side by side, each segment as wide as the widest label with its tick (StarSegment's sizing stack), so
            // the row's ideal width is that times the count plus the gaps: it is chosen only when every label fits
            // its equal share uncut (R2's M1 on #285; Android decides on the equal share, Kit.kt:404)
            HStack(spacing: StarSpace.sm) {
                ForEach(slots, id: \.self) { slot in
                    StarSegment(words: labels[slot], on: chosen == slot, sizing: labels) {
                        onPick(slot)
                    }
                }
            }
            VStack(spacing: StarSpace.sm) {
                ForEach(slots, id: \.self) { slot in
                    StarSegment(words: labels[slot], on: chosen == slot, sizing: []) {
                        onPick(slot)
                    }
                }
            }
        }
    }
}

/// One segment of StarSegmentedChoice (Android's SegmentBox): deep brand fill with white text and tick when chosen,
/// never a dark tick on a light fill; the surface and a faint edge when not.
struct StarSegment: View {
    let words: String
    let on: Bool
    /// Side by side, every label of the choice, drawn hidden with the tick so the segment is as wide as the widest of
    /// them chosen; stacked, none, and the label wraps.
    let sizing: [String]
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let deep: Color = look.chosenFill
        let edge: Color = scheme == .dark ? colors.onDark.opacity(0.7) : deep
        Button {
            onTap()
        } label: {
            ZStack {
                ForEach(Array(sizing.indices), id: \.self) { other in
                    StarSegmentFace(words: sizing[other], on: true, oneLine: true, look: look)
                        .opacity(0)
                        .accessibilityHidden(true)
                }
                StarSegmentFace(words: words, on: on, oneLine: !sizing.isEmpty, look: look)
            }
            .padding(StarSpace.sm)
            .frame(maxWidth: .infinity, minHeight: 56)
            .background(RoundedRectangle(cornerRadius: StarRadius.xl).fill(on ? deep : colors.surface))
            .overlay(RoundedRectangle(cornerRadius: StarRadius.xl)
                .strokeBorder(on ? edge : colors.textFaint, lineWidth: on ? 2 : 1))
            .contentShape(RoundedRectangle(cornerRadius: StarRadius.xl))
        }
        .buttonStyle(StarPressStyle())
        .accessibilityAddTraits(on ? .isSelected : [])
    }

}

/// A segment's tick and label: the tick, 20 pt with a 6 pt gap (Android's 26 dp), shown only when chosen; the label on
/// one line side by side, wrapping when stacked.
struct StarSegmentFace: View {
    let words: String
    let on: Bool
    let oneLine: Bool
    let look: StarLook

    var body: some View {
        let here: StarLook = look
        let colors: StarColorSet = here.colors
        HStack(spacing: 6) {
            if on {
                Image(systemName: StarSymbols.check)
                    .resizable()
                    .scaledToFit()
                    .foregroundColor(colors.onSolid)
                    .frame(width: 15, height: 15)
                    .frame(width: 20, height: 20)
                    .accessibilityHidden(true)
            }
            StarText(words: words, which: StarTextRole.labelMedium, paint: on ? colors.onSolid : colors.ink, look: here)
                .lineLimit(oneLine ? 1 : nil)
                .multilineTextAlignment(.center)
        }
    }
}

/// A family home tile (Android's StarTile, Kit.kt:148-218, not calm): filled with the feature's bright colour, the
/// icon on a light ring of white at the start and the count at the end of one row, then the label in white on two
/// lines, shrinking to fit rather than growing the tile or breaking a word. VoiceOver reads it as one button with its
/// label. The staff (calm) tile comes with the first staff home.
struct StarTile: View {
    let tileWords: String
    let symbol: String
    let accent: StarAccentColors
    let waiting: Int
    /// The count's words, read after the label while the count is above zero (Android's countDescription, Kit.kt:154);
    /// nil reads the label alone, as the Appearance preview's tile does.
    let waitingWords: String?
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme
    /// Two of the label's lines, growing with Dynamic Type along its own text style, so every tile is the same height.
    @ScaledMetric private var twoLines: CGFloat
    /// The label's two lines at the default text size, against which twoLines gives the phone's text scale.
    private let baseLines: CGFloat

    /// Explicit, so the screens' files can build a tile (D-341).
    init(titled: String, icon: String, colours: StarAccentColors, waiting: Int, waitingSaid: String? = nil,
         onTap: @escaping () -> Void) {
        self.tileWords = titled
        self.symbol = icon
        self.accent = colours
        self.waiting = waiting
        self.waitingWords = waitingSaid
        self.onTap = onTap
        let style: StarTextStyle = StarType.style(StarTextRole.titleLarge, friendly: true, arabic: false)
        _twoLines = ScaledMetric(wrappedValue: style.rowHeight * 2, relativeTo: style.scalesWith)
        self.baseLines = style.rowHeight * 2
    }

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: true, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let paint: StarAccentColors = accent
        Button {
            onTap()
        } label: {
            VStack(alignment: .leading, spacing: StarSpace.md) {
                HStack(spacing: 0) {
                    Image(systemName: symbol)
                        .resizable()
                        .scaledToFit()
                        .foregroundColor(colors.onSolid)
                        .frame(width: 24, height: 24)
                        .frame(width: 44, height: 44)
                        .background(RoundedRectangle(cornerRadius: StarRadius.xl).fill(colors.onSolid.opacity(0.22)))
                    Spacer(minLength: 0)
                    if waiting > 0 {
                        StarCountBadge(tally: waiting, onColour: paint.solid)
                    }
                }
                StarText(words: tileWords, which: StarTextRole.titleLarge, paint: colors.onSolid, look: look)
                    .lineLimit(2)
                    .minimumScaleFactor(StarTile.readableFloor(0.6, twoLines / baseLines))
                    .frame(maxWidth: .infinity, minHeight: twoLines, alignment: .topLeading)
            }
            .padding(StarSpace.lg)
            .background(RoundedRectangle(cornerRadius: StarRadius.xxxl).fill(paint.solid))
            .contentShape(RoundedRectangle(cornerRadius: StarRadius.xxxl))
        }
        .buttonStyle(StarPressStyle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(StarTile.spoken(tileWords, waiting, waitingWords))
        .accessibilityAddTraits(.isButton)
    }
}

extension StarTile {
    /// Android's readableFloor (D-160, Kit.kt:292): [minScale] at the standard text size or smaller, and never below the
    /// standard size once the phone's text is larger (1 / the text scale, so 77% at 130%). iOS has no hyphenation for
    /// SwiftUI Text without AttributedString, which the gate refuses (D-349): a label that does not fit at the floor
    /// keeps its two lines (D-353).
    static func readableFloor(_ minScale: CGFloat, _ textScale: CGFloat) -> CGFloat {
        guard textScale > 1 else { return minScale }
        return max(minScale, min(1, 1 / textScale))
    }

    /// What VoiceOver reads (Android's `spoken`, Kit.kt:154): the label, then the count's words after a comma while
    /// the count is above zero and has words.
    static func spoken(_ words: String, _ tally: Int, _ said: String?) -> String {
        guard tally > 0, let counted = said else { return words }
        return words + ", " + counted
    }
}

/// A tile's count (Android's CountBadge on a tile): white, the tile's colour for the digits, at least 22 pt across,
/// Western digits in every language and "99+" past 99; hidden from VoiceOver, which reads the tile.
struct StarCountBadge: View {
    let tally: Int
    let onColour: Color
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: true, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let shown: String = tally > 99 ? StarWords.phrase(StarWordKey.badgeOverflow, shown: nil) : StarCounts.bare(tally)
        StarText(words: shown, which: StarTextRole.labelSmall, paint: onColour, look: look)
            .lineLimit(1)
            .padding(.horizontal, 6)
            .frame(minWidth: 22, minHeight: 22)
            .background(Capsule().fill(colors.onSolid))
            .accessibilityHidden(true)
    }
}

/// The SF Symbols the kit draws, a closed list: Android's StarIcons counterparts (StarIcons.kt).
enum StarSymbols {
    static let check = "checkmark"  // StarIcons.check
    static let palette = "paintpalette"  // StarIcons.theme, Rounded.Palette: the Appearance button (I9c2b)
    static let homework = "book"  // StarIcons.module(HOMEWORK), MenuBook: the Appearance preview's tile (I9c2b)
    static let previous = "chevron.backward"  // StarIcons.previous: the calendar's month back (I10c, D-374)
    static let forward = "chevron.forward"  // StarIcons.forward: the calendar's month on (I10c, D-374)
}
