package com.example.mymaser

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.preferences.SettingsKeys
import java.io.File
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** An app that has nothing but settings, really stored. One for all tests, as its settings are. */
internal object FakeApp : Application() {
    private val directory = createTempDirectory("app").toFile()

    init {
        Runtime.getRuntime().addShutdownHook(Thread { directory.deleteRecursively() })
    }

    override fun getApplicationContext(): Context = this

    override fun getFilesDir(): File = directory

    /** As when it's just installed, but for what's asked before Gemini is used. */
    suspend fun reset(isAiOn: Boolean = true) {
        dataStore.edit {
            it.clear()
            it[SettingsKeys.AI_ENABLED] = isAiOn
        }
    }
}

/**
 * Runs [test] on one thread, as the screens' work is, and then stops what it left in its scope. It
 * fails when that work does, and stops it then too.
 */
internal fun onOneThread(test: suspend (CoroutineScope) -> Unit) {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { thread ->
        runBlocking(thread) {
            val left = Job(coroutineContext.job)
            withTimeout(30_000) { test(CoroutineScope(thread + left)) }
            left.cancelAndJoin()
        }
    }
}
