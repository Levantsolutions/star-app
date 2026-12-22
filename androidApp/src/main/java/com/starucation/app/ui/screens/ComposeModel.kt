package com.starucation.app.ui.screens

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailContact
import com.starucation.core.data.MailDirectory
import com.starucation.core.data.MailGroup
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.data.NewMail
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.model.Role
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Why "New message" is not offered for the rest of the session, or [OFFERED]. */
enum class ComposeOffer {
    OFFERED,

    /** The school's server has no list of recipients (404): new messages are written on its website. */
    ON_WEBSITE,

    /** A former pupil or guardian: reading only (the list's `readOnly`). */
    READ_ONLY,
}

/**
 * A new message being written (D-119). Held in memory only: never in saved screen state, a log, a notification or a
 * file, and gone on send, on Discard and on sign-out. [toString] prints no name, subject or text.
 */
data class NewDraft(
    val to: List<MailContact> = emptyList(),
    val groups: List<MailGroup> = emptyList(),
    val subject: String = "",
    val text: String = "",
    val files: List<ReceiptFile> = emptyList(),
    /** A picked file is still being read: Send waits for it. */
    val reading: Boolean = false,
    val tried: Boolean = false,
) {
    val mail: NewMail get() = NewMail(to, groups, subject, text)
    val noOne: Boolean get() = tried && to.isEmpty() && groups.isEmpty()
    val noSubject: Boolean get() = tried && subject.isBlank()
    val subjectTooLong: Boolean get() = subject.trim().length > MailRules.MAX_SUBJECT
    val empty: Boolean get() = tried && text.isBlank()
    val tooLong: Boolean get() = text.trim().length > MailRules.MAX_BODY
    val tooMany: Boolean get() = to.size > MailRules.MAX_RECIPIENTS || groups.size > MailRules.MAX_GROUPS

    /** Someone is chosen and the counts fit, yet the address cannot be sent (an id the contract would refuse). */
    val unusable: Boolean get() = tried && !noOne && !tooMany && !MailRules.addressed(mail)

    /** Anything written or chosen, so closing the page keeps it rather than losing it. */
    val started: Boolean get() = to.isNotEmpty() || groups.isNotEmpty() || subject.isNotBlank() || text.isNotBlank() || files.isNotEmpty()

    override fun toString() = "NewDraft(to=${to.size}, groups=${groups.size}, length=${text.length}, files=${files.size})"
}

/**
 * The new-message page. [directory] is read each time the page opens and dropped when it closes, so the school's list
 * of people is never kept beyond the page (contract: no-store). [query] filters it on the phone; it never travels.
 */
data class ComposeState(
    val open: Boolean = false,
    val directory: Load<MailDirectory> = Load.Loading,
    val query: String = "",
    val draft: NewDraft? = null,
    val sending: Boolean = false,
    val sendProblem: ApiError? = null,
    val offer: ComposeOffer = ComposeOffer.OFFERED,
) {
    override fun toString() = "ComposeState(open=$open, draft=$draft, sending=$sending, offer=$offer)"
}

/**
 * A new inbox message (NATIVE-INBOX-RECIPIENTS-1, D-119): whom to, a subject, the text and up to the contract's
 * attachments, sent once and never retried. Kept apart from [InboxModel] so each stays small. [mayStart] says whether
 * a reply is open, as only one is written at a time; [onSent] passes the school's answer back to the inbox.
 */
