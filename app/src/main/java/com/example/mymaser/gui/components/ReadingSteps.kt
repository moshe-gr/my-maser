package com.example.mymaser.gui.components

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatPercent
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import kotlinx.coroutines.delay

/** Most files are read sooner, and steps that only flash by would be a nuisance. */
private const val LIST_AFTER_MILLIS = 500L

/** By then a step may seem to be stuck. */
private const val SLOW_AFTER_MILLIS = 15_000L

/** What's being read, how far it is, and whether anything of it left the phone. */
@Composable
internal fun ReadingSteps(
    progress: ReadingProgress,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPreview = LocalInspectionMode.current
    var isListed by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(LIST_AFTER_MILLIS)
        isListed = true
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val title = progress.title()
        val now = progress.current.now(progress)
        SheetTitle(
            title,
            // Always there, so a screen reader hears each new step, but not each percent.
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = "$title. $now"
            }
        )
        progress.place()?.let { Note(it) }
        AnimatedVisibility(isListed, enter = MaserMotion.expand, exit = MaserMotion.collapse) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                progress.steps.forEach { Step(it, progress) }
            }
        }
        Sent(progress)
        OutlinedButton(onClick = onStop, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.reading_stop))
        }
    }
}

/** The same on one line, for a file that's checked before it's attached to a question. */
@Composable
internal fun ReadingLine(
    progress: ReadingProgress,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPreview = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(LIST_AFTER_MILLIS)
        isShown = true
    }
    if (!isShown) return
    val name = progress.name?.let(::isolated) ?: stringResource(R.string.reading_unnamed)
    val isChecking = progress.current == ReadingStep.CheckPictures
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(
                    if (isChecking) R.string.reading_line_check else R.string.reading_line_open,
                    name
                ),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium
            )
            StepBar(progress)
            if (progress.files > 1) {
                Note(stringResource(R.string.reading_file, progress.file, progress.files))
            }
            SlowNote(progress)
        }
        TextButton(onClick = onStop) { Text(stringResource(R.string.reading_stop)) }
    }
}

@Composable
private fun ReadingProgress.title(): String = when {
    isNote -> stringResource(R.string.reading_note)
    documents == 0 -> stringResource(R.string.reading_text)
    else -> pluralStringResource(R.plurals.reading_title, documents, documents)
}

/** Its name, and which it is of the files that are read one after the other. */
@Composable
private fun ReadingProgress.place(): String? {
    val shownName = name?.let(::isolated)
    val turn = if (files > 1) stringResource(R.string.reading_file, file, files) else null
    return when {
        shownName == null -> turn
        turn == null -> shownName
        else -> stringResource(R.string.reading_place, shownName, turn)
    }
}

@Composable
private fun Step(step: ReadingStep, progress: ReadingProgress) {
    val colors = MaterialTheme.colorScheme
    val isCurrent = step == progress.current
    Row(
        // Heard as one, so it's clear which step is up next.
        modifier = Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.padding(top = 2.dp).size(20.dp), contentAlignment = Alignment.Center) {
            when {
                isCurrent -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)

                progress.isDone(step) ->
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = colors.primary)

                else -> Icon(
                    Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = stringResource(R.string.reading_next),
                    tint = colors.outline
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (progress.isDone(step)) step.done(progress) else step.now(progress),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isCurrent) FontWeight.SemiBold else null,
                color = if (isCurrent) colors.onSurface else colors.onSurfaceVariant
            )
            if (isCurrent) {
                StepBar(progress)
                SlowNote(progress)
            }
        }
    }
}

