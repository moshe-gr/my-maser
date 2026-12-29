package com.example.mymaser.gui.finance

import android.graphics.Bitmap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import com.example.mymaser.R
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.finance.PayslipDraft
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.isEdited
import com.example.mymaser.finance.isForm
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.PagePlace
import com.example.mymaser.finance.scan.PagePoint
import com.example.mymaser.finance.scan.PageSize
import com.example.mymaser.finance.scan.PageZoom
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.changed
import com.example.mymaser.finance.scan.placeOf
import com.example.mymaser.finance.scan.toBitmap
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.messageRes
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the user does with a photo or scan before it may be sent. */
internal class CoverActions(
    val onChooseKind: (PaperKind) -> Unit,
    val onCover: (page: Int, PageCover) -> Unit,
    val onUncover: (page: Int) -> Unit,
    val onSend: () -> Unit,
    val onOpenSettings: () -> Unit,
    /** Leaves them unsent, when the phone read something itself. */
    val onBackToPhone: () -> Unit
)

/** About a line of a statement that fills the screen's width. */
private val COVER_WIDTH = 14.dp

/**
 * The user goes over every page and covers what's private with a finger, before being asked whether
 * to send them. [isAiOn] is null until it's known.
 */
@Composable
internal fun CoverScreen(state: StatementImport.Covering, isAiOn: Boolean?, actions: CoverActions) {
    // Sending again after a problem is on the last page.
    var shown by rememberSaveable(state.documentHash) {
        mutableIntStateOf(if (state.problem == null) 0 else state.pages.lastIndex)
    }
    var isAsking by rememberSaveable { mutableStateOf(false) }
    // As it's now, so a finger that lifts just as the page is turned covers the page it was on.
    val index = shown.coerceAtMost(state.pages.lastIndex)
    // A cover counts once the finger lifts, so until then the page can't be turned or sent.
    var isDrawing by remember { mutableStateOf(false) }
    val page = state.pages[index]
    val pagePart: @Composable (Modifier) -> Unit = { modifier ->
        CoveredPage(
            page = page,
            covers = state.covers[index],
            description = pageName(index, state),
            onCover = { actions.onCover(index, it) },
            onDrawing = { isDrawing = it },
            modifier = modifier
        )
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        CoverControls(
            state = state,
            shown = index,
            isAiOn = isAiOn,
            isBusy = isDrawing,
            onShow = { shown = it },
            onChooseKind = actions.onChooseKind,
            onUncover = { actions.onUncover(index) },
            onSend = { isAsking = true },
            onOpenSettings = actions.onOpenSettings,
            onBackToPhone = actions.onBackToPhone,
            modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp)
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize()) {
                pagePart(Modifier.weight(1f).fillMaxHeight())
                controls(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            val half = maxHeight / 2
            Column(Modifier.fillMaxSize()) {
                pagePart(Modifier.weight(1f).fillMaxWidth())
                controls(Modifier.fillMaxWidth().heightIn(max = half))
            }
        }
    }
    if (isAsking) {
        SendDialog(
            uncovered = state.covers.count { it.isEmpty() },
            isEdited = state.before?.isEdited == true,
            onSend = {
                // A finger may have been on the page since before the dialog opened.
                if (!isDrawing) {
                    isAsking = false
                    actions.onSend()
                }
            },
            onDismiss = { isAsking = false }
        )
    }
}

@Composable
private fun pageName(shown: Int, state: StatementImport.Covering): String {
    val covers = state.covers[shown].size
    return listOf(
        stringResource(R.string.finance_scan_page, shown + 1, state.pages.size),
        pluralStringResource(R.plurals.finance_scan_covers, covers, covers)
    ).joinToString(" · ")
}

