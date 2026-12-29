package com.example.mymaser.gui.components

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.text.BidiFormatter
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mymaser.R
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.core.timeZoneFlow
import com.example.mymaser.core.todayFlow
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.history.History
import com.example.mymaser.history.isTaxCreditDonation
import com.example.mymaser.history.isTaxOnlyDonation
import java.text.DateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first

val ContentMaxWidth = 600.dp

/**
 * Opens fully, but a swipe down from the top first settles at half height, so scrolling back up
 * past the top doesn't close the sheet by accident.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSheetState(): SheetState {
    val state = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    LaunchedEffect(state) {
        val opening = snapshotFlow { state.targetValue }.first { it != SheetValue.Hidden }
        if (opening == SheetValue.PartiallyExpanded) state.expand()
    }
    return state
}

/** Text enlarged past this doesn't leave room for a name and an amount side by side. */
private const val LARGE_TEXT_SCALE = 1.3f

/** Whether the user enlarged text so much that things side by side should be stacked. */
@Composable
fun isLargeText(): Boolean = LocalDensity.current.fontScale > LARGE_TEXT_SCALE

/**
 * Today's date. It moves on at midnight and with the time zone, and is checked again whenever the
 * app is come back to.
 */
@Composable
fun rememberToday(): LocalDate {
    val context = LocalContext.current
    val days = remember(context) { todayFlow(context.applicationContext.timeZoneFlow()) }
    val today by days.collectAsStateWithLifecycle(remember { LocalDate.now() })
    return today
}

@Composable
fun ScreenColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

/**
 * Shows [content] while [value] is non-null, expanding in and collapsing out. The last value is
 * kept so the content can still draw while it animates away.
 */
@Composable
fun <T : Any> AnimatedPresence(value: T?, content: @Composable (T) -> Unit) {
    var held by remember { mutableStateOf(value) }
    if (value != null) held = value
    AnimatedVisibility(
        visible = value != null,
        enter = MaserMotion.expand,
        exit = MaserMotion.collapse
    ) {
        held?.let { content(it) }
    }
}

@Composable
fun surfaceCardColors(): CardColors =
    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)

@Composable
fun EmptyState(
    icon: ImageVector,
    message: String,
    modifier: Modifier = Modifier,
    action: @Composable (() -> Unit)? = null
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        IconBadge(icon, size = 80.dp)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        action?.invoke()
    }
}

/** What to tell the user about an AI error; [failed] says what couldn't be done. */
@StringRes
fun AiError.messageRes(@StringRes failed: Int): Int = when (this) {
    AiError.Disabled -> R.string.import_error_disabled
    AiError.NotConfigured -> R.string.import_error_not_configured
    AiError.QuotaExceeded -> R.string.import_error_quota
    AiError.Network -> R.string.import_error_network
    AiError.Busy -> R.string.ai_error_busy
    AiError.Unavailable -> R.string.ai_error_unavailable
    AiError.Failed -> failed
}

/** The round income or donation icon that leads entry rows and cards. */
@Composable
fun EntryTypeBadge(isDonation: Boolean, size: Dp = 40.dp) {
    val colors = MaterialTheme.maserColors
    IconBadge(
        icon = with(Icons.Filled) { if (isDonation) VolunteerActivism else AccountBalanceWallet },
        contentDescription = stringResource(if (isDonation) R.string.donation else R.string.income),
        containerColor = if (isDonation) colors.donationContainer else colors.incomeContainer,
        contentColor = if (isDonation) colors.donation else colors.income,
        size = size
    )
}

/** The tags an entry carries, if any: still to be taken care of, tax-only and tax credit. */
@Composable
fun EntryTags(history: History, modifier: Modifier = Modifier) {
    if (!history.followUp && !history.isTaxOnlyDonation && !history.isTaxCreditDonation) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (history.followUp) {
            SmallTag(
                stringResource(R.string.follow_up_tag),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        }
        if (history.isTaxOnlyDonation) SmallTag(stringResource(R.string.tax_only_tag))
        if (history.isTaxCreditDonation) SmallTag(stringResource(R.string.tax_credit_tag))
    }
}

/** A small rounded label, for an entry's kind or a state such as "Connected". */
@Composable
fun SmallTag(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.extraSmall
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/**
 * Keeps a name, number or note in another direction from reordering the line around it. Each line
 * on its own, as the marks only reach to a line's end.
 */
internal fun isolated(text: String): String {
    val formatter = BidiFormatter.getInstance()
    return text.trim().lines().joinToString("\n", transform = formatter::unicodeWrap)
}

/** Small secondary text, for hints and caveats under a section. */
@Composable
fun Note(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.bodySmall, color = color)
}

/** A horizontally scrolling row of chips; [contentPadding] scrolls with the chips. */
@Composable
fun ChipRow(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 0.dp,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

/**
 * [wraps] is for a value of any length, such as a name; an amount stays in one line. TalkBack reads
 * it by itself, unless it's [inButton], which is read with all that's in it.
 */
@Composable
fun LabelValueRow(
    label: String,
    value: String,
    valueStyle: TextStyle,
    valueColor: Color = Color.Unspecified,
    wraps: Boolean = false,
    inButton: Boolean = false
) {
    val modifier = Modifier.fillMaxWidth()
        .then(if (inButton) Modifier else Modifier.semantics(mergeDescendants = true) {})
    if (isLargeText()) {
        Column(modifier) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(text = value, style = valueStyle, color = valueColor)
        }
        return
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Weighted, so the value is measured first and a long label wraps instead of squeezing it.
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 16.dp)
        )
        if (wraps) {
            Text(
                text = value,
                style = valueStyle,
                color = valueColor,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(2f, fill = false)
            )
        } else {
            Text(text = value, style = valueStyle, color = valueColor, softWrap = false)
        }
    }
}

@Composable
fun rememberDateTimeFormat(): DateFormat =
    remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

@Composable
fun rememberTimeFormat(): DateFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

@Composable
fun rememberDateFormat(): DateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }

/** "November 2026", in the stand-alone month form some languages need. */
fun YearMonth.monthYearLabel(): String =
    format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.getDefault()))