class ComposeModel(
    private val source: InboxData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val mayStart: () -> Boolean,
    private val onSent: (MailSent) -> Unit,
    private val onError: (ApiError) -> Unit,
    private val onStart: () -> Unit = {},
) {
    private val _state = MutableStateFlow(ComposeState())
    val state: StateFlow<ComposeState> = _state

    /** A message kept from before a sign-in again (D-131): it waits, closed, until the person opens the page. */
    fun restore(draft: NewDraft) {
        if (!_state.value.sending) _state.value = _state.value.copy(draft = draft)
    }

    /** Opens the page, with the draft kept from before if there is one, and reads the list afresh. */
    fun start() {
        val s = _state.value
        if (s.offer != ComposeOffer.OFFERED || s.sending || s.open || !mayStart()) return
        _state.value = s.copy(open = true, directory = Load.Loading, query = "", draft = s.draft ?: NewDraft(), sendProblem = null)
        onStart()
        scope.launch { load() }
    }

    /** Reads the list again, after a failure. */
    fun reload() {
        if (_state.value.open && _state.value.directory is Load.Failed) {
            _state.value = _state.value.copy(directory = Load.Loading)
            scope.launch { load() }
        }
    }

    /** What a new message may carry: the same as a reply. */
    val attachmentLimits: ReceiptLimits get() = source.attachmentLimits()

    suspend fun load() {
        if (!_state.value.open) return
        val r = guarded { source.recipients() }
        val s = _state.value
        if (!s.open) return
        _state.value = when {
            r is ApiResult.Failed && r.error == ApiError.NotFound -> ComposeState(offer = ComposeOffer.ON_WEBSITE)
            r is ApiResult.Ok && r.value.readOnly -> ComposeState(offer = ComposeOffer.READ_ONLY)
            r is ApiResult.Ok -> s.copy(directory = Load.Ready(r.value, now()))
            else -> {
                val e = (r as ApiResult.Failed).error
                onError(e)
                s.copy(directory = Load.Failed(e))
            }
        }
    }

    /** Leaves the page. What was written stays for next time; the list of people does not. */
    fun close() {
        val s = _state.value
        if (s.sending) return
        _state.value = s.copy(open = false, directory = Load.Loading, query = "", draft = s.draft?.takeIf { it.started }, sendProblem = null)
    }

    fun search(text: String) {
        _state.value = _state.value.copy(query = text)
    }

    /** Adds [c], or takes them off when already chosen. */
    fun toggle(c: MailContact) = edit { d -> d.copy(to = if (d.to.any { it.id == c.id }) d.to.filter { it.id != c.id } else d.to + c) }

    fun toggle(g: MailGroup) = edit { d -> d.copy(groups = if (d.groups.any { it.id == g.id }) d.groups.filter { it.id != g.id } else d.groups + g) }

    fun editSubject(text: String) = edit { it.copy(subject = text) }

    fun editText(text: String) = edit { it.copy(text = text) }

    fun attach(files: List<ReceiptFile>) = edit { it.copy(files = files) }

    fun readingFile(on: Boolean) {
        val s = _state.value
        val d = s.draft ?: return
        _state.value = s.copy(draft = d.copy(reading = on))
    }

    fun discard() {
        if (!_state.value.sending) _state.value = ComposeState(offer = _state.value.offer)
    }

    /**
     * Sends once, never retried. Nothing goes unless someone is chosen, the subject and text fit and no file is still
     * being read; the fields say what is missing. Any success, even one whose answer could not be read, ends the draft.
     */
    fun send() {
        val s = _state.value
        val d = s.draft ?: return
        if (s.sending || d.reading || s.directory !is Load.Ready) return
        val m = d.mail
        if (!MailRules.addressed(m) || MailRules.subject(m.subject) == null || MailRules.body(m.body) == null) {
            _state.value = s.copy(draft = d.copy(tried = true))
            return
        }
        _state.value = s.copy(draft = d.copy(tried = true), sending = true, sendProblem = null)
        scope.launch {
            when (val r = guarded { source.send(m, d.files) }) {
                is ApiResult.Ok -> {
                    _state.value = ComposeState(offer = _state.value.offer)
                    onSent(r.value)
                }
                is ApiResult.Failed -> {
                    onError(r.error)
                    _state.value = _state.value.copy(sending = false, sendProblem = r.error)
                }
            }
        }
    }

    private fun edit(change: (NewDraft) -> NewDraft) {
        val s = _state.value
        val d = s.draft ?: return
        if (!s.sending) _state.value = s.copy(draft = change(d), sendProblem = null)
    }

    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }
}

/** Who may start a new message, as the contract's route allows (D-119): the inbox roles, where the answer allows writing. */
object ComposeGates {
    private val ROLES = setOf(Role.GUARDIAN, Role.TEACHER, Role.PRINCIPAL, Role.VICE_PRINCIPAL)

    /** A pupil (401, which would end the session) and any other role (403) are never offered it. */
    fun mayCompose(role: Role?, canWrite: Boolean): Boolean = canWrite && role in ROLES

    /** At most this many people show at once; a search finds the others. */
    const val SHOWN = 50

    /** The groups and people whose label, name or role holds [query], ignoring case; everyone while it is blank. */
    fun matching(d: MailDirectory, query: String): Pair<List<MailGroup>, List<MailContact>> {
        val q = query.trim()
        if (q.isEmpty()) return d.groups to d.users
        return d.groups.filter { it.label.contains(q, ignoreCase = true) } to
            d.users.filter { it.name.contains(q, ignoreCase = true) || it.roleLabel.contains(q, ignoreCase = true) }
    }
}
