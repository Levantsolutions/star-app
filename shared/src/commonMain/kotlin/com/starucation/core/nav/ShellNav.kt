package com.starucation.core.nav

import com.starucation.core.capability.Module

/** Where the shell is. Settings and Notifications open from the top bar; modules from the bars or More. */
sealed interface Tab {
    data class Feature(val module: Module) : Tab
    data object More : Tab
    data object Settings : Tab
    /** More > Language. */
    data object Language : Tab
}

/**
 * The shell's back stack. It always starts with Today, so the system Back walks back to Today and leaves the app only
 * from there.
 *
 * - A bottom-bar tab starts again from Today: Today, then that tab.
 * - Anything else (a Today tile, a More row, the top bar) opens on top of the current screen. If that screen is
 *   already in the stack, the stack goes back to it, so More > Language > More never builds a loop.
 * - Today always clears the stack.
 *
 * Shared with iOS (step I3a, D-306): moved from the Android module unchanged but for its visibility.
 */
data class ShellNav(val stack: List<Tab>) {
    init { require(stack.firstOrNull() == TODAY) { "The stack starts with Today" } }

    val current: Tab get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun open(tab: Tab, fromBottomBar: Boolean = false): ShellNav {
        val at = stack.indexOf(tab)
        return when {
            tab == TODAY -> HOME
            tab == current -> this
            fromBottomBar -> ShellNav(listOf(TODAY, tab))
            at >= 0 -> ShellNav(stack.subList(0, at + 1))
            else -> ShellNav(stack + tab)
        }
    }

    /** One screen back; Today stays when there is nothing before it (the activity then handles Back). */
    fun back(): ShellNav = if (canGoBack) ShellNav(stack.dropLast(1)) else this

    /**
     * The stack as it may be saved. The concern screen and anything above it are never restored: after the app is
     * recreated, whoever picks up the phone later cannot see that someone was raising a concern (D-065).
     */
    fun restorable(): ShellNav {
        val concern = stack.indexOfFirst { it is Tab.Feature && it.module == Module.SAFEGUARDING_RAISE }
        return if (concern < 0) this else ShellNav(stack.subList(0, concern))
    }

    companion object {
        val TODAY: Tab = Tab.Feature(Module.TODAY)
        val HOME = ShellNav(listOf(TODAY))

        /**
         * Where the shell opens: Today, or Today then [tab] (screenshot tests open on another screen). Language sits
         * under More, as it does when reached by hand, so Back from it walks More, then Today.
         */
        fun startingAt(tab: Tab): ShellNav = if (tab == Tab.Language) HOME.open(Tab.More).open(tab) else HOME.open(tab)

        /** Rebuilds a saved stack by opening each screen in turn, so a stack read back always keeps the rules. */
        fun of(tabs: List<Tab>): ShellNav = tabs.fold(HOME) { nav, tab -> nav.open(tab) }.restorable()
    }
}
