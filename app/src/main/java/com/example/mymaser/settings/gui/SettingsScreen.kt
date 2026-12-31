package com.example.mymaser.settings.gui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Percent
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mymaser.R
import com.example.mymaser.core.formatAmountInput
import com.example.mymaser.core.sanitizeAmountInput
import com.example.mymaser.core.toExact
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.screens.topBarColors
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.preferences.PRESET_MASER_PERCENTAGES
import com.example.mymaser.preferences.ThemeMode
import com.example.mymaser.preferences.formatPercentage
import com.example.mymaser.preferences.isValidMaserPercentage
import com.example.mymaser.settings.MailboxViewModel
import com.example.mymaser.settings.SettingsViewModel

private const val LANGUAGE_SYSTEM = ""
private const val LANGUAGE_ENGLISH = "en"
private const val LANGUAGE_HEBREW = "he-IL"
private const val CUSTOM_PERCENTAGE = -1f

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    mailboxViewModel: MailboxViewModel,
    onBack: () -> Unit
) {
    val loaded by viewModel.state.collectAsStateWithLifecycle()
    val state = loaded ?: return
    val rateStatus by viewModel.rateStatus.collectAsStateWithLifecycle()
    val gmailProgress by viewModel.gmailProgress.collectAsStateWithLifecycle()
    val mailboxStatus by mailboxViewModel.status.collectAsStateWithLifecycle()
    val mailboxWork by mailboxViewModel.work.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                },
                colors = topBarColors(),
                scrollBehavior = scrollBehavior
            )
        }
    ) { paddingValues ->
        ScreenColumn(
            modifier = Modifier
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .imePadding()
        ) {
            SettingsSection(
                stringResource(R.string.settings_maser_percentage),
                Icons.Outlined.Percent
            ) {
                MaserPercentageSetting(
                    percentage = state.maserPercentage,
                    onChange = viewModel::setMaserPercentage
                )
            }

            SettingsSection(stringResource(R.string.settings_currency), Icons.Outlined.Payments) {
                DisplayCurrencySetting(
                    selected = LocalDisplayCurrency.current,
                    status = rateStatus,
                    onConfirm = viewModel::setDisplayCurrency,
                    onRetry = viewModel::retryRates
                )
            }

            SettingsSection(stringResource(R.string.settings_ai), Icons.Outlined.AutoAwesome) {
                AiSetting(
                    enabled = state.aiEnabled,
                    basis = state.maserBasis,
                    onEnabledChange = viewModel::setAiEnabled,
                    onBasisChange = viewModel::setMaserBasis
                )
                if (state.hasLearned) {
                    SettingsDivider()
                    LearnedSetting(onForget = viewModel::forgetLearned)
                }
                SettingsDivider()
                PdfPasswordSetting(
                    saved = state.hasPdfPassword,
                    onSave = viewModel::savePdfPassword,
                    onRemove = viewModel::removePdfPassword
                )
                SettingsDivider()
                GmailSetting(
                    settings = state.gmail,
                    progress = gmailProgress,
                    aiEnabled = state.aiEnabled,
                    onConnected = viewModel::gmailConnected,
                    onDisconnect = viewModel::disconnectGmail,
                    onKeywordsChange = viewModel::setGmailKeywords,
                    onCheckNow = viewModel::checkGmailNow
                )
                SettingsDivider()
                MailboxSetting(
                    status = mailboxStatus,
                    work = mailboxWork,
                    actions = remember(mailboxViewModel) { mailboxViewModel.actions() }
                )
            }

            SettingsSection(
                stringResource(R.string.settings_reminders),
                Icons.Outlined.Notifications
            ) {
                RemindersSetting(
                    settings = state.reminders,
                    minuteOfDay = state.reminderMinuteOfDay,
                    onToggle = viewModel::setReminder,
                    onTimeChange = viewModel::setReminderTime,
                    onRunNow = viewModel::runRemindersNow
                )
            }

            SettingsSection(stringResource(R.string.settings_theme), Icons.Outlined.Palette) {
                SegmentedChoice(
                    options = listOf(
                        ThemeMode.System to stringResource(R.string.settings_theme_system),
                        ThemeMode.Light to stringResource(R.string.settings_theme_light),
                        ThemeMode.Dark to stringResource(R.string.settings_theme_dark)
                    ),
                    selected = state.themeMode,
                    onSelect = viewModel::setThemeMode
                )
            }

            SettingsSection(stringResource(R.string.settings_language), Icons.Outlined.Language) {
                LanguageSetting()
            }
        }
    }
}

