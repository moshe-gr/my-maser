package com.example.mymaser

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.example.mymaser.document.deleteOldScans
import com.example.mymaser.document.isDocumentShare
import com.example.mymaser.finance.FinanceLock
import com.example.mymaser.gmail.GmailScheduler
import com.example.mymaser.gui.finance.FinanceViewModel
import com.example.mymaser.gui.screens.MainScreen
import com.example.mymaser.gui.screens.NavigationViewModel
import com.example.mymaser.gui.theme.MaserAppTheme
import com.example.mymaser.gui.viewmodels.ImportViewModel
import com.example.mymaser.mailbox.Mailbox
import com.example.mymaser.mailbox.MailboxScheduler
import com.example.mymaser.reminders.ReminderScheduler
import com.example.mymaser.reminders.cancelMailboxItems
import com.example.mymaser.reminders.createNotificationChannels
import com.example.mymaser.reminders.toDeepLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private var appearanceLoaded = false
    private val navigationViewModel: NavigationViewModel by viewModels()
    private val importViewModel: ImportViewModel by viewModels { ImportViewModel.Factory }
    private val financeViewModel: FinanceViewModel by viewModels { FinanceViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { !appearanceLoaded }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        createNotificationChannels(this)
        lifecycleScope.launch {
            ReminderScheduler.sync(applicationContext)
            GmailScheduler.sync(applicationContext)
            MailboxScheduler.sync(applicationContext)
        }
        // One whose result never came, as when the app was closed meanwhile, would stay for good.
        lifecycleScope.launch(Dispatchers.IO) { deleteOldScans(applicationContext) }
        lifecycleScope.launch {
            Mailbox.getInstance(applicationContext).items.collect {
                if (it?.isEmpty() == true) cancelMailboxItems(applicationContext)
            }
        }
        if (savedInstanceState == null) handleLink(intent)
        setContent {
            MaserAppTheme(onLoaded = { appearanceLoaded = true }) {
                MainScreen(
                    navigationViewModel = navigationViewModel,
                    importViewModel = importViewModel,
                    financeViewModel = financeViewModel
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        FinanceLock.instance.onReturn(SystemClock.elapsedRealtime())
        lifecycleScope.launch {
            Mailbox.getInstance(applicationContext).collectIfDue(SystemClock.elapsedRealtime())
        }
    }

    override fun onStop() {
        FinanceLock.instance.onLeave(SystemClock.elapsedRealtime())
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLink(intent)
    }

    private fun handleLink(intent: Intent?) {
        if (intent == null) return
        // Reopening from Recents delivers the old share or notification again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when {
            intent.isDocumentShare() -> financeViewModel.takeShare(
                intent,
                otherwise = { importViewModel.readShare(intent) }
            )

            else -> intent.toDeepLink()?.let(navigationViewModel::openLink)
        }
    }
}
