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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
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
    val onShow: (page: Int) -> Unit,
    val onLeaveOut: (page: Int, isLeftOut: Boolean) -> Unit,
    val onLeaveOutOthers: (page: Int) -> Unit,
    /** Other pages of a long PDF than these. */
    val onChooseAgain: () -> Unit,
    val onSend: () -> Unit,
    val onOpenSettings: () -> Unit,
    /** Leaves them unsent, when the phone read something itself. */
    val onBackToPhone: () -> Unit
)

/** About a line of a statement that fills the screen's width. */
private val COVER_WIDTH = 14.dp

/**
 * The user goes over every page and covers what's private with a finger, or leaves the page out,
 * before being asked whether to send them. [isAiOn] is null until it's known.
 */
@Composable
internal fun CoverScreen(state: StatementImport.Covering, isAiOn: Boolean?, actions: CoverActions) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    // As it's now, so a finger that lifts just as the page is turned covers the page it was on.
    val index = state.at
    // A cover counts once the finger lifts, so until then the page can't be turned or sent.
    var isDrawing by remember { mutableStateOf(false) }
    val page = state.pages[index]
    // Past a page counts as having looked at it, so it has to be on screen first, unless it's left out.
    var shown by remember { mutableStateOf<ScanPage?>(null) }
    val canTurn = !isDrawing && (shown === page || index in state.skipped)
    val pagePart: @Composable (Modifier) -> Unit = { modifier ->
        CoveredPage(
            page = page,
            covers = state.covers[index],
            description = pageName(state),
            isLeftOut = index in state.skipped,
            onCover = { actions.onCover(index, it) },
            onDrawing = { isDrawing = it },
            onShown = { shown = it },
            modifier = modifier
        )
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        CoverControls(
            state = state,
            isAiOn = isAiOn,
            isBusy = isDrawing,
            canTurn = canTurn,
            actions = actions,
            onContinue = { isAsking = true },
            modifier = modifier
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
            sent = state.toSend.size,
            inAll = state.pagesInAll,
            uncovered = state.toSend.count { [_, covers] -> covers.isEmpty() },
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
private fun pageName(state: StatementImport.Covering): String {
    val covers = state.covers[state.at].size
    return listOf(
        stringResource(R.string.finance_scan_page, state.numbers[state.at], state.pagesInAll),
        if (state.at in state.skipped) {
            stringResource(R.string.finance_scan_left_out)
        } else {
            pluralStringResource(R.plurals.finance_scan_covers, covers, covers)
        }
    ).joinToString(" · ")
}

/** Every page by its number, to go to it, and whether it's left out. */
@Composable
private fun PageStrip(
    state: StatementImport.Covering,
    canTurn: Boolean,
    onShow: (page: Int) -> Unit
) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    state.numbers.forEachIndexed { page, number ->
        val isLeftOut = page in state.skipped
        val icon = when {
            isLeftOut -> Icons.Outlined.VisibilityOff
            page in state.seen -> Icons.Outlined.Check
            else -> null
        }
        val name = listOfNotNull(
            stringResource(R.string.finance_scan_page, number, state.pagesInAll),
            when {
                isLeftOut -> stringResource(R.string.finance_scan_left_out)
                page in state.seen -> null
                else -> stringResource(R.string.finance_scan_not_seen)
            }
        ).joinToString(" · ")
        FilterChip(
            selected = page == state.at,
            onClick = { onShow(page) },
            // It's where the user is, not a choice of what's sent.
            modifier = Modifier.semantics { role = Role.Tab },
            enabled = canTurn,
            label = {
                Text(number.toString(), Modifier.clearAndSetSemantics { contentDescription = name })
            },
            leadingIcon = icon?.let {
                { Icon(it, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
            }
        )
    }
}

/** Leaves out the page on screen, or brings it back, or leaves out all of the others. */
@Composable
private fun LeaveOut(state: StatementImport.Covering, isBusy: Boolean, actions: CoverActions) {
    val isLeftOut = state.at in state.skipped
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { actions.onLeaveOut(state.at, !isLeftOut) },
            enabled = !isBusy
        ) {
            Icon(
                if (isLeftOut) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                contentDescription = null
            )
            Text(
                stringResource(
                    if (isLeftOut) {
                        R.string.finance_scan_bring_back
                    } else {
                        R.string.finance_scan_leave_out
                    }
                ),
                Modifier.padding(start = 8.dp)
            )
        }
        val hasOthers = state.pages.indices.any { it != state.at && it !in state.skipped }
        if (hasOthers) {
            TextButton(onClick = { actions.onLeaveOutOthers(state.at) }, enabled = !isBusy) {
                Text(stringResource(R.string.finance_scan_leave_out_others))
            }
        }
    }
    if (state.toSend.isEmpty()) {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(R.string.finance_scan_none_left),
            isProblem = true
        )
    }
}

