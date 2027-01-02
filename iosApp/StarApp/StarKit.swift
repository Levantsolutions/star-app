import SwiftUI
import UIKit

// The shared look, the SwiftUI counterparts of the Android kit (ui/components: Components.kt, Kit.kt, Windows.kt; D-341):
// white cards with a hairline edge and a soft shadow, one blue call to action per screen, quieter outline and text
// actions, soft banners. Every control is at least StarTouch.minTarget (44 pt) tall, every text scales with Dynamic
// Type, every layout uses leading and trailing only (never left or right), so Arabic mirrors itself. Wording comes in
// as String values from the screen (the wording catalogue is I7c); no component holds text of its own.

/// What a component draws with: the colour set of the light or dark screen, the theme's accent (swapped in dark, as
/// Android's forDark), and the faces: Arabic, and family (Nunito body) or staff screens.
struct StarLook {
    let colors: StarColorSet
    let accent: StarThemeAccentColors
    /// The deep fill of a chosen segment: the theme's brand as in light, in both looks (Android's StarPalette.fill,
    /// `themeAccent.brand`, D-352), one place as Android's LocalStarPalette.
    let chosenFill: Color
    let arabic: Bool
    let friendly: Bool

    static func of(isDark: Bool, arabic: Bool, friendly: Bool, theme chosen: StarThemeName) -> StarLook {
        let theme: StarThemeAccentColors = StarThemes.accents(chosen)
        let shown = isDark ? theme.forDark() : theme
        return StarLook(colors: StarColorSet.of(isDark: isDark), accent: shown, chosenFill: theme.brand, arabic: arabic,
                        friendly: friendly)
    }

    /// The look of the screen a component is on: dark from the colour scheme, Arabic from the locale, and the colour
    /// theme chosen in the Appearance sheet (D-353), which every view that builds a look reads from the environment.
    static func reading(_ scheme: ColorScheme, _ place: Locale, friendly: Bool, theme chosen: StarThemeName) -> StarLook {
        of(isDark: scheme == .dark, arabic: place.identifier.hasPrefix("ar"), friendly: friendly, theme: chosen)
    }

    func style(_ which: StarTextRole) -> StarTextStyle {
        StarType.style(which, friendly: friendly, arabic: arabic)
    }
}

/// Text in one role of the type scale, with Android's letter spacing and line height (the gap the font's own line
/// leaves to Android's line height is added between lines, and grows with Dynamic Type).
struct StarText: View {
    let words: String
    let which: StarTextRole
    let paint: Color
    let look: StarLook
    /// Text a person wrote (a title, a message, a name): it takes its own direction, not the screen's (R2 M2).
    let ownDirection: Bool
    @Environment(\.layoutDirection) var layout
    @Environment(\.multilineTextAlignment) var aligned
    /// 1 at the default text size, growing with Dynamic Type along this role's own text style, so the gap between lines
    /// grows as the text does (R2 on #262; the I7c review's L2).
    @ScaledMetric var scale: CGFloat

    init(words: String, which: StarTextRole, paint: Color, look: StarLook, ownDirection: Bool = false) {
        self.words = words
        self.which = which
        self.paint = paint
        self.look = look
        self.ownDirection = ownDirection
        let here: StarLook = look
        let style: StarTextStyle = here.style(which)
        _scale = ScaledMetric(wrappedValue: 1, relativeTo: style.scalesWith)
    }

    var body: some View {
        let here: StarLook = look
        let style: StarTextStyle = here.style(which)
        let shown = ownDirection ? StarDirection.plain(words) : words
        let side = ownDirection ? StarDirection.resolved(shown) ?? layout : layout
        Text(shown)
            .font(style.starFont)
            .tracking(style.letterSpacing)
            .lineSpacing(max(0, style.rowHeight - StarFonts.naturalLine(style.fontName, points: style.pointSize)) * scale)
            .foregroundColor(paint)
            .fixedSize(horizontal: false, vertical: true)
            .multilineTextAlignment(ownDirection ? .leading : aligned)  // a centred label stays centred
            .frame(maxWidth: ownDirection ? .infinity : nil, alignment: .leading)
            .environment(\.layoutDirection, side)
    }
}

