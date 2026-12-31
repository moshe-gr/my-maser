package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.finance.domain.Missing
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.mailbox.MAX_REQUEST_NAME
import com.example.mymaser.mailbox.MailboxProblem
import com.example.mymaser.mailbox.MuseQuestion
import java.time.LocalDate
import java.time.YearMonth

/** At most so many, or they'd push the question itself off the screen. */
private const val MAX_SUGGESTED = 6

/** How sending a question stands. */
data class AskWork(
    val isSending: Boolean = false,
    val problem: MailboxProblem? = null,
    /** It's in the mailbox, for the page to close. */
    val isSent: Boolean = false
)

private val QuestionSaver: Saver<MuseQuestion, Any> = listSaver(
    save = {
        listOf(
            it.types.map { type -> type.name },
            it.from?.toString(),
            it.to?.toString(),
            it.name,
            it.isForFile
        )
    },
    restore = { saved ->
        MuseQuestion(
            types = (saved[0] as List<*>).map { BotDocumentType.valueOf(it as String) }.toSet(),
            from = (saved[1] as String?)?.let(LocalDate::parse),
            to = (saved[2] as String?)?.let(LocalDate::parse),
            name = saved[3] as String,
            isForFile = saved[4] as Boolean
        )
    }
)

/** What to ask Muse for, all of which is shown before any of it is sent. */
@Composable
internal fun AskMuseScreen(missing: List<Missing>, work: AskWork, onSend: (MuseQuestion) -> Unit) {
    var question by rememberSaveable(stateSaver = QuestionSaver) {
        mutableStateOf(MuseQuestion(emptySet()))
    }
    val today = rememberToday()
    ScreenColumn {
        if (missing.isNotEmpty()) {
            SectionHeader(stringResource(R.string.ask_missing))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                missing.take(MAX_SUGGESTED).forEach { one ->
                    AssistChip(
                        onClick = { question = one.toQuestion() },
                        label = { Text(one.words()) }
                    )
                }
            }
        }
        SectionHeader(stringResource(R.string.ask_what))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BotDocumentType.entries.forEach { type ->
                val isChosen = type in question.types
                FilterChip(
                    selected = isChosen,
                    onClick = {
                        val types = question.types
                        question =
                            question.copy(types = if (isChosen) types - type else types + type)
                    },
                    label = { Text(stringResource(type.labelRes())) }
                )
            }
        }
        SectionHeader(stringResource(R.string.ask_days))
        DayRow(
            question.from,
            stringResource(R.string.ask_from),
            from = FIRST_DAY,
            until = question.to ?: today,
            start = today.withDayOfYear(1),
            onClear = { question = question.copy(from = null) }
        ) { question = question.copy(from = it) }
        DayRow(
            question.to,
            stringResource(R.string.ask_to),
            from = question.from ?: FIRST_DAY,
            until = today,
            start = today,
            onClear = { question = question.copy(to = null) }
        ) { question = question.copy(to = it) }
        OutlinedTextField(
            value = question.name,
            onValueChange = { question = question.copy(name = it.take(MAX_REQUEST_NAME)) },
            label = { Text(stringResource(R.string.ask_name)) },
            supportingText = { Text(stringResource(R.string.ask_name_hint)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth()
        )
        SwitchRow(
            title = stringResource(R.string.ask_file),
            subtitle = stringResource(R.string.ask_file_text),
            checked = question.isForFile,
            onCheckedChange = { question = question.copy(isForFile = it) }
        )
        if (question.types.isNotEmpty()) Seen(question)
        work.problem?.let { ProblemNote(it) }
        Button(
            onClick = { onSend(question) },
            enabled = question.canBeSent && !work.isSending,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(if (work.isSending) R.string.ask_sending else R.string.ask_send)) }
        Note(stringResource(R.string.ask_then))
    }
}

/** Nothing else goes, so this is the whole of it. */
@Composable
private fun Seen(question: MuseQuestion) =
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Note(stringResource(R.string.ask_seen))
            Text(question.words(), style = MaterialTheme.typography.bodyLarge)
        }
    }

/** All that a question says, such as "Payslips · from 1 Jan 2026 · Example Ltd". */
@Composable
internal fun MuseQuestion.words(): String = (
    BotDocumentType.entries.filter { it in types }.map { stringResource(it.labelRes()) } +
        listOfNotNull(
            from?.let { stringResource(R.string.ask_words_from, it.shortLabel()) },
            to?.let { stringResource(R.string.ask_words_to, it.shortLabel()) },
            name.trim().takeIf { it.isNotEmpty() }?.let(::isolated),
            stringResource(R.string.ask_words_file).takeIf { isForFile }
        )
    ).joinToString(" · ")

private fun Missing.toQuestion() = MuseQuestion(
    types = setOf(
        when (this) {
            is Missing.Payslips -> BotDocumentType.Payslip
            is Missing.Statements -> BotDocumentType.Statement
        }
    ),
    from = from,
    to = to,
    name = name.take(MAX_REQUEST_NAME)
)

@Composable
private fun Missing.words(): String {
    val months = listOf(from, to).map { YearMonth.from(it) }.distinct().map { it.monthYearLabel() }
    val label = when (this) {
        is Missing.Payslips -> R.string.ask_missing_payslip
        is Missing.Statements -> R.string.ask_missing_statement
    }
    return stringResource(label, "${isolated(name)} · ${months.joinToString("–")}")
}

@ScreenPreviews
@Composable
private fun AskMusePreview() {
    MaserPreview {
        AskMuseScreen(
            listOf(
                Missing.Payslips(
                    "Example Ltd",
                    LocalDate.of(2026, 10, 1),
                    LocalDate.of(2026, 11, 30)
                )
            ),
            AskWork(problem = MailboxProblem.Unreachable),
            onSend = {}
        )
    }
}