private fun MailboxViewModel.actions() = MailboxActions(
    onStart = ::startSetup,
    onCancel = ::cancelSetup,
    onConnect = ::connect,
    museKey = ::museKey,
    onKeyGiven = ::museKeyGiven,
    onNewKey = ::replaceMuseKey,
    onDisconnect = ::disconnect
)

/** Read from the system rather than stored, since Android's own app settings can change it too. */
private fun appLanguage(): String = when (AppCompatDelegate.getApplicationLocales()[0]?.language) {
    null -> LANGUAGE_SYSTEM
    "he", "iw" -> LANGUAGE_HEBREW
    else -> LANGUAGE_ENGLISH
}

@Composable
private fun LanguageSetting() {
    var language by remember { mutableStateOf(appLanguage()) }
    LifecycleResumeEffect(Unit) {
        language = appLanguage()
        onPauseOrDispose {}
    }
    SegmentedChoice(
        options = listOf(
            LANGUAGE_SYSTEM to stringResource(R.string.settings_language_system),
            LANGUAGE_ENGLISH to stringResource(R.string.settings_language_en),
            LANGUAGE_HEBREW to stringResource(R.string.settings_language_he)
        ),
        selected = language,
        onSelect = {
            language = it
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(it))
        }
    )
}

@Composable
private fun MaserPercentageSetting(percentage: Float, onChange: (Float) -> Unit) {
    val isPreset = percentage in PRESET_MASER_PERCENTAGES
    var customChosen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val showCustom = customChosen ?: !isPreset
    var customText by rememberSaveable(showCustom) {
        mutableStateOf(if (isPreset) "" else formatAmountInput(percentage.toExact()))
    }
    val customValue = customText.toFloatOrNull()
    val customError = customText.isNotEmpty() &&
        (customValue == null || !isValidMaserPercentage(customValue))
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    /** Saves a finished value only, so passing through "1" on the way to "15" never counts. */
    fun commitCustom() {
        if (!(customChosen ?: !isPreset)) return
        val typed = customText.toFloatOrNull()?.takeIf(::isValidMaserPercentage)
        when (typed) {
            null -> customText = if (isPreset) "" else formatAmountInput(percentage.toExact())
            percentage -> Unit
            else -> onChange(typed)
        }
    }

    val commitOnLeave by rememberUpdatedState(::commitCustom)
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { commitOnLeave() }
    }

    SegmentedChoice(
        options = PRESET_MASER_PERCENTAGES.map { it to formatPercentage(it) } +
            (CUSTOM_PERCENTAGE to stringResource(R.string.settings_custom)),
        selected = if (showCustom) CUSTOM_PERCENTAGE else percentage,
        onSelect = { choice ->
            if (choice == CUSTOM_PERCENTAGE) {
                customChosen = true
            } else {
                customChosen = false
                onChange(choice)
            }
        }
    )

    AnimatedVisibility(
        visible = showCustom,
        enter = MaserMotion.expand,
        exit = MaserMotion.collapse
    ) {
        LaunchedEffect(Unit) {
            if (customChosen == true) focusRequester.requestFocus()
        }
        OutlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { if (!it.isFocused) commitCustom() },
            value = customText,
            onValueChange = { input -> sanitizeAmountInput(input)?.let { customText = it } },
            label = { Text(stringResource(R.string.settings_custom_percentage)) },
            suffix = { Text("%") },
            isError = customError,
            supportingText = if (customError) {
                { Text(stringResource(R.string.settings_percentage_error)) }
            } else {
                null
            },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
        )
    }

    Note(stringResource(R.string.settings_percentage_hint))
}