@Composable
private fun CoverControls(
    state: StatementImport.Covering,
    isAiOn: Boolean?,
    isBusy: Boolean,
    canTurn: Boolean,
    actions: CoverActions,
    onContinue: () -> Unit,
    modifier: Modifier
) = Column(modifier) {
    AboutPages(
        state = state,
        isOff = isAiOn == false,
        isBusy = isBusy,
        canTurn = canTurn,
        actions = actions,
        modifier = Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 16.dp, end = 16.dp)
    )
    // Always in reach, however much there is to say.
    PageTurner(
        state = state,
        isAiOn = isAiOn,
        canTurn = canTurn,
        actions = actions,
        onContinue = onContinue,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun AboutPages(
    state: StatementImport.Covering,
    isOff: Boolean,
    isBusy: Boolean,
    canTurn: Boolean,
    actions: CoverActions,
    modifier: Modifier
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val isLeftOut = state.at in state.skipped
    Row(verticalAlignment = Alignment.CenterVertically) {
        Note(pageName(state), Modifier.weight(1f))
        TextButton(
            onClick = { actions.onUncover(state.at) },
            enabled = !isBusy && !isLeftOut && state.covers[state.at].isNotEmpty()
        ) {
            Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null)
            Text(stringResource(R.string.undo), Modifier.padding(start = 8.dp))
        }
    }
    if (state.pages.size > 1) {
        PageStrip(state, canTurn, actions.onShow)
        LeaveOut(state, isBusy, actions)
    }
    if (state.isUnreadOnPhone) {
        val text = if (state.isPdf) {
            R.string.finance_scan_file_failed
        } else {
            R.string.finance_scan_phone_failed
        }
        Finding(Icons.Outlined.Info, stringResource(text))
    }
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
    SheetTitle(stringResource(R.string.finance_scan_title))
    Text(stringResource(R.string.finance_scan_text))
    state.before?.let { BackToPhone(it, actions.onBackToPhone, isEnabled = !isBusy) }
    if (state.pdf != null) {
        OutlinedButton(onClick = actions.onChooseAgain, enabled = !isBusy) {
            Text(stringResource(R.string.finance_choose_again))
        }
    }
    Text(stringResource(R.string.finance_scan_kind), style = MaterialTheme.typography.titleSmall)
    // Three wouldn't fit beside each other in large text.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaperKind.entries.forEach { kind ->
            FilterChip(
                selected = kind == state.kind,
                onClick = { actions.onChooseKind(kind) },
                label = { Text(stringResource(kind.labelRes())) }
            )
        }
    }
    // Those of a PDF are in the order it has them in.
    if (state.pages.size > 1 && !state.isPdf) Note(stringResource(R.string.finance_scan_order))
    Note(stringResource(R.string.finance_scan_asked))
}

/** To the page before, and on to the next one to look at or, once there's none, to sending them. */
@Composable
private fun PageTurner(
    state: StatementImport.Covering,
    isAiOn: Boolean?,
    canTurn: Boolean,
    actions: CoverActions,
    onContinue: () -> Unit,
    modifier: Modifier
) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
    if (state.at > 0) {
        OutlinedButton(onClick = { actions.onShow(state.at - 1) }, enabled = canTurn) {
            Text(stringResource(R.string.finance_scan_previous))
        }
    }
    val next = state.nextToSee
    when {
        next != null -> Button(onClick = { actions.onShow(next) }, enabled = canTurn) {
            Text(stringResource(R.string.finance_scan_next))
        }

        isAiOn == false -> Button(onClick = actions.onOpenSettings) {
            Text(stringResource(R.string.open_settings))
        }

        else -> Button(
            onClick = onContinue,
            enabled = isAiOn == true && canTurn && state.canBeSent
        ) { Text(stringResource(R.string.finance_continue)) }
    }
}

