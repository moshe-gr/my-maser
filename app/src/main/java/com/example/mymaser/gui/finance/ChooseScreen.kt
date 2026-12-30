package com.example.mymaser.gui.finance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.isForm
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.PdfThumbnails
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

/** What the user does with a PDF of which not all pages can be read from pictures. */
internal class ChooseActions(
    val onChoose: (number: Int, isChosen: Boolean) -> Unit,
    val onDone: () -> Unit,
    /** Leaves it for what the phone read, or for the pages chosen before. */
    val onBack: () -> Unit
)

/** Two beside each other on a narrow phone, large enough to tell a table from text. */
private val PAGE_WIDTH = 140.dp

/** Of a sheet of paper. */
private const val PAGE_SHAPE = 1 / 1.414f

/** The user chooses which pages of a long PDF are read. Nothing is sent from here. */
@Composable
internal fun ChooseScreen(state: StatementImport.Choosing, actions: ChooseActions) {
    val thumbnails = remember(state.pdf) { PdfThumbnails(state.pdf) }
    LaunchedEffect(thumbnails) { thumbnails.keepOpen() }
    ChoosePages(state, actions) { thumbnails.draw(it)?.asImageBitmap() }
}

@Composable
private fun ChoosePages(
    state: StatementImport.Choosing,
    actions: ChooseActions,
    draw: suspend (number: Int) -> ImageBitmap?
) = Column(Modifier.fillMaxSize()) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(PAGE_WIDTH),
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { About(state, actions.onBack) }
        items((1..state.asked.pagesInAll).toList(), key = { it }) { number ->
            val isChosen = number in state.chosen
            PageChoice(
                number = number,
                isChosen = isChosen,
                isEnabled = isChosen || state.canChooseMore,
                draw = draw,
                onChange = { actions.onChoose(number, it) }
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.finance_choose_count, state.chosen.size, MAX_SCAN_PAGES),
            Modifier.weight(1f)
        )
        Button(onClick = actions.onDone, enabled = state.chosen.isNotEmpty()) {
            Text(stringResource(R.string.finance_continue))
        }
    }
}

@Composable
private fun About(state: StatementImport.Choosing, onBack: () -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    SheetTitle(stringResource(R.string.finance_choose_title))
    Text(
        stringResource(R.string.finance_choose_text, state.asked.pagesInAll, MAX_SCAN_PAGES) +
            " " + stringResource(
                if (state.isForPhone) {
                    R.string.finance_choose_for_phone
                } else {
                    R.string.finance_choose_for_gemini
                }
            )
    )
    Note(stringResource(R.string.finance_choose_missing))
    if (state.isUnreadable) {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(R.string.finance_choose_unreadable),
            isProblem = true
        )
    }
    if (state.isSuggested) {
        Finding(Icons.Outlined.CheckCircle, stringResource(R.string.finance_choose_suggested))
    }
    if (state.asked.isUnreadOnPhone) {
        Finding(Icons.Outlined.Info, stringResource(R.string.finance_choose_unread))
    }
    // Once pages were chosen, going back is to them.
    if (state.asked.pages.isEmpty()) state.asked.before?.let { BackToPhone(it, onBack) }
}

/** To what the phone read of the pages, or to a form to fill in when that's nothing. */
@Composable
internal fun BackToPhone(before: StatementImport, onBack: () -> Unit, isEnabled: Boolean = true) =
    OutlinedButton(onClick = onBack, enabled = isEnabled) {
        Text(
            stringResource(
                if (before.isForm) {
                    R.string.finance_scan_fill_in
                } else {
                    R.string.finance_scan_back_to_phone
                }
            )
        )
    }

@Composable
private fun PageChoice(
    number: Int,
    isChosen: Boolean,
    isEnabled: Boolean,
    draw: suspend (number: Int) -> ImageBitmap?,
    onChange: (Boolean) -> Unit
) {
    // Drawn as it comes on screen, and let go of once it's off it.
    val picture by produceState<ImageBitmap?>(null, number) { value = draw(number) }
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = Modifier.clip(CardDefaults.outlinedShape).toggleable(
            isChosen,
            enabled = isEnabled,
            role = Role.Checkbox,
            onValueChange = onChange
        ),
        border = if (isChosen) {
            BorderStroke(2.dp, colors.primary)
        } else {
            BorderStroke(1.dp, colors.outlineVariant)
        }
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(PAGE_SHAPE)) {
            picture?.let {
                Image(
                    it,
                    // The number below says which it is.
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = isChosen,
                onCheckedChange = null,
                enabled = isEnabled,
                modifier = Modifier.padding(12.dp)
            )
            Text(stringResource(R.string.finance_choose_page, number))
        }
    }
}

@Composable
private fun ChooseSample(change: (StatementImport.Choosing) -> StatementImport.Choosing) =
    MaserPreview {
        val asked = StatementImport.Covering(emptyList(), "", pagesInAll = 34)
        ChoosePages(
            change(StatementImport.Choosing(ByteArray(0), asked)),
            ChooseActions({ _, _ -> }, {}, {})
        ) { null }
    }

@ScreenPreviews
@Composable
private fun ChooseOfScanPreview() = ChooseSample { it }

@ScreenPreviews
@Composable
private fun ChooseOfLoanPreview() = ChooseSample {
    it.copy(
        asked = it.asked.copy(kind = PaperKind.Loan, isPdf = true, isUnreadOnPhone = true),
        chosen = setOf(1, 3),
        isSuggested = true
    )
}

@ScreenPreviews
@Composable
private fun ChooseUnreadablePreview() = ChooseSample {
    it.copy(chosen = (1..MAX_SCAN_PAGES).toSet(), isUnreadable = true)
}