/// Text in its own direction, as Android's (shared core `format/TextDirection.kt`, A11Y-4, D-127): the bidirectional
/// embeddings, overrides and isolates a sender could hide in it are taken out, as `stripBidiControls` does, and its
/// first strong letter sets its direction, as `firstStrongDirection` does, so an English title starts at the left on
/// an Arabic screen and an Arabic one at the right on an English screen.
enum StarDirection {
    /// U+202A to U+202E and U+2066 to U+2069, exactly Android's `stripBidiControls` (R2 N4); the marks LRM, RLM and ALM,
    /// which reorder nothing, stay.
    static func plain(_ words: String) -> String {
        String(words.unicodeScalars.filter { scalar in
            !((0x202A...0x202E).contains(scalar.value) || (0x2066...0x2069).contains(scalar.value))
        })
    }

    /// The direction of the first strong letter, or nil when there is none (signs and Latin digits only): exactly
    /// Android's `firstStrongDirection` (R2 P2). U+0590 to U+08FF is strong right to left, Arabic-Indic digits too, as
    /// are the presentation forms and the scripts above the first plane; Latin letters, and any other letter of the
    /// first plane, are left to right; a letter above the first plane that is not right to left is no strong letter.
    static func resolved(_ words: String) -> LayoutDirection? {
        for scalar in words.unicodeScalars {
            let code = scalar.value
            if (0x0590...0x08FF).contains(code) || (0xFB1D...0xFDFF).contains(code) || (0xFE70...0xFEFF).contains(code)
                || (0x10800...0x10FFF).contains(code) || (0x1E800...0x1EFFF).contains(code) {
                return .rightToLeft
            }
            if code < 0x41 {
                continue
            }
            if (0x41...0x5A).contains(code) || (0x61...0x7A).contains(code)
                || (0xC0...0x24F).contains(code) && code != 0xD7 && code != 0xF7 {
                return .leftToRight
            }
            // Kotlin's Char.isLetter: the five letter categories, in the first plane only.
            let letters: [Unicode.GeneralCategory] = [.uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter,
                                                      .otherLetter]
            if code <= 0xFFFF && letters.contains(scalar.properties.generalCategory) {
                return .leftToRight
            }
        }
        return nil
    }
}

/// A gentle press: the control dims a little while held (Android's pressFeedback).
struct StarPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.8 : 1)
    }
}

/// The one primary action on a screen: the main action blue, 52 pt tall at least, bold label in white. [brand] is the
/// brand orange, for one button only: Sign in on the welcome screen. A screen file names at most one (D-341's gate).
struct StarPrimaryButton: View {
    let words: String
    var enabled = true
    var brand = false
    var friendly = false
    let onTap: () -> Void
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        Button {
            onTap()
        } label: {
            StarText(words: words, which: StarTextRole.labelLarge, paint: enabled ? colors.onSolid : colors.textMuted,
                     look: look)
                .multilineTextAlignment(.center)
                .padding(.horizontal, StarSpace.xl)
                .padding(.vertical, StarSpace.md)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(enabled ? (brand ? colors.brandOrange : colors.action) : colors.surfaceMuted)
                .cornerRadius(StarRadius.xl)
                .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .disabled(!enabled)
    }
}

/// A second choice beside the primary one: white with a soft grey edge and ink text; never filled.
struct StarSecondaryButton: View {
    let words: String
    var friendly = false
    let onTap: () -> Void
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        Button {
            onTap()
        } label: {
            StarText(words: words, which: StarTextRole.labelMedium, paint: colors.ink, look: look)
                .multilineTextAlignment(.center)
                .padding(.horizontal, StarSpace.lg)
                .padding(.vertical, StarSpace.md)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(colors.surface)
                .cornerRadius(StarRadius.xl)
                .overlay(RoundedRectangle(cornerRadius: StarRadius.xl).stroke(colors.divider.opacity(0.6), lineWidth: 1.5))
                .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
    }
}

