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
    let arabic: Bool
    let friendly: Bool

    static func of(isDark: Bool, arabic: Bool, friendly: Bool) -> StarLook {
        let theme: StarThemeAccentColors = StarThemes.accents(StarThemes.defaultTheme)
        let shown = isDark ? theme.forDark() : theme
        return StarLook(colors: StarColorSet.of(isDark: isDark), accent: shown, arabic: arabic, friendly: friendly)
    }

    /// The look of the screen a component is on: dark from the colour scheme, Arabic from the locale.
    static func reading(_ scheme: ColorScheme, _ place: Locale, friendly: Bool) -> StarLook {
        of(isDark: scheme == .dark, arabic: place.identifier.hasPrefix("ar"), friendly: friendly)
    }

    func style(_ which: StarTextRole) -> StarTextStyle {
        StarType.style(which, friendly: friendly, arabic: arabic)
    }
}

/// Text in one role of the type scale, with Android's letter spacing and line height (the gap the font's own line
/// leaves to Android's line height is added between lines).
struct StarText: View {
    let words: String
    let which: StarTextRole
    let paint: Color
    let look: StarLook

    var body: some View {
        let here: StarLook = look
        let style: StarTextStyle = here.style(which)
        Text(words)
            .font(style.starFont)
            .tracking(style.letterSpacing)
            .lineSpacing(max(0, style.rowHeight - (UIFont(name: style.fontName, size: style.pointSize)?.lineHeight ?? style.pointSize)))
            .foregroundColor(paint)
            .fixedSize(horizontal: false, vertical: true)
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

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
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

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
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

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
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
}

/// A labelled text field: the label above (VoiceOver reads it as the field's name), a hairline edge, 44 pt at least.
/// Names, passwords and codes take no autocorrection or capitals. A password field is hidden until shown.
struct StarTextField: View {
    let fieldName: String
    let entry: Binding<String>
    var kind = StarFieldKind.freeText
    var friendly = false
    var showWords = ""
    var hideWords = ""
    @State var revealed = false
    @FocusState var inPlain: Bool
    @FocusState var inSecret: Bool
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
        let colors: StarColorSet = look.colors
        let accent: StarThemeAccentColors = look.accent
        let field: StarTextStyle = look.style(StarTextRole.bodyLarge)
        let secret = kind == StarFieldKind.existingPassword || kind == StarFieldKind.freshPassword
        VStack(alignment: .leading, spacing: StarSpace.xs) {
            StarText(words: fieldName, which: StarTextRole.bodySmall, paint: colors.textMuted, look: look)
                .accessibilityHidden(true)
            HStack(spacing: StarSpace.sm) {
                // Both fields stay, over each other, on the one text, and Show or Hide only changes which one is seen
                // and moves the focus across (Android keeps one field and changes how it is drawn): the text and the
                // keyboard stay. Whether iOS clears a secure field's text when it is typed in again after Hide is
                // Unverified until the simulator run.
                ZStack {
                    TextField("", text: entry)
                        .focused($inPlain)
                        .opacity(secret && !revealed ? 0 : 1)
                        .allowsHitTesting(!secret || revealed)
                        .accessibilityHidden(secret && !revealed)
                    if secret {
                        SecureField("", text: entry)
                            .focused($inSecret)
                            .opacity(revealed ? 0 : 1)
                            .allowsHitTesting(!revealed)
                            .accessibilityHidden(revealed)
                    }
                }
                .accessibilityLabel(fieldName)
                .font(field.starFont)
                .foregroundColor(colors.ink)
                .textContentType(StarTextField.contentKind(kind))
                .autocorrectionDisabled(kind != StarFieldKind.freeText)
                .textInputAutocapitalization(kind == StarFieldKind.freeText ? .sentences : .never)
                .frame(minHeight: StarTouch.minTarget)
                if secret && !showWords.isEmpty {
                    StarQuietButton(words: revealed ? hideWords : showWords, friendly: friendly) {
                        let typing = inPlain || inSecret
                        revealed.toggle()
                        inPlain = typing && revealed
                        inSecret = typing && !revealed
                    }
                }
            }
            .padding(.horizontal, StarSpace.md)
            .background(colors.surface)
            .cornerRadius(StarRadius.lg)
            // The edge marks the field being typed in, as Android's outlined field does.
            .overlay(RoundedRectangle(cornerRadius: StarRadius.lg)
                .stroke(inPlain || inSecret ? accent.brand : colors.textFaint, lineWidth: inPlain || inSecret ? 2 : 1))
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
        }
    }
}

/// A white card with the hairline edge and a soft shadow; roomier on family screens, tighter on staff screens.
struct StarCardFrame: ViewModifier {
    var friendly = false
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region

    func body(content: Content) -> some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
        let colors: StarColorSet = look.colors
        content
            .padding(.horizontal, friendly ? StarSpace.lg : 14)
            .padding(.vertical, friendly ? 14 : StarSpace.md)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(colors.surface)
            .cornerRadius(StarRadius.xxl)
            .overlay(RoundedRectangle(cornerRadius: StarRadius.xxl).stroke(colors.line, lineWidth: 1))
            .shadow(color: colors.ink.opacity(0.08), radius: 3, x: 0, y: 1)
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
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
        let colors: StarColorSet = look.colors
        let row = HStack(spacing: StarSpace.md) {
            VStack(alignment: .leading, spacing: 2) {
                if !eyebrow.isEmpty {
                    StarText(words: eyebrow, which: StarTextRole.labelSmall, paint: colors.emerald, look: look)
                }
                StarText(words: title, which: StarTextRole.titleSmall, paint: colors.ink, look: look)
                    .frame(maxWidth: .infinity, alignment: .leading)  // a message in the other direction starts at its side
                if !detail.isEmpty {
                    StarText(words: detail, which: StarTextRole.bodySmall, paint: colors.textMuted, look: look)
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
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
        let colors: StarColorSet = look.colors
        let accent: StarThemeAccentColors = look.accent
        let shade = StarNotice.shade(tone, look)
        HStack(alignment: .top, spacing: StarSpace.md) {
            Image(systemName: StarNotice.symbol(tone))
                .foregroundColor(shade.0)
                .accessibilityHidden(true)
            StarText(words: words, which: StarTextRole.bodyMedium, paint: colors.ink, look: look)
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

/// An empty state: centred, a plain title and an optional line of help, never louder than what it stands in for.
struct StarEmptyState: View {
    let title: String
    var detail = ""
    var friendly = false
    @Environment(\.colorScheme) var scheme
    @Environment(\.locale) var region

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: friendly)
        let colors: StarColorSet = look.colors
        VStack(spacing: StarSpace.md) {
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

/// A load that failed (Android's LoadProblem): what went wrong in the screen's words, and "Try again" when trying
/// again can help. A refusal reads as information, never as an error to retry.
struct StarErrorState: View {
    let words: String
    var refusal = false
    var retryWords = ""
    var friendly = false
    /// Only when trying again can help (no network, a busy service); a screen passes nil for any other problem.
    var onRetry: (() async -> Void)? = nil
    @State var trying = false

    var body: some View {
        VStack(spacing: StarSpace.md) {
            StarNotice(words: words, tone: refusal ? StarTone.info : StarTone.error, friendly: friendly)
            if let onRetry, !refusal, !retryWords.isEmpty {
                // One try at a time, as Android's LoadProblem: a second tap while one runs does nothing.
                StarSecondaryButton(words: retryWords, friendly: friendly) {
                    guard !trying else { return }
                    trying = true
                    Task { @MainActor in
                        await onRetry()
                        trying = false
                    }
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

    func body(content: Content) -> some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false)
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
