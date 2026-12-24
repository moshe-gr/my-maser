package com.example.mymaser.gui.finance

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.mymaser.R
import com.example.mymaser.finance.FinanceLock
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

/**
 * Shows [content] once the user has unlocked Finances and the data is open. What was typed or
 * opened in it is kept while it's locked, though none of it is drawn.
 */
@Composable
internal fun FinanceGate(
    access: FinanceAccess?,
    onOpen: () -> Unit,
    onRestore: () -> Unit,
    onDeleteAll: () -> Unit,
    lock: FinanceLock = FinanceLock.instance,
    content: @Composable () -> Unit
) {
    val activity = LocalActivity.current
    val keyguard = LocalContext.current.getSystemService(KeyguardManager::class.java)
    var isPhoneLocked by remember { mutableStateOf(keyguard.isDeviceSecure) }
    LifecycleResumeEffect(Unit) {
        // It may have been set or removed in the phone's settings meanwhile.
        isPhoneLocked = keyguard.isDeviceSecure
        // For the backup dialogs too, which aren't drawn in here.
        if (!isPhoneLocked) lock.lock()
        onPauseOrDispose {}
    }
    var problem by remember { mutableStateOf<String?>(null) }
    val kept = rememberSaveableStateHolder()
    val asking = remember { mutableStateOf<CancellationSignal?>(null) }
    // Its answer must not unlock a screen the user already left.
    DisposableEffect(Unit) { onDispose { asking.value?.cancel() } }
    if (!lock.isUnlocked || !isPhoneLocked) {
        val title = stringResource(R.string.finance_unlock_title)
        LockedFinances(
            isPhoneLocked = isPhoneLocked,
            problem = problem,
            onUnlock = {
                problem = null
                asking.value?.cancel()
                asking.value = activity
                    ?.askToUnlock(title, onUnlocked = lock::unlock) { problem = it }
            },
            onOpenSecuritySettings = { activity?.openSecuritySettings() }
        )
        return
    }
    LaunchedEffect(access == null) { if (access == null) onOpen() }
    when (access) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }

        is FinanceAccess.Ready -> kept.SaveableStateProvider("content") { content() }

        FinanceAccess.Unavailable -> Centered {
            EmptyState(
                Icons.Outlined.ReportProblem,
                stringResource(R.string.finance_unavailable)
            ) {
                Button(onClick = onOpen) { Text(stringResource(R.string.retry)) }
            }
        }

        FinanceAccess.Unreadable -> UnreadableFinances(onOpen, onRestore, onDeleteAll)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.verticalScroll(rememberScrollState())) { content() }
    }
}

@Composable
private fun LockedFinances(
    isPhoneLocked: Boolean,
    problem: String?,
    onUnlock: () -> Unit,
    onOpenSecuritySettings: () -> Unit
) = Centered {
    EmptyState(
        Icons.Outlined.Lock,
        stringResource(if (isPhoneLocked) R.string.finance_locked else R.string.finance_no_lock)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isPhoneLocked) {
                Button(onClick = onUnlock) { Text(stringResource(R.string.finance_unlock)) }
            } else {
                Button(onClick = onOpenSecuritySettings) {
                    Text(stringResource(R.string.finance_set_lock))
                }
            }
            problem?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
}

/** Only the user gives up on data that can't be read, and is told so before anything is deleted. */
@Composable
private fun UnreadableFinances(
    onRetry: () -> Unit,
    onRestore: () -> Unit,
    onDeleteAll: () -> Unit
) = Centered {
    var isDeleting by remember { mutableStateOf(false) }
    EmptyState(Icons.Outlined.ReportProblem, stringResource(R.string.finance_unreadable)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Button(onClick = onRestore) { Text(stringResource(R.string.finance_restore)) }
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            TextButton(onClick = { isDeleting = true }) {
                Text(stringResource(R.string.finance_start_over))
            }
        }
    }
    if (isDeleting) DeleteAllDialog(onDeleteAll, onDismiss = { isDeleting = false })
}

/**
 * Keeps the app's window out of screenshots, screen sharing and the recent apps while [isSecure].
 * There's one for the whole app: one per screen would lift it as the screen before goes away.
 */
@Composable
internal fun SecureWindow(isSecure: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, isSecure) {
        if (!isSecure) return@DisposableEffect onDispose {}
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/**
 * Android's own prompt: a fingerprint or face, or the phone's PIN, pattern or password. Returns
 * what takes it down.
 */
private fun Activity.askToUnlock(
    title: String,
    onUnlocked: () -> Unit,
    onProblem: (String) -> Unit
): CancellationSignal {
    val signal = CancellationSignal()
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
            onUnlocked()

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            val isByUser = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
            if (!isByUser) onProblem(errString.toString())
        }
    }
    BiometricPrompt.Builder(this)
        .setTitle(title)
        .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        .build()
        .authenticate(signal, mainExecutor, callback)
    return signal
}

private fun Activity.openSecuritySettings() {
    try {
        startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@ScreenPreviews
@Composable
private fun LockedFinancesPreview() {
    MaserPreview { LockedFinances(true, "Too many attempts. Try again later.", {}, {}) }
}

@ScreenPreviews
@Composable
private fun UnreadableFinancesPreview() {
    MaserPreview { UnreadableFinances({}, {}, {}) }
}