@Composable
private fun CoverControls(
    state: StatementImport.Covering,
    shown: Int,
    isAiOn: Boolean?,
    isBusy: Boolean,
    onShow: (Int) -> Unit,
    onChooseKind: (PaperKind) -> Unit,
    onUncover: () -> Unit,
    onSend: () -> Unit,
    onOpenSettings: () -> Unit,
    onBackToPhone: () -> Unit,
    modifier: Modifier
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val isLast = shown == state.pages.lastIndex
    Row(verticalAlignment = Alignment.CenterVertically) {
        Note(pageName(shown, state), Modifier.weight(1f))
        TextButton(onClick = onUncover, enabled = !isBusy && state.covers[shown].isNotEmpty()) {
            Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null)
            Text(stringResource(R.string.undo), Modifier.padding(start = 8.dp))
        }
    }
    if (state.isUnreadOnPhone) {
        val text = if (state.isPdf) {
            R.string.finance_scan_file_failed
        } else {
            R.string.finance_scan_phone_failed
        }
        Finding(Icons.Outlined.Info, stringResource(text))
    }
    val isOff = isAiOn == false
    val problem = if (isOff) AiError.Disabled else state.problem?.takeIf { it != AiError.Disabled }
    problem?.let {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(
                it.messageRes(
                    if (state.isPdf) {
                        R.string.finance_scan_pdf_failed
                    } else {
                        R.string.finance_scan_failed
                    }
                )
            ),
            isProblem = true
        )
    }
    if (state.before != null) {
        OutlinedButton(onClick = onBackToPhone, enabled = !isBusy) {
            val text = if (state.before.isForm) {
                R.string.finance_scan_fill_in
            } else {
                R.string.finance_scan_back_to_phone
            }
            Text(stringResource(text))
        }
    }
    Text(stringResource(R.string.finance_scan_kind), style = MaterialTheme.typography.titleSmall)
    // Three wouldn't fit beside each other in large text.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaperKind.entries.forEach { kind ->
            FilterChip(
                selected = kind == state.kind,
                onClick = { onChooseKind(kind) },
                label = { Text(stringResource(kind.labelRes())) }
            )
        }
    }
    SheetTitle(stringResource(R.string.finance_scan_title))
    Text(stringResource(R.string.finance_scan_text))
    // Those of a PDF are in the order it has them in.
    if (state.pages.size > 1 && !state.isPdf) Note(stringResource(R.string.finance_scan_order))
    Note(stringResource(R.string.finance_scan_asked))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
    ) {
        if (shown > 0) {
            OutlinedButton(onClick = { onShow(shown - 1) }, enabled = !isBusy) {
                Text(stringResource(R.string.finance_scan_previous))
            }
        }
        when {
            !isLast -> Button(onClick = { onShow(shown + 1) }, enabled = !isBusy) {
                Text(stringResource(R.string.finance_scan_next))
            }

            isOff -> Button(onClick = onOpenSettings) {
                Text(stringResource(R.string.open_settings))
            }

            else -> Button(onClick = onSend, enabled = isAiOn == true && !isBusy) {
                Text(stringResource(R.string.finance_continue))
            }
        }
    }
}

/**
 * Asked each time, as each statement is another decision. With [isEdited] there's also something
 * the user corrected in the phone's reading to lose.
 */
@Composable
private fun SendDialog(
    uncovered: Int,
    isEdited: Boolean,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) = MessageDialog(
    title = stringResource(R.string.finance_scan_send_title),
    text = listOfNotNull(
        stringResource(R.string.finance_scan_send_text),
        pluralStringResource(R.plurals.finance_scan_uncovered, uncovered, uncovered)
            .takeIf { uncovered > 0 },
        stringResource(R.string.finance_scan_send_edited).takeIf { isEdited }
    ).joinToString("\n\n"),
    confirm = stringResource(R.string.finance_scan_send_confirm),
    onConfirm = onSend,
    onDismiss = onDismiss
)