/// The quietest action: accent text, no box. When not enabled, VoiceOver hears it as dimmed.
struct StarQuietButton: View {
    let words: String
    var enabled = true
    var friendly = false
    let onTap: () -> Void
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let accent: StarThemeAccentColors = look.accent
        Button {
            onTap()
        } label: {
            StarText(words: words, which: StarTextRole.labelMedium, paint: enabled ? accent.brand : colors.textMuted,
                     look: look)
                .padding(.horizontal, StarSpace.md)
                .frame(minWidth: StarTouch.minTarget, minHeight: StarTouch.minTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .disabled(!enabled)
    }
}

/// What a field holds, so the system's keyboard, password manager and one-time code filling can help (WCAG 3.3.8).
enum StarFieldKind {
    case freeText
    case accountName
    case existingPassword
    case freshPassword
    case signInCode
    /// A child's or a family's private words (a concern, a note): no autocorrection, capitals or spell checking, so
    /// the keyboard learns nothing from them, as Android's PrivateTextInput (D-140).
    case privateText
}

/// A labelled text field: the label above, a hairline edge that marks the field being typed in, 44 pt at least.
/// VoiceOver names the field itself by its label. Names, passwords, codes and private text take no autocorrection or
/// capitals. A password is hidden until shown, in one field that keeps its text (StarSecretEntry).
struct StarTextField: View {
    let fieldName: String
    let entry: Binding<String>
    var kind = StarFieldKind.freeText
    var friendly = false
    var showWords = ""
    var hideWords = ""
    @State var revealed = false
    @State var typing = false
    @FocusState var inPlain: Bool
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let accent: StarThemeAccentColors = look.accent
        let field: StarTextStyle = look.style(StarTextRole.bodyLarge)
        let secret = kind == StarFieldKind.existingPassword || kind == StarFieldKind.freshPassword
        let kept = secret || kind == StarFieldKind.privateText
        let marked = inPlain || typing
        VStack(alignment: .leading, spacing: StarSpace.xs) {
            StarText(words: fieldName, which: StarTextRole.bodySmall, paint: colors.textMuted, look: look)
                .accessibilityHidden(true)
            HStack(spacing: StarSpace.sm) {
                if kept {
                    StarSecretEntry(entry: entry, concealed: secret && !revealed, fieldName: fieldName, kind: kind,
                                    face: field.starUIFont, ink: UIColor(colors.ink), typing: $typing)
                        .frame(minHeight: StarTouch.minTarget)
                } else {
                    TextField("", text: entry)
                        .focused($inPlain)
                        .accessibilityLabel(fieldName)
                        .font(field.starFont)
                        .foregroundColor(colors.ink)
                        .textContentType(StarTextField.contentKind(kind))
                        .autocorrectionDisabled(kind != StarFieldKind.freeText)
                        .textInputAutocapitalization(kind == StarFieldKind.freeText ? .sentences : .never)
                        .frame(minHeight: StarTouch.minTarget)
                }
                if secret && !showWords.isEmpty {
                    StarQuietButton(words: revealed ? hideWords : showWords, friendly: friendly) { revealed.toggle() }
                }
            }
            .padding(.horizontal, StarSpace.md)
            .background(colors.surface)
            .cornerRadius(StarRadius.lg)
            .overlay(RoundedRectangle(cornerRadius: StarRadius.lg)
                .stroke(marked ? accent.brand : colors.textFaint, lineWidth: marked ? 2 : 1))
        }
    }

    private static func contentKind(_ kind: StarFieldKind) -> UITextContentType? {
        switch kind {
        case StarFieldKind.freeText:
            return nil
        case StarFieldKind.accountName:
            return UITextContentType.username
        case StarFieldKind.existingPassword:
            return UITextContentType.password
        case StarFieldKind.freshPassword:
            return UITextContentType.newPassword
        case StarFieldKind.signInCode:
            return UITextContentType.oneTimeCode
        case StarFieldKind.privateText:
            return nil
        }
    }
}

/// One UIKit field for a password or private text (R2 M3, L2, L3). A secure SwiftUI field swapped for a plain one, or
/// a secure UITextField typed in again, clears its whole text on the next keystroke; here, while the password is
/// hidden, the keeper makes each edit at the field's own selection, so the field never clears the text it holds, and
/// Show or Hide only changes how it is drawn, as Android changes the visual transformation. The field is a
/// StarPrivateField, so its text is never copied out. VoiceOver names the field itself by its label.
struct StarSecretEntry: UIViewRepresentable {
    let entry: Binding<String>
    let concealed: Bool
    let fieldName: String
    let kind: StarFieldKind
    let face: UIFont
    let ink: UIColor
    let typing: Binding<Bool>

