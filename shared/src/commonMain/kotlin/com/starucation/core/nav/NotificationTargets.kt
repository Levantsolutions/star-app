package com.starucation.core.nav

import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.Role

/** Where tapping a notification goes. */
sealed interface NotificationTarget {
    /** An app screen; [focus] opens one item on it where the screen supports that. */
    data class Screen(val module: Module, val focus: String?) : NotificationTarget

    /** A path on the school's own address, opened in the system browser tab. */
    data class Web(val path: String) : NotificationTarget

    /** Nothing to open: the text is all there is. */
    data object None : NotificationTarget
}

/**
 * Notification routes (contract step 1.1, PLANNED-STEPS "Notification routes"): open the screen a notification's
 * `route` names; when it is null, unknown or not this person's, show the text and offer the web.
 *
 * The screen names are the platform's (lib/mobile/app-routes.ts). The route's `id` is only a hint: the screen loads
 * through its own route, which authorizes again, so another school's or a withdrawn item reads as missing there.
 */
object NotificationTargets {
    private class Dest(val module: Module, val takesId: Boolean, val guardianOnly: Boolean = false)

    private val screens: Map<String, Dest> = mapOf(
        "fees" to Dest(Module.FEES, takesId = false),
        "inbox" to Dest(Module.MESSAGES, takesId = false),
        "form" to Dest(Module.FORMS, takesId = true, guardianOnly = true),
        "event" to Dest(Module.EVENTS, takesId = true, guardianOnly = true),
        // The platform sends an announcement's id; the app's announcements screen is a list with no single view, so the list opens.
        "announcement" to Dest(Module.ANNOUNCEMENTS, takesId = false),
        "expenses" to Dest(Module.EXPENSES, takesId = false),
    )

    /** The screen names the app knows. */
    val knownScreens: Set<String> get() = screens.keys

    /**
     * @param webAvailable false in the demo, which opens no web page.
     */
    fun target(item: NotificationItem, role: Role, engine: CapabilityEngine, webAvailable: Boolean): NotificationTarget {
        val route = item.route
        val dest = route?.let { screens[it.screen] }
        if (route != null && dest != null && opensFor(dest, role, engine)) {
            return NotificationTarget.Screen(dest.module, route.id?.takeIf { dest.takesId })
        }
        val link = item.link
        return if (webAvailable && link != null && isWebPath(link)) NotificationTarget.Web(link) else NotificationTarget.None
    }

    /** The screen is this role's to open: a guardian-only screen for a guardian, and a module this role can see. */
    private fun opensFor(dest: Dest, role: Role, engine: CapabilityEngine): Boolean =
        (!dest.guardianOnly || role == Role.GUARDIAN) && engine.isVisibleFor(role, dest.module)

    private val WEB_PATH = Regex("^/(?![/\\\\])[^\\s\\\\]{0,511}$")

    /**
     * True for a path on the school's own address: it starts with one `/`, has no second `/` or `\` after it (which a
     * browser would read as another host), no backslash anywhere and no whitespace or control character. The app joins
     * it to its own fixed origin; a link that is a full address, or any other shape, is never opened.
     */
    fun isWebPath(link: String): Boolean = WEB_PATH.matches(link) && link.none { it.isISOControl() || it.isWhitespace() }
}