/**
 * Asked each time, as each statement is another decision. With [isEdited] there's also something
 * the user corrected in the phone's reading to lose.
 */
@Composable
private fun SendDialog(
    sent: Int,
    inAll: Int,
    uncovered: Int,
    isEdited: Boolean,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) = MessageDialog(
    title = stringResource(R.string.finance_scan_send_title),
    text = listOfNotNull(
        pluralStringResource(R.plurals.finance_scan_some_sent, sent, sent, inAll)
            .takeIf { sent < inAll },
        stringResource(R.string.finance_scan_send_text),
        pluralStringResource(R.plurals.finance_scan_uncovered, uncovered, uncovered)
            .takeIf { uncovered > 0 },
        stringResource(R.string.finance_scan_send_edited).takeIf { isEdited }
    ).joinToString("\n\n"),
    confirm = stringResource(R.string.finance_scan_send_confirm),
    onConfirm = onSend,
    onDismiss = onDismiss
)

/** How much of a page that's left out still shows. */
private const val LEFT_OUT_ALPHA = 0.3f

/** One finger covers, and two zoom and move the page. One that's left out can only be looked at. */
@Composable
private fun CoveredPage(
    page: ScanPage,
    covers: List<PageCover>,
    description: String,
    isLeftOut: Boolean,
    onCover: (PageCover) -> Unit,
    onDrawing: (Boolean) -> Unit,
    onShown: (ScanPage) -> Unit,
    modifier: Modifier
) {
    // What was shown for the page before isn't this one's.
    val picture by produceState<Pair<ScanPage, ImageBitmap?>?>(null, page) {
        value = page to withContext(Dispatchers.Default) { page.toBitmap()?.asImageBitmap() }
    }
    val image = picture?.takeIf { it.first === page }?.second
    val onShownNow by rememberUpdatedState(onShown)
    LaunchedEffect(page, image) { if (image != null) onShownNow(page) }
    if (image == null) {
        Box(modifier, Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var zoom by remember(page) { mutableStateOf(PageZoom()) }
    var drawing by remember(page) { mutableStateOf<PageCover?>(null) }
    val onDrawn by rememberUpdatedState(onCover)
    val onDrawingNow by rememberUpdatedState(onDrawing)
    val canCover by rememberUpdatedState(!isLeftOut)
    val paper = PageSize(image.width.toFloat(), image.height.toFloat())
    Spacer(
        modifier
            // Where a finger goes back instead, text at the page's edge couldn't be covered.
            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal))
            .clipToBounds()
            .semantics { contentDescription = description }
            .alpha(if (isLeftOut) LEFT_OUT_ALPHA else 1f)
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
                            } else if (fingers.isNotEmpty() && canCover) {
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
    before: StatementImport? = null,
    pages: Int = 1,
    change: (StatementImport.Covering) -> StatementImport.Covering = { it }
) = MaserPreview {
    val cover = PageCover(listOf(PagePoint(0.2f, 0.1f), PagePoint(0.8f, 0.1f)), 0.05f)
    CoverScreen(
        change(
            StatementImport.Covering(
                pages = List(pages) { samplePage },
                documentHash = "",
                problem = problem,
                isUnreadOnPhone = isUnreadOnPhone,
                before = before
            ).covering(0, cover)
        ),
        isAiOn,
        CoverActions({}, { _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {}, {}, {})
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

/** Pages chosen out of a long PDF, of which the one on screen is left out. */
@ScreenPreviews
@Composable
private fun CoverLeavingOutPreview() = CoverSample(pages = 4) {
    it.copy(numbers = listOf(1, 3, 4, 19), pagesInAll = 34, pdf = ByteArray(0))
        .showing(1).skipping(1, isSkipped = true)
}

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
    MaserPreview { SendDialog(sent = 3, inAll = 34, uncovered = 1, isEdited = true, {}, {}) }
}