    func makeCoordinator() -> StarSecretKeeper {
        StarSecretKeeper(entry: entry, typing: typing)
    }

    func makeUIView(context: Context) -> UITextField {
        let field = StarPrivateField()
        field.delegate = context.coordinator
        field.autocorrectionType = .no
        field.autocapitalizationType = .none
        field.spellCheckingType = .no
        field.smartDashesType = .no
        field.smartQuotesType = .no
        field.smartInsertDeleteType = .no
        field.adjustsFontForContentSizeCategory = true
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        // R2 P1: the two other ways out of the field: an iPad's text drag, and Writing Tools from iOS 18.
        field.textDragInteraction?.isEnabled = false
        if #available(iOS 18, *) {
            field.writingToolsBehavior = .none
        }
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        let keeper: StarSecretKeeper = context.coordinator
        keeper.entry = entry
        keeper.typing = typing
        field.accessibilityLabel = fieldName
        field.font = face
        field.textColor = ink
        field.textContentType = kind == StarFieldKind.freshPassword ? UITextContentType.newPassword
            : kind == StarFieldKind.existingPassword ? UITextContentType.password : nil
        if field.isSecureTextEntry != concealed {
            let shown = field.text
            field.isSecureTextEntry = concealed
            field.text = shown  // set again after the switch, so the text and the caret stay
        }
        if field.text != entry.wrappedValue {
            field.text = entry.wrappedValue
        }
    }
}

/// A field whose text never leaves it (R2 N1, children first): only Paste and Select All are offered, as Android's
/// PrivateTextInput, so Copy, Cut, Share, Look Up and Translate cannot carry a child's words to the pasteboard, to
/// another device's clipboard or to another app. The keyboard's Copy and Cut keys meet the same refusal.
final class StarPrivateField: UITextField {
    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        action == #selector(paste(_:)) || action == #selector(selectAll(_:))
    }
}

/// The delegate of a StarSecretEntry: it keeps the binding and tells the field where the typing is. For private text
/// UIKit makes the edit, so the caret, undo, marked text and dictation work (R2 N3); for a password while it is hidden,
/// the keeper makes it, at the field's own selection, so a secure field typed in again never clears its text (R2 N2).
final class StarSecretKeeper: NSObject, UITextFieldDelegate {
    var entry: Binding<String>
    var typing: Binding<Bool>
    /// While the keeper puts the kept text back into a secure field that has just been focused (attempt 2 below).
    var restoring = false

    init(entry: Binding<String>, typing: Binding<Bool>) {
        self.entry = entry
        self.typing = typing
    }

    func textField(_ field: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
        guard field.isSecureTextEntry, !restoring else {
            return true  // private text, a shown password, and the restore below: UIKit edits
        }
        // The kept text is the binding's, not what the field shows: UIKit may already have cleared a secure field that
        // is typed in again (run 52810636402: "1" where "secret1" was kept).
        let before = entry.wrappedValue as NSString
        let picked = field.selectedTextRange
        var at = before.length
        var span = 0
        if let picked {
            at = min(field.offset(from: field.beginningOfDocument, to: picked.start), before.length)
            span = min(field.offset(from: picked.start, to: picked.end), before.length - at)
        }
        // AutoFill or a paste that replaces the whole text (R2's edge): UIKit's own range is the edit.
        if range.location == 0 && range.length == before.length && (string as NSString).length > 1 {
            at = 0
            span = before.length
        }
        let after = before.replacingCharacters(in: NSRange(location: at, length: span), with: string)
        field.text = after
        entry.wrappedValue = after
        if let caret = field.position(from: field.beginningOfDocument, offset: at + (string as NSString).length) {
            field.selectedTextRange = field.textRange(from: caret, to: caret)  // the caret stays after what was typed
        }
        return false
    }

    /// Attempt 2 for run 52810636402 (hypothesis: a secure field that becomes first responder clears its whole text
    /// on the next insertion, whatever the delegate does, unless the text came in through the keyboard input since it
    /// was focused): the kept text is put back through insertText, which spends that clear, and the caret is at its end.
    func textFieldDidBeginEditing(_ field: UITextField) {
        typing.wrappedValue = true
        let kept = entry.wrappedValue
        if field.isSecureTextEntry && !kept.isEmpty {
            restoring = true
            field.text = ""
            field.insertText(kept)
            field.undoManager?.removeAllActions()  // R2's Q2: no undo step holds the password
            restoring = false
            entry.wrappedValue = kept
        }
    }

