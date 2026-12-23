package com.starucation.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/*
 * TalkBack's path as Compose gives it to TalkBack itself (its traversal links, read through the view's accessibility
 * node provider with an accessibility service switched on), shared by TalkBackOrderTest (D-169),
 * ChatTalkBackOrderTest (D-191), RealScreensTalkBackOrderTest (D-192) and WindowTitleFocusTest (D-195).
 */

/** One stop on TalkBack's path: where it is, whether it is a heading or can take focus, what it reads, and whether any
 * of it is on screen (a node clipped away entirely has empty bounds). */
internal class Spoken(
    val id: Int, val bounds: Rect, val heading: Boolean, val focusable: Boolean, val words: String, val onScreen: Boolean,
    /** It offers to close what it is in (a sheet's handle, D-182). */
    val closes: Boolean = false,
)

/**
 * The path, the headings off it ("next heading" cannot land on them), and the stops the path links to that are not in
 * the screen's tree: Compose UI 1.8.1 still links a list's item it has put aside for reuse (deactivated, not placed,
 * D-191). They are followed, not read as the page's, and kept here so a test can check them.
 */
internal class TalkBackPath(val order: List<Spoken>, val headingsOffTheWay: List<String>, val offTree: List<Spoken>)

/** A screen reader is on: Compose then works out TalkBack's order (it skips the work otherwise). */
internal fun talkBackOn() {
    val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
    shadowOf(manager).setEnabled(true)
    shadowOf(manager).setTouchExplorationEnabled(true)
    shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
}

/** TalkBack's path in the window [window] shows, whose semantics root is the [root]th of the test's roots. */
internal fun <T> T.talkBackPath(window: View, root: Int = 0): TalkBackPath where T : ComposeTestRule, T : SemanticsNodeInteractionsProvider {
    // Compose refreshes what it tells TalkBack about the tree on a timer (every 100 ms); on a phone time moves, here it is
    // let move, or the links can still name nodes a scroll or a change has since removed (D-191).
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MS))
    waitForIdle()
    fun find(v: View): View? = if (v.javaClass.simpleName == "AndroidComposeView") v
    else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
    val view = checkNotNull(find(window))
    val provider = checkNotNull(view.accessibilityNodeProvider)
    val ids = mutableListOf<Int>()
    val nodes = mutableMapOf<Int, SemanticsNode>()
    fun walk(n: SemanticsNode) { ids += n.id; nodes[n.id] = n; n.children.forEach(::walk) }
    walk(onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()[root])
    val merged = mutableMapOf<Int, SemanticsNode>()
    fun walkMerged(n: SemanticsNode) { merged[n.id] = n; n.children.forEach(::walkMerged) }
    walkMerged(onAllNodes(isRoot()).fetchSemanticsNodes()[root])
    val result = mutableListOf<Spoken>()
    val offTreeStops = mutableListOf<Spoken>()
    var offTheWay: List<String> = emptyList()
    runOnIdle {
        val next = mutableMapOf<Int, Int>()
        val infos = mutableMapOf<Int, AccessibilityNodeInfo>()
        for (id in ids) {
            val info = provider.createAccessibilityNodeInfo(id) ?: continue
            provider.addExtraDataToAccessibilityNodeInfo(id, info, BEFORE, null)
            infos[id] = info
            info.extras.getInt(BEFORE, -1).takeIf { it != -1 }?.let { next[id] = it }
        }
        // A link to a node outside the tree: read it too, so the chain can be followed through it.
        val (outside, reachable) = followOutside(provider, infos, next)
        val firsts = if (next.isEmpty()) loneStop(infos) else next.keys - next.values.toSet()
        check(firsts.size == 1) { "TalkBack's order is not one chain: starts at $firsts" }
        val chain = generateSequence(firsts.single()) { next[it] }.toSet()
        // A heading off the chain (marked on a wrapper that cannot take focus) is skipped by "next heading".
        offTheWay = infos.filter { (id, i) -> i.isHeading && id !in chain && nodes[id]?.boundsInRoot?.isEmpty != true }
            .map { (id, i) -> "\"${spokenWords(merged[id] ?: nodes[id])}\" at ${Rect().also(i::getBoundsInScreen).toShortString()}" }
        var cur: Int? = firsts.single()
        val seen = mutableSetOf<Int>()
        while (cur != null && seen.add(cur)) {
            val info = infos.getValue(cur)
            val r = Rect().also(info::getBoundsInScreen)
            val words = spokenWords(merged[cur])
            val onScreen = nodes[cur]?.boundsInRoot?.isEmpty != true
            val closes = info.actionList.any { it.id == AccessibilityNodeInfo.ACTION_DISMISS }
            val stop = Spoken(cur, r, info.isHeading, info.isScreenReaderFocusable || info.isFocusable || info.isClickable, words.trim(), onScreen, closes)
            if (cur in outside) {
                // Not in the tree: its words are only what the node itself says.
                val said = listOfNotNull(info.text, info.contentDescription).joinToString(" ").trim()
                // Listed among its parent's children, TalkBack's walk of the tree would reach it: mark it so a test fails.
                offTreeStops += Spoken(cur, r, info.isHeading, stop.focusable, if (cur in reachable) "$said [reachable through the tree]".trim() else said, false)
            } else {
                result += stop
            }
            cur = next[cur]
        }
    }
    // The child-list reading works: a stop of the page whose parent is in the tree is found among its parent's children.
    runOnIdle {
        val inTree = result.firstOrNull { st -> nodes[st.id]?.parent?.let { it.id in nodes && it.id != nodes.keys.first() } == true }
        if (inTree != null) {
            val info = checkNotNull(provider.createAccessibilityNodeInfo(inTree.id))
            check(listedByItsParent(provider, info, inTree.id)) { "the parent's child list could not be read for \"${inTree.words}\"" }
        }
    }
    return TalkBackPath(result, offTheWay, offTreeStops)
}