/** One finger covers, and two zoom and move the page. */
@Composable
private fun CoveredPage(
    page: ScanPage,
    covers: List<PageCover>,
    description: String,
    onCover: (PageCover) -> Unit,
    onDrawing: (Boolean) -> Unit,
    modifier: Modifier
) {
    // What was shown for the page before isn't this one's.
    val picture by produceState<Pair<ScanPage, ImageBitmap?>?>(null, page) {
        value = page to withContext(Dispatchers.Default) { page.toBitmap()?.asImageBitmap() }
    }
    val image = picture?.takeIf { it.first === page }?.second
    if (image == null) {
        Box(modifier, Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var zoom by remember(page) { mutableStateOf(PageZoom()) }
    var drawing by remember(page) { mutableStateOf<PageCover?>(null) }
    val onDrawn by rememberUpdatedState(onCover)
    val onDrawingNow by rememberUpdatedState(onDrawing)
    val paper = PageSize(image.width.toFloat(), image.height.toFloat())
    Spacer(
        modifier
            // Where a finger goes back instead, text at the page's edge couldn't be covered.
            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal))
            .clipToBounds()
            .semantics { contentDescription = description }
            .pointerInput(page, image) {
                awaitEachGesture {
                    val view = PageSize(size.width.toFloat(), size.height.toFloat())
                    val start = awaitFirstDown().position
                    var isZooming = false
                    var place: PagePlace? = null
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.filter { it.pressed }
                            if (fingers.size > 1) isZooming = true
                            if (isZooming) {
                                drawing = null
                                val at = event.calculateCentroid(useCurrent = false)
                                if (at != Offset.Unspecified) {
                                    val moved = event.calculatePan()
                                    zoom = zoom.changed(
                                        event.calculateZoom(),
                                        at.x,
                                        at.y,
                                        moved.x,
                                        moved.y,
                                        paper,
                                        view
                                    )
                                }
                            } else if (fingers.isNotEmpty()) {
                                val to = fingers.first().position
                                // A tap covers nothing, as it's easily one by mistake.
                                val isDrawn = drawing != null ||
                                    (to - start).getDistance() > viewConfiguration.touchSlop
                                if (isDrawn) {
                                    // The page doesn't move while it's drawn on.
                                    val on = place ?: placeOf(paper, view, zoom).also { place = it }
                                    val line = drawing ?: PageCover(
                                        listOf(on.toPage(start.x, start.y)),
                                        COVER_WIDTH.toPx() / on.width
                                    )
                                    drawing =
                                        line.copy(points = line.points + on.toPage(to.x, to.y))
                                }
                            }
                            onDrawingNow(drawing != null)
                            event.changes.forEach { it.consume() }
                        } while (fingers.isNotEmpty())
                    } finally {
                        // Also when it's cut short: what was seen covered has to be.
                        drawing?.let(onDrawn)
                        drawing = null
                        onDrawingNow(false)
                    }
                }
            }
            .drawWithCache {
                // Made again when the page is zoomed or covered, but not as the finger draws.
                val place = placeOf(paper, PageSize(size.width, size.height), zoom)
                val scale = place.width / paper.width
                val drawn = covers.map { DrawnCover(it, place) }
                onDrawBehind {
                    drawImage(
                        image,
                        dstOffset = IntOffset(place.left.roundToInt(), place.top.roundToInt()),
                        dstSize = IntSize(
                            place.width.roundToInt(),
                            (paper.height * scale).roundToInt()
                        )
                    )
                    drawn.forEach { it.drawIn(this) }
                    drawing?.let { DrawnCover(it, place).drawIn(this) }
                }
            }
    )
}

/** A cover as a line on the screen. */
private class DrawnCover(cover: PageCover, place: PagePlace) {
    private val path = Path().apply {
        cover.points.forEachIndexed { index, point ->
            val x = place.left + point.x * place.width
            val y = place.top + point.y * place.width
            if (index == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
    private val line =
        Stroke(cover.width * place.width, cap = StrokeCap.Round, join = StrokeJoin.Round)

    fun drawIn(scope: DrawScope) = scope.drawPath(path, Color.Black, style = line)
}

/** Stands for a page of a statement. */
private val samplePage by lazy {
    ScanPage(
        createBitmap(400, 560).let { bitmap ->
            bitmap.eraseColor(android.graphics.Color.LTGRAY)
            java.io.ByteArrayOutputStream()
                .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    )
}

@Composable
private fun CoverSample(
    isAiOn: Boolean = true,
    problem: AiError? = null,
    isUnreadOnPhone: Boolean = false,
    before: StatementImport? = null
) = MaserPreview {
    CoverScreen(
        StatementImport.Covering(
            pages = listOf(samplePage),
            documentHash = "",
            covers = listOf(
                listOf(PageCover(listOf(PagePoint(0.2f, 0.1f), PagePoint(0.8f, 0.1f)), 0.05f))
            ),
            problem = problem,
            isUnreadOnPhone = isUnreadOnPhone,
            before = before
        ),
        isAiOn,
        CoverActions({}, { _, _ -> }, {}, {}, {}, {})
    )
}

@ScreenPreviews
@Composable
private fun CoverPreview() = CoverSample()

@ScreenPreviews
@Composable
private fun CoverWithAiOffPreview() = CoverSample(isAiOn = false, isUnreadOnPhone = true)

@ScreenPreviews
@Composable
private fun CoverUnreadPreview() = CoverSample(isUnreadOnPhone = true)

/** Gemini was asked instead of the phone, and couldn't read it either. */
@ScreenPreviews
@Composable
private fun CoverFailedPreview() = CoverSample(
    problem = AiError.Failed,
    before = StatementImport.PayslipReview(
        StatementTable(emptyList()),
        "",
        PayslipDraft(currency = "ILS")
    )
)

@ScreenPreviews
@Composable
private fun SendDialogPreview() {
    MaserPreview { SendDialog(uncovered = 1, isEdited = true, {}, {}) }
}