    func textFieldDidChangeSelection(_ field: UITextField) {
        sync(field)
    }

    /// The edit menu keeps the standard edit group alone (what canPerformAction allows of it: Paste, Select All), so
    /// Share, Look Up and Translate are not offered (R2 N1).
    func textField(_ field: UITextField, editMenuForCharactersIn range: NSRange,
                   suggestedActions: [UIMenuElement]) -> UIMenu? {
        UIMenu(children: suggestedActions.filter { offered in
            (offered as? UIMenu)?.identifier == UIMenu.Identifier.standardEdit
        })
    }

    func textFieldDidEndEditing(_ field: UITextField) {
        sync(field)  // R2 P3: a forward delete may change no selection
        typing.wrappedValue = false
    }

    func textFieldShouldReturn(_ field: UITextField) -> Bool {
        sync(field)
        return field.resignFirstResponder()
    }

    /// The binding follows the field, unless the field is secure and was cleared by UIKit rather than by the person.
    private func sync(_ field: UITextField) {
        let now = field.text ?? ""
        if entry.wrappedValue != now && !(field.isSecureTextEntry && now.isEmpty && restoring) {
            entry.wrappedValue = now
        }
    }
}

/// A white card with the hairline edge and a soft shadow; roomier on family screens, tighter on staff screens.
struct StarCardFrame: ViewModifier {
    var friendly = false
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    func body(content: Content) -> some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        content
            .padding(.horizontal, friendly ? StarSpace.lg : 14)
            .padding(.vertical, friendly ? 14 : StarSpace.md)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(colors.surface)
            .cornerRadius(StarRadius.xxl)
            .overlay(RoundedRectangle(cornerRadius: StarRadius.xxl).stroke(colors.line, lineWidth: 1))
            .shadow(color: colors.ink.opacity(0.08), radius: 3)
    }
}

/// A tappable card row on Today and in lists: the whole card is the target, 60 pt at least (76 on family screens);
/// VoiceOver reads it as one button. The arrow points the reading way, so it turns in Arabic.
struct StarListRow: View {
    let title: String
    var detail = ""
    var eyebrow = ""
    var friendly = false
    var onTap: (() -> Void)? = nil

