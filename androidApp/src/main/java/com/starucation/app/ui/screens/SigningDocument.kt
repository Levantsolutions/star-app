package com.starucation.app.ui.screens

import com.starucation.core.state.DocProblem
import com.starucation.core.state.SigningDoc
import com.starucation.core.state.SigningModel
import com.starucation.core.state.SigningScreenState
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.platform.SignPages
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.SignField
import com.starucation.core.data.SigningRules
import com.starucation.core.data.SigningSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val PAGE_KEY = "page-"
private const val PERCENT = 100f
private const val FIELD_FILL = 0.14f

/** The opened pages of one document. They are closed when the document goes, the envelope closes or the screens close. */
private class PagesHolder {
    var pages by mutableStateOf<SignPages?>(null)
        private set
    private var closed = false

    /** Keeps [opened] unless the document already went, in which case it is closed at once. */
    fun take(opened: SignPages?): Boolean {
        if (closed) {
            opened?.close()
            return false
        }
        pages = opened
        return true
    }

    fun close() {
        closed = true
        pages?.close()
        pages = null
    }
}

/** Opens the document's bytes for drawing while it is ready, and tells [signing] how many pages it has (or that it cannot be drawn). */
@Composable
internal fun rememberSignPages(doc: SigningDoc, opener: PageOpener, signing: SigningModel): SignPages? {
    val ready = doc as? SigningDoc.Ready
    val holder = remember(ready) { PagesHolder() }
    DisposableEffect(holder) { onDispose { holder.close() } }
    LaunchedEffect(holder) {
        val bytes = ready?.bytes ?: return@LaunchedEffect
        // Opening is short, and what it opens must be closed if the page went meanwhile, so it is not cut off halfway.
        val opened = withContext(NonCancellable) { runCatching { opener(bytes) }.getOrNull() }
        if (!holder.take(opened)) return@LaunchedEffect
        if (opened == null || opened.count < 1) {
            holder.close()
            signing.renderFailed()
        } else {
            signing.rendered(opened.count)
        }
    }
    return holder.pages
}

/**
 * Marks a page shown once it has been drawn and at least half of it (or half the screen, for a page taller than that)
 * has been on screen. Sign stays off until every page has been.
 */
@Composable
internal fun PageShownEffect(listState: LazyListState, drawn: Map<Int, Boolean>, signing: SigningModel) {
    LaunchedEffect(listState, drawn) {
        snapshotFlow { onScreen(listState.layoutInfo).filter { drawn[it] == true } }
            .collect { seen -> seen.forEach(signing::pageShown) }
    }
}

private fun onScreen(info: LazyListLayoutInfo): List<Int> {
    val top = info.viewportStartOffset
    val bottom = info.viewportEndOffset
    return info.visibleItemsInfo.mapNotNull { item ->
        val key = item.key as? String ?: return@mapNotNull null
        if (!key.startsWith(PAGE_KEY)) return@mapNotNull null
        val seen = minOf(bottom, item.offset + item.size) - maxOf(top, item.offset)
        key.removePrefix(PAGE_KEY).toIntOrNull()?.takeIf { seen > 0 && seen * 2 >= minOf(item.size, bottom - top) }
    }
}

/** The document, page by page, with the person's fields marked on it; or why it is not shown. */
internal fun LazyListScope.documentPages(
    state: SigningScreenState, session: SigningSession, pages: SignPages?, drawn: MutableMap<Int, Boolean>, signing: SigningModel,
) {
    when (val d = state.doc) {
        SigningDoc.None -> item(key = "doc") { Notice(stringResource(R.string.signing_doc_none), NoticeTone.INFO) }
        SigningDoc.Loading -> item(key = "doc") { Skeleton(2) }
        is SigningDoc.Failed -> {
            item(key = "doc") { Notice(docProblemText(d.problem), NoticeTone.ERROR) }
            if (d.problem is DocProblem.Error) item(key = "doc-again") { SecondaryButton(stringResource(R.string.signing_check_again), signing::checkAgain) }
        }
        is SigningDoc.Ready -> if (pages == null) {
            item(key = "doc") { Skeleton(2) }
        } else {
            val total = maxOf(pages.count, session.envelope.pageCount)
            if (SigningRules.open(session)) {
                item(key = "progress") {
                    val text = if (SigningRules.allShown(total, state.shown)) stringResource(R.string.signing_pages_all)
                    else stringResource(R.string.signing_pages_progress, state.shown.size, total)
                    SigningMuted(text)
                }
            }
            val own = SigningRules.toFill(session).map { it.id }.toSet()
            items(pages.count, key = { "$PAGE_KEY${it + 1}" }) { i ->
                DocumentPage(pages, i, total, session.fields.filter { it.page == i + 1 }, own, state.values.keys) { drawn[i + 1] = true }
            }
        }
    }
}

@Composable
private fun docProblemText(problem: DocProblem): String = when (problem) {
    DocProblem.Gone -> stringResource(R.string.signing_doc_gone)
    DocProblem.Missing -> stringResource(R.string.signing_gone)
    DocProblem.Unreadable -> stringResource(R.string.signing_doc_unreadable)
    is DocProblem.Error -> problemText(problem.error)
}

/**
 * One page drawn on white paper the width of the screen, with the fields on it outlined: the person's own still to
 * fill in the action colour, filled ones in green. The bitmap goes as soon as the page leaves the screen.
 */
@Composable
private fun DocumentPage(pages: SignPages, index: Int, total: Int, fields: List<SignField>, own: Set<String>, filled: Set<String>, onDrawn: () -> Unit) {
    val ratio = pages.aspect(index).takeIf { it > 0f && it.isFinite() } ?: 1f
    // A screen reader cannot read the page image, so it hears that and where to read it instead.
    val reader = stringResource(R.string.signing_page_reader)
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        Text(stringResource(R.string.signing_page_label, index + 1, total), style = MaterialTheme.typography.labelLarge, color = StarColors.textMuted)
        BoxWithConstraints(
            Modifier.fillMaxWidth().aspectRatio(1f / ratio).border(1.dp, StarColors.line).clearAndSetSemantics { contentDescription = reader },
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            val widthPx = constraints.maxWidth
            var bitmap by remember(pages, index, widthPx) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(pages, index, widthPx) { bitmap = pages.render(index, widthPx) }
            // The bitmap this effect was keyed on is the one recycled, never the one now being drawn.
            val shown = bitmap
            DisposableEffect(shown) { onDispose { shown?.recycle() } }
            if (shown == null) {
                Box(Modifier.fillMaxSize().background(StarColors.surfaceMuted))
            } else {
                Image(shown.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                LaunchedEffect(shown) { onDrawn() }
            }
            fields.forEach { f ->
                val colour = when {
                    f.answered || f.id in filled -> StarLightColors.emerald
                    f.id in own -> StarLightColors.action
                    else -> null
                }
                if (colour != null) FieldMark(f, maxWidth, maxHeight, colour)
            }
        }
    }
}

@Composable
private fun FieldMark(f: SignField, width: Dp, height: Dp, colour: Color) {
    val x = f.x.toFloat().coerceIn(0f, PERCENT) / PERCENT
    val y = f.y.toFloat().coerceIn(0f, PERCENT) / PERCENT
    val w = f.width.toFloat().coerceIn(0f, PERCENT - x * PERCENT) / PERCENT
    val h = f.height.toFloat().coerceIn(0f, PERCENT - y * PERCENT) / PERCENT
    Box(
        Modifier.absoluteOffset(width * x, height * y).size(width * w, height * h)
            .border(2.dp, colour).background(colour.copy(alpha = FIELD_FILL)),
    )
}
