package com.starucation.core.state

import com.starucation.core.state.ShellModel
import com.starucation.core.state.NewDraft
import com.starucation.core.capability.Module
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.stableHash
import com.starucation.core.platform.systemNowMillis

/**
 * What a person was doing when the platform asked them to sign in again (a 401, SEC-3, D-131): the screen they were
 * on and the words they were writing, so signing in again brings them back instead of losing them.
 *
 * Text only: a message being written (recipients, subject and text, never its attached files) and a Chat reply with
 * its conversation. Held in memory only, never on disk, in logs or in saved state, and given back only to the same
 * person on this phone within [WorkKeeping.LIMIT_MS]; anyone else signing in gets nothing, and the words are dropped.
 */
data class KeptWork(
    val module: Module? = null,
    val newMail: NewDraft? = null,
    val chatThreadId: String? = null,
    val chatDraft: String = "",
) {
    // Never the words, the recipients or the conversation: only what kind of work is kept.
    override fun toString() = "KeptWork(module=$module, newMail=${newMail != null}, chat=${chatDraft.length} chars)"
}

/** The kept work and whose it is, by an opaque account key, with when it was kept. */
class KeptForAccount(val owner: String, val work: KeptWork, val at: Long) {
    override fun toString() = "KeptForAccount(at=$at, work=$work)"
}

/**
 * Holds kept work between a 401 and the next sign-in (D-131), in memory only. Used on the main thread, like the
 * ViewModel that owns it, with one exception: at a cold start the saved session is opened on an IO thread, which calls
 * [signedIn] while nothing is kept yet (both slots are empty in a new process), so nothing is shared across threads.
 * A password change right after a sign-in again, before the shell has taken the work, drops it: the safer side (D-134).
 */
class KeptHolder(private val now: () -> Long = ::systemNowMillis) {
    private var kept: KeptForAccount? = null
    private var toGiveBack: Pair<String, KeptWork>? = null

    /** A 401 ended [session]: keep [work] for that same person. */
    fun keepFor(session: SchoolSession, work: KeptWork?) {
        kept = KeptForAccount(WorkKeeping.owner(session), work ?: KeptWork(), now())
        toGiveBack = null
    }

    /** [session] has signed in: its kept work waits for [take]; anyone else's is dropped. */
    fun signedIn(session: SchoolSession) {
        toGiveBack = WorkKeeping.forSession(kept, session, now())?.let { session.token to it }
        kept = null
    }

    /** The kept work for the session with [token], once: a shell made again (the lock, a language change) gets nothing. */
    fun take(token: String): KeptWork? = toGiveBack?.takeIf { it.first == token }?.second.also { toGiveBack = null }

    /** Everything kept goes. */
    fun drop() { kept = null; toGiveBack = null }

    override fun toString() = "KeptHolder(kept=${kept != null}, waiting=${toGiveBack != null})"
}

object WorkKeeping {
    /** Kept work older than this is dropped at the next sign-in. */
    const val LIMIT_MS = 15 * 60 * 1000L

    /** The same key the offline copy and checkouts use for an account: the platform, the person and the school. */
    fun owner(s: SchoolSession): String = stableHash(com.starucation.core.session.AccountScope.owner(s))

    /** The work kept for [session], or null when there is none, it is someone else's, or it is too old. */
    fun forSession(kept: KeptForAccount?, session: SchoolSession, now: Long): KeptWork? =
        kept?.takeIf { it.owner == owner(session) && now - it.at in 0..LIMIT_MS }?.work

    /** What a new message keeps: everything typed, never its files (a photo of a child never outlives its screen). */
    fun mailToKeep(d: NewDraft?): NewDraft? =
        d?.takeIf { it.started }?.copy(files = emptyList(), reading = false, tried = false)
}

/** The screen and the words being written now, for a sign-in again (D-131). Text only, never files. */
fun ShellModel.keep(): KeptWork {
    val c = chat.state.value
    return KeptWork(
        module = currentModule,
        newMail = WorkKeeping.mailToKeep(inbox.compose.state.value.draft),
        chatThreadId = c.openId?.takeIf { c.draft.isNotBlank() },
        chatDraft = c.draft.takeIf { c.openId != null }.orEmpty(),
    )
}

/** Gives back work kept for this same person (D-131). */
fun ShellModel.restore(work: KeptWork) {
    work.newMail?.let(inbox.compose::restore)
    work.chatThreadId?.let { chat.restore(it, work.chatDraft) }
}