    /// Explicit, so the screens' files can build a row; its labels are no member's name, so the memberwise labels stay
    /// the kit file's alone (D-341, the I9b1 review's M4).
    init(heading: String, note: String = "", above: String = "", friendly: Bool = false, onTap: (() -> Void)? = nil) {
        self.title = heading
        self.detail = note
        self.eyebrow = above
        self.friendly = friendly
        self.onTap = onTap
    }
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let row = HStack(spacing: StarSpace.md) {
            VStack(alignment: .leading, spacing: 2) {
                if !eyebrow.isEmpty {
                    StarText(words: eyebrow, which: StarTextRole.labelSmall, paint: colors.emerald, look: look)
                }
                StarText(words: title, which: StarTextRole.titleSmall, paint: colors.ink, look: look, ownDirection: true)
                if !detail.isEmpty {
                    StarText(words: detail, which: StarTextRole.bodySmall, paint: colors.textMuted, look: look,
                             ownDirection: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if onTap != nil {
                Image(systemName: "chevron.forward")
                    .foregroundColor(colors.textFaint)
                    .accessibilityHidden(true)
            }
        }
        .frame(minHeight: friendly ? 76 - 2 * 14 : 60 - 2 * StarSpace.md)  // the card's own padding taken off
        .modifier(StarCardFrame(friendly: friendly))
        if let onTap {
            Button {
                onTap()
            } label: {
                row.contentShape(Rectangle())
            }
            .buttonStyle(StarPressStyle())
        } else {
            row.accessibilityElement(children: .combine)
        }
    }
}

/// The tone of a banner; the words always carry the meaning, never colour alone.
enum StarTone {
    case info
    case success
    case warning
    case error
}

/// A soft banner with a tone icon and a faint edge; VoiceOver reads it as one element and announces it when it appears.
struct StarNotice: View {
    let words: String
    let tone: StarTone
    var friendly = false
    /// A notice holding a person's words (a reason given, a message) takes their direction, as Android's ownDirection.
    var ownDirection = false
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let shade = StarNotice.shade(tone, look)
        HStack(alignment: .top, spacing: StarSpace.md) {
            Image(systemName: StarNotice.symbol(tone))
                .foregroundColor(shade.0)
                .accessibilityHidden(true)
            StarText(words: words, which: StarTextRole.bodyMedium, paint: colors.ink, look: look, ownDirection: ownDirection)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, StarSpace.lg)
        .padding(.vertical, 14)
        .background(shade.1)
        .cornerRadius(StarRadius.xl)
        .overlay(RoundedRectangle(cornerRadius: StarRadius.xl).stroke(shade.2.opacity(0.35), lineWidth: 1))
        .accessibilityElement(children: .combine)
        // Announced when it appears and again when its words change in place, as Android's polite live region.
        .task(id: words) { UIAccessibility.post(notification: UIAccessibility.Notification.announcement, argument: words) }
    }

    /// The tone's writing, fill and edge colours, as Android's noticeLook.
    static func shade(_ tone: StarTone, _ look: StarLook) -> (Color, Color, Color) {
        let here: StarLook = look
        let colors: StarColorSet = here.colors
        let accent: StarThemeAccentColors = here.accent
        switch tone {
        case StarTone.info:
            return (accent.brand, accent.brandSoft, accent.brand)
        case StarTone.success:
            return (colors.emerald, colors.emeraldSurface, colors.emeraldBorder)
        case StarTone.warning:
            return (colors.warning, colors.warningSurface, colors.warningBorder)
        case StarTone.error:
            return (colors.error, colors.errorSurface, colors.errorBorder)
        }
    }

    static func symbol(_ tone: StarTone) -> String {
        switch tone {
        case StarTone.info:
            return "info.circle.fill"
        case StarTone.success:
            return "checkmark.circle.fill"
        case StarTone.warning:
            return "exclamationmark.triangle.fill"
        case StarTone.error:
            return "xmark.octagon.fill"
        }
    }
}

/// An empty state: centred, a small drawn picture (Android's default, `NothingWaitingPicture`; #262 review L5), a plain
/// title and an optional line of help, never louder than what it stands in for.
struct StarEmptyState: View {
    let title: String
    var detail = ""
    var friendly = false
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        VStack(spacing: StarSpace.md) {
            StarNothingWaitingPicture()
            StarText(words: title, which: StarTextRole.titleMedium, paint: colors.ink, look: look)
            if !detail.isEmpty {
                StarText(words: detail, which: StarTextRole.bodyMedium, paint: colors.textMuted, look: look)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(StarSpace.xl)
        .accessibilityElement(children: .combine)
    }
}

extension StarPrimaryButton {
    /// For a screen's own file (memberwise labels are the kit file's alone, D-341): the call to action, in the brand's
    /// amber when [amber] (Today's first waiting thing, D-349); dimmed and inert unless [ready] (Sign in, D-355).
    init(saying: String, amber: Bool, ready: Bool = true, friendly: Bool = false, onTap: @escaping () -> Void) {
        self.init(words: saying, enabled: ready, brand: amber, friendly: friendly, onTap: onTap)
    }
}

extension StarSecondaryButton {
    /// For a screen's own file (memberwise labels are the kit file's alone, D-341): the second action (Welcome's demo,
    /// a refusal's "Back to sign in", D-354).
    init(saying: String, friendly: Bool = false, onTap: @escaping () -> Void) {
        self.init(words: saying, friendly: friendly, onTap: onTap)
    }
}

extension StarQuietButton {
    /// For a screen's own file (memberwise labels are the kit file's alone, D-341): a quiet action, Back on a form page
    /// (D-354).
    init(saying: String, friendly: Bool = false, onTap: @escaping () -> Void) {
        self.init(words: saying, friendly: friendly, onTap: onTap)
    }
}

extension StarTextField {
    /// For a screen's own file (memberwise labels are the kit file's alone, D-341): a field with its label above, the
    /// text in [holding], of [kind] (More's search, D-349).
    init(labelled: String, holding: Binding<String>, kind: StarFieldKind, friendly: Bool = false) {
        self.init(fieldName: labelled, entry: holding, kind: kind, friendly: friendly)
    }