/** Only as full as what was counted. Nobody knows how far Gemini is, so there it only moves. */
@Composable
private fun StepBar(progress: ReadingProgress) {
    val percent = progress.percent
    when {
        percent != null -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TargetBar(
                percent / 100.0,
                Modifier.weight(1f),
                color = MaterialTheme.colorScheme.primary
            )
            Text(formatPercent(percent / 100.0), style = MaterialTheme.typography.labelLarge)
        }

        progress.current in LONG_STEPS -> LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

private val LONG_STEPS =
    setOf(ReadingStep.CheckPictures, ReadingStep.ReadPages, ReadingStep.Gemini)

@Composable
private fun SlowNote(progress: ReadingProgress) {
    val step = progress.current
    // The next file starts its own time, also in the same step.
    var isSlow by remember(step, progress.file) { mutableStateOf(false) }
    LaunchedEffect(step, progress.file) {
        delay(SLOW_AFTER_MILLIS)
        isSlow = true
    }
    AnimatedVisibility(isSlow, enter = MaserMotion.expand, exit = MaserMotion.collapse) {
        Note(
            stringResource(
                if (step == ReadingStep.Gemini) {
                    R.string.reading_slow_gemini
                } else {
                    R.string.reading_slow
                }
            )
        )
    }
}

@Composable
private fun Sent(progress: ReadingProgress) = when (progress.sent) {
    SentToGemini.Nothing ->
        SentLine(Icons.Outlined.Lock, stringResource(R.string.reading_nothing_sent))

    SentToGemini.CoveredPages ->
        SentLine(Icons.Outlined.CloudUpload, stringResource(R.string.reading_sent_pages))

    SentToGemini.Documents -> SentLine(
        Icons.Outlined.CloudUpload,
        pluralStringResource(R.plurals.reading_sent_documents, progress.documents)
    )

    SentToGemini.Text ->
        SentLine(Icons.Outlined.CloudUpload, stringResource(R.string.reading_sent_text))
}

@Composable
private fun SentLine(icon: ImageVector, text: String) = Row(
    // Heard when it changes, as that's when something left the phone.
    modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    Icon(
        icon,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

/** What a step is called while it's done, and before. */
@Composable
private fun ReadingStep.now(progress: ReadingProgress): String {
    val isInParts = this == progress.current && progress.parts > 1
    return when (this) {
        ReadingStep.Open -> plural(R.plurals.reading_step_open, progress)

        ReadingStep.CheckPictures -> if (isInParts) {
            part(R.string.reading_step_check_part, progress)
        } else {
            stringResource(R.string.reading_step_check)
        }

        ReadingStep.ReadPages -> if (isInParts) {
            part(R.string.reading_step_page, progress)
        } else {
            stringResource(R.string.reading_step_pages)
        }

        ReadingStep.DrawPages -> stringResource(R.string.reading_step_draw)

        ReadingStep.PreparePages -> stringResource(R.string.reading_step_prepare)

        ReadingStep.Gemini -> stringResource(R.string.reading_step_gemini)

        ReadingStep.CheckAnswer -> stringResource(R.string.reading_step_answer)

        ReadingStep.FindDetails -> stringResource(R.string.reading_step_find)

        ReadingStep.Compare -> stringResource(R.string.reading_step_compare)
    }
}

@Composable
private fun ReadingStep.done(progress: ReadingProgress): String = when (this) {
    ReadingStep.Open -> plural(R.plurals.reading_step_open_done, progress)

    ReadingStep.CheckPictures -> stringResource(R.string.reading_step_check_done)

    ReadingStep.ReadPages -> stringResource(R.string.reading_step_pages_done)

    ReadingStep.PreparePages -> stringResource(R.string.reading_step_prepare_done)

    ReadingStep.Gemini -> stringResource(R.string.reading_step_gemini_done)

    ReadingStep.CheckAnswer -> stringResource(R.string.reading_step_answer_done)

    ReadingStep.FindDetails -> stringResource(R.string.reading_step_find_done)

    // Nothing comes after these.
    ReadingStep.DrawPages, ReadingStep.Compare -> now(progress)
}

@Composable
private fun plural(@PluralsRes id: Int, progress: ReadingProgress) =
    pluralStringResource(id, progress.documents)

@Composable
private fun part(@StringRes id: Int, progress: ReadingProgress) =
    stringResource(id, progress.part, progress.parts)

@ScreenPreviews
@Composable
private fun ReadingOnPhonePreview() {
    MaserPreview {
        ReadingSteps(
            ReadingProgress(
                listOf(
                    ReadingStep.Open,
                    ReadingStep.ReadPages,
                    ReadingStep.FindDetails,
                    ReadingStep.Compare
                ),
                current = ReadingStep.ReadPages,
                name = "loan-schedule.pdf",
                files = 2,
                part = 2,
                parts = 3,
                percent = 58
            ),
            onStop = {},
            modifier = Modifier.padding(16.dp)
        )
    }
}

@ScreenPreviews
@Composable
private fun ReadingWithGeminiPreview() {
    MaserPreview {
        ReadingSteps(
            ReadingProgress(
                listOf(ReadingStep.Open, ReadingStep.CheckPictures, ReadingStep.Compare),
                documents = 3
            ).sending(SentToGemini.Documents),
            onStop = {},
            modifier = Modifier.padding(16.dp)
        )
    }
}

@ScreenPreviews
@Composable
private fun CheckingLinePreview() {
    MaserPreview {
        ReadingLine(
            ReadingProgress(
                listOf(ReadingStep.Open, ReadingStep.CheckPictures),
                current = ReadingStep.CheckPictures,
                name = "receipt.jpg",
                files = 2,
                percent = 40
            ),
            onStop = {},
            modifier = Modifier.padding(16.dp)
        )
    }
}