/**
 * Compose links stops only when there are two or more: a page that shows one stop (a tall document page side-on) has no
 * links, and that stop is the whole chain (D-200). Only when exactly one node could be it.
 */
private fun loneStop(infos: Map<Int, AccessibilityNodeInfo>): Set<Int> {
    val alone = infos.filter { (_, i) ->
        i.isVisibleToUser && (i.isFocusable || i.isScreenReaderFocusable || !i.text.isNullOrBlank() || !i.contentDescription.isNullOrBlank())
    }.keys
    check(alone.size == 1) { "TalkBack's order has no links and ${alone.size} stops could start it" }
    return alone
}

/**
 * Reads the nodes the order links to that are not in the tree yet ([infos] has only the tree's), adding them and their
 * own links to [infos] and [next]. Returns their ids, and those of them their parent lists as a child (D-194).
 */
private fun followOutside(
    provider: android.view.accessibility.AccessibilityNodeProvider, infos: MutableMap<Int, AccessibilityNodeInfo>, next: MutableMap<Int, Int>,
): Pair<Set<Int>, Set<Int>> {
    val outside = mutableSetOf<Int>()
    val reachable = mutableSetOf<Int>()
    val tried = mutableSetOf<Int>()
    var pending = next.values.filter { it !in infos }.toSet()
    while (pending.isNotEmpty()) {
        for (id in pending) {
            tried += id
            val info = provider.createAccessibilityNodeInfo(id) ?: continue
            provider.addExtraDataToAccessibilityNodeInfo(id, info, BEFORE, null)
            infos[id] = info
            outside += id
            if (listedByItsParent(provider, info, id)) reachable += id
            info.extras.getInt(BEFORE, -1).takeIf { it != -1 }?.let { next[id] = it }
        }
        pending = next.values.filter { it !in infos && it !in tried }.toSet()
    }
    return outside to reachable
}

/**
 * Whether the accessibility node [id] is among the children its parent lists, the tree TalkBack walks to find its
 * stops (D-194). A list's item put aside for reuse is not, though the order's links can still name it (D-191). Read
 * through AccessibilityNodeInfo's hidden child id list, as the platform keeps it; a failure to read it fails the test.
 */
private fun listedByItsParent(provider: android.view.accessibility.AccessibilityNodeProvider, info: AccessibilityNodeInfo, id: Int): Boolean {
    val parentId = ((AccessibilityNodeInfo::class.java.getMethod("getParentNodeId").invoke(info) as Long) shr VIRTUAL_ID_SHIFT).toInt()
    val parent = provider.createAccessibilityNodeInfo(parentId) ?: return false
    val ids = AccessibilityNodeInfo::class.java.getMethod("getChildNodeIds").invoke(parent) ?: return false
    val size = ids.javaClass.getMethod("size").invoke(ids) as Int
    val get = ids.javaClass.getMethod("get", Int::class.java)
    return (0 until size).any { ((get.invoke(ids, it) as Long) shr VIRTUAL_ID_SHIFT).toInt() == id }
}

/**
 * What every page must hold, the rail left aside: no silent stop, nothing read that is not on screen (a list's item laid
 * out past its end, under a bar, D-181), and the page's order: top to bottom, and within one row in the reading
 * direction (right to left in Arabic).
 */
internal fun orderProblems(where: String, order: List<Spoken>, rtl: Boolean): List<String> {
    val problems = mutableListOf<String>()
    // A control with no name is such a stop too, so this also checks every control further down a list is named.
    order.filter { it.words.isBlank() }.forEach { problems += "$where: a stop with nothing to say at ${it.bounds.toShortString()}" }
    // A stop clipped away entirely would be read where it cannot be seen, and Compose sorts it as if at the top (D-181).
    order.filter { !it.onScreen }.forEach { problems += "$where: \"${it.words}\" is read but not on screen (${it.bounds.toShortString()})" }
    order.zipWithNext().forEach { (a, b) ->
        // One row: each one's middle lies within the other's height (not a list item mostly under the bottom bar).
        val sameRow = b.bounds.centerY() in a.bounds.top..a.bounds.bottom && a.bounds.centerY() in b.bounds.top..b.bounds.bottom
        val forward = if (sameRow) (if (rtl) b.bounds.right <= a.bounds.right else b.bounds.left >= a.bounds.left) else b.bounds.top >= a.bounds.top
        if (!forward) problems += "$where: \"${b.words}\" ${b.bounds.toShortString()} is read after \"${a.words}\" ${a.bounds.toShortString()}"
    }
    return problems
}

/** The words TalkBack reads for a node: its own and those merged into it (an icon's description inside a button). */
internal fun spokenWords(n: SemanticsNode?): String {
    val c = n?.config ?: return ""
    return listOfNotNull(
        c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
        c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
        c.getOrNull(SemanticsProperties.EditableText)?.text,
        c.getOrNull(SemanticsProperties.StateDescription),
    ).joinToString(" ").trim()
}

private const val SETTLE_MS = 500L

/** A node id packs the virtual id in its high 32 bits. */
private const val VIRTUAL_ID_SHIFT = 32
private const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"