    /// A password field with Show and Hide in the screen's words (Sign in, D-355).
    init(labelled: String, holding: Binding<String>, kind: StarFieldKind, showSaying: String, hideSaying: String) {
        self.init(fieldName: labelled, entry: holding, kind: kind, showWords: showSaying, hideWords: hideSaying)
    }
}

/// One try at a time (Android's LoadProblem): a start while one runs does nothing, and the guard holds until the work,
/// awaited to its end, returns, so a second tap during a reload starts no second one (R2's N1 on #276, D-349).
@MainActor
final class StarOneTry: ObservableObject {
    @Published private(set) var running = false

    func attempt(_ work: @escaping () async -> Void) {
        guard !running else { return }
        running = true
        Task { @MainActor [weak self] in
            await work()
            self?.running = false
        }
    }
}

/// A load that failed (Android's LoadProblem): what went wrong in the screen's words, and "Try again" when trying
/// again can help. A refusal reads as information, never as an error to retry.
struct StarErrorState: View {
    let words: String
    var refusal = false
    var retryWords = ""
    var friendly = false
    /// Only when trying again can help (no network, a busy service); a screen passes nil for any other problem.
    var onRetry: (() async -> Void)? = nil
    @StateObject private var once = StarOneTry()

    /// Explicit, so a screen's file can build it; its labels are no member's name, so the memberwise labels stay the
    /// kit file's alone (D-341; Today, D-348).
    init(saying: String, asInfo: Bool = false, retryLabel: String = "", friendly: Bool = false,
         onRetry: (() async -> Void)? = nil) {
        self.words = saying
        self.refusal = asInfo
        self.retryWords = retryLabel
        self.friendly = friendly
        self.onRetry = onRetry
    }

    var body: some View {
        VStack(spacing: StarSpace.md) {
            StarNotice(words: words, tone: refusal ? StarTone.info : StarTone.error, friendly: friendly)
            if let onRetry, !refusal, !retryWords.isEmpty {
                // One try at a time, as Android's LoadProblem: a second tap while one runs does nothing.
                let guardian: StarOneTry = once
                StarSecondaryButton(words: retryWords, friendly: friendly) {
                    guardian.attempt(onRetry)
                }
            }
        }
    }
}

/// A short message that rises at the bottom and goes after 3.5 seconds, as Android's long toast; VoiceOver announces it. Shown while
/// [words] is not empty; the host clears it.
struct StarToastHost: ViewModifier {
    let words: Binding<String>
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region
    @Environment(\.starTheme) var chosenTheme

    func body(content: Content) -> some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        content.overlay(alignment: .bottom) {
            if !words.wrappedValue.isEmpty {
                StarText(words: words.wrappedValue, which: StarTextRole.bodyMedium, paint: colors.canvas, look: look)
                    .padding(.horizontal, StarSpace.lg)
                    .padding(.vertical, StarSpace.md)
                    .frame(minHeight: StarTouch.minTarget)
                    .background(colors.ink)
                    .cornerRadius(StarRadius.xl)
                    .padding(StarSpace.lg)
                    .accessibilityAddTraits(.isStaticText)
                    .task(id: words.wrappedValue) {
                        UIAccessibility.post(notification: UIAccessibility.Notification.announcement, argument: words.wrappedValue)
                        // Android's long toast, 3.5 s. A newer message cancels this wait, and then this one clears nothing.
                        do {
                            try await Task.sleep(nanoseconds: 3_500_000_000)
                            words.wrappedValue = ""
                        } catch {}
                    }
            }
        }
    }
}

/// A question with two answers ("Sign out?" Cancel / Sign out), as the system's alert: Cancel first, the action
/// marked destructive when it removes something. VoiceOver reads the title and the line of help.
struct StarConfirm: ViewModifier {
    let title: String
    var detail = ""
    let shown: Binding<Bool>
    let cancelWords: String
    let actionWords: String
    var removes = false
    let onAction: () -> Void

    func body(content: Content) -> some View {
        content.alert(title, isPresented: shown) {
            Button(cancelWords, role: .cancel) {}
            Button(actionWords, role: removes ? .destructive : nil) { onAction() }
        } message: {
            if !detail.isEmpty {
                Text(detail)
            }
        }
    }
}
