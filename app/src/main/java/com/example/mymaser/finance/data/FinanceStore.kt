package com.example.mymaser.finance.data

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteOutOfMemoryException
import android.database.sqlite.SQLiteTableLockedException
import android.net.Uri
import android.util.Log
import androidx.room3.useReaderConnection
import androidx.room3.withWriteTransaction
import com.example.mymaser.core.KeyRead
import com.example.mymaser.core.SealedKey
import com.example.mymaser.core.copyAtMost
import com.example.mymaser.core.fromOtherApp
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException

private const val TAG = "MyMaserFinance"

/** Whether the finance data can be used. */
sealed interface FinanceAccess {
    data class Ready(val db: FinanceDb) : FinanceAccess

    /**
     * The data is there but its key is gone or it's damaged. Nothing is deleted unless the user
     * says so, as an update may be able to fix it.
     */
    data object Unreadable : FinanceAccess

    /** Something passing, such as a full storage. */
    data object Unavailable : FinanceAccess
}

sealed interface BackupRead {
    data class Read(val snapshot: FinanceSnapshot) : BackupRead

    /** The password is wrong, or the file is no backup: encrypted, the two look the same. */
    data object Refused : BackupRead

    /** Made by a newer version of the app, or not by this app. */
    data object Unsupported : BackupRead

    data object Failed : BackupRead
}

/** The finance data as the app uses it, which is in memory in tests. */
interface FinanceData {
    /** Null until it was opened. */
    val access: StateFlow<FinanceAccess?>

    /** Goes up when all of the data is replaced, as its ids are then others'. */
    val dataVersion: Int

    /** Opens the data, or tries again if it couldn't be. */
    suspend fun open()

    fun isOpen(db: FinanceDb): Boolean

    /** A read of [db] failed, as opening it doesn't check all of it. */
    suspend fun readFailed(db: FinanceDb, e: SQLException)

    suspend fun export(target: Uri, password: String): Boolean

    suspend fun readBackup(source: Uri, password: String): BackupRead

    /** Returns whether it could be. */
    suspend fun restore(snapshot: FinanceSnapshot): Boolean

    suspend fun deleteAll()
}

/** Opens, backs up and deletes the encrypted finance data, whose key is sealed by [keyAlias]. */
class FinanceStore internal constructor(
    context: Context,
    private val directory: File,
    keyAlias: String
) : FinanceData {

    private val appContext = context.applicationContext
    private val file = File(directory, "finance.db")
    private val key = SealedKey(File(directory, "finance.key"), keyAlias)
    private val exported = File(directory, "export.db")
    private val restored = File(directory, "restore.db")
    private val old = SetAside(
        directory,
        listOf("", "-wal", "-shm", "-journal").map { "finance.db$it" } + "finance.key"
    )
    private val mutex = Mutex()

    /** Of its own, as where a backup is written to may be slow. */
    private val exportMutex = Mutex()

    /** The same for the file a backup is read from. */
    private val restoreMutex = Mutex()
    private var isTidy = false
    private val _access = MutableStateFlow<FinanceAccess?>(null)
    private val _dataVersion = AtomicInteger()

    override val dataVersion: Int get() = _dataVersion.get()

    override val access: StateFlow<FinanceAccess?> = _access.asStateFlow()

    override suspend fun open() = mutex.withLock {
        if (_access.value !is FinanceAccess.Ready) {
            // Published even if whoever asked is gone, or the open database would leak.
            withContext(NonCancellable + Dispatchers.IO) {
                _access.value = if (isTidy || tidy()) openFile() else FinanceAccess.Unavailable
            }
        }
    }

    /** Finishes what the app was stopped in the middle of. Returns whether it could. */
    private fun tidy(): Boolean {
        SQLiteDatabase.deleteDatabase(exported)
        SQLiteDatabase.deleteDatabase(restored)
        isTidy = try {
            old.recover()
            true
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't put back: ${e.javaClass.simpleName}")
            false
        }
        return isTidy
    }

    override fun isOpen(db: FinanceDb): Boolean = (_access.value as? FinanceAccess.Ready)?.db === db

    override suspend fun readFailed(db: FinanceDb, e: SQLException) = mutex.withLock {
        if (!isOpen(db)) return@withLock
        Log.w(TAG, "Couldn't read: ${e.javaClass.simpleName}")
        withContext(NonCancellable + Dispatchers.IO) {
            _access.value =
                if (e.isPassing) FinanceAccess.Unavailable else FinanceAccess.Unreadable
            db.close()
        }
    }

    private suspend fun openFile(): FinanceAccess {
        val password = when (val read = key.read()) {
            is KeyRead.Found -> read.key

            KeyRead.Lost -> return FinanceAccess.Unreadable

            KeyRead.Unavailable -> return FinanceAccess.Unavailable

            KeyRead.Missing -> {
                // A new key can't open old data, and would hide that the old one is gone.
                if (file.exists()) return FinanceAccess.Unreadable
                try {
                    key.create()
                } catch (e: GeneralSecurityException) {
                    return unavailable(e)
                } catch (e: ProviderException) {
                    return unavailable(e)
                } catch (e: IOException) {
                    return unavailable(e)
                }
            }
        }
        val db = FinanceDb.open(appContext, file, rawKey(password))
        return try {
            // Room opens the file only once it's used.
            db.useReaderConnection { }
            FinanceAccess.Ready(db)
        } catch (e: SQLException) {
            db.close()
            Log.w(TAG, "Couldn't open: ${e.javaClass.simpleName}")
            if (e.isDamage) FinanceAccess.Unreadable else FinanceAccess.Unavailable
        } catch (e: IllegalStateException) {
            db.close()
            if (e is CancellationException) throw e
            Log.w(TAG, "Couldn't open: ${e.javaClass.simpleName}")
            // Otherwise it's from a newer version of the app.
            if (e.isLockFailure) FinanceAccess.Unavailable else FinanceAccess.Unreadable
        }
    }

    private fun unavailable(e: Exception): FinanceAccess {
        Log.w(TAG, "No key: ${e.javaClass.simpleName}")
        return FinanceAccess.Unavailable
    }

    /** Deletes everything, with the key, and starts empty. */
    override suspend fun deleteAll() = mutex.withLock {
        val open = _access.value as? FinanceAccess.Ready
        // Whoever is reading lets go before it's closed.
        _access.value = null
        _dataVersion.incrementAndGet()
        _access.value = withContext(Dispatchers.IO) {
            open?.db?.close()
            listOf(file, exported, restored).forEach(SQLiteDatabase::deleteDatabase)
            old.deleteAll()
            try {
                key.destroy()
            } catch (e: GeneralSecurityException) {
                keptKey(e)
            } catch (e: ProviderException) {
                keptKey(e)
            } catch (e: IOException) {
                keptKey(e)
            }
            openFile()
        }
    }

    /** What it sealed is gone, which is enough. */
    private fun keptKey(e: Exception) {
        Log.w(TAG, "Couldn't remove the key: ${e.javaClass.simpleName}")
    }

    /**
     * Writes a copy of everything to [target], encrypted with [password] instead of this phone's
     * key. Returns whether it's all there.
     */
    override suspend fun export(target: Uri, password: String): Boolean {
        val db = (_access.value as? FinanceAccess.Ready)?.db ?: return false
        // Without one SQLCipher wouldn't encrypt at all.
        if (password.isEmpty()) return false
        return exportMutex.withLock { exportTo(target, password, db) }
    }

    /** One at a time, or the file one is copying could be replaced by another's. */
    private suspend fun exportTo(target: Uri, password: String, db: FinanceDb): Boolean =
        withContext(Dispatchers.IO) {
            try {
                writeBackup(db.dao().snapshot(), exported, password)
                fromOtherApp {
                    val out = appContext.contentResolver.openOutputStream(target, "wt")
                        ?: return@withContext false
                    out.use { stream -> exported.inputStream().use { it.copyTo(stream) } }
                }
                true
            } catch (e: IOException) {
                Log.w(TAG, "Backup failed: ${e.javaClass.simpleName}")
                false
            } catch (e: SQLException) {
                Log.w(TAG, "Backup failed: ${e.javaClass.simpleName}")
                false
            } catch (e: IllegalStateException) {
                if (e is CancellationException) throw e
                // Otherwise it was closed under it to be deleted.
                if (!e.isLockFailure && isOpen(db)) throw e
                false
            } finally {
                SQLiteDatabase.deleteDatabase(exported)
            }
        }

    internal suspend fun writeBackup(snapshot: FinanceSnapshot, copy: File, password: String) {
        SQLiteDatabase.deleteDatabase(copy)
        val db = FinanceDb.open(appContext, copy, backupPassword(password), isSingleFile = true)
        try {
            db.dao().replaceAll(snapshot)
        } finally {
            db.close()
        }
    }

    /** Reads a whole backup without changing anything yet. */
    override suspend fun readBackup(source: Uri, password: String): BackupRead =
        withContext(Dispatchers.IO) {
            try {
                fromOtherApp { appContext.contentResolver.openInputStream(source) }
                    ?.use { readBackup(it, password) } ?: BackupRead.Failed
            } catch (e: IOException) {
                Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
                BackupRead.Failed
            }
        }

    internal suspend fun readBackup(source: InputStream, password: String): BackupRead =
        restoreMutex.withLock { copyAndRead(source, password) }

    /** The backup may be large, so it goes straight to a file. One at a time, as they share it. */
    private suspend fun copyAndRead(source: InputStream, password: String): BackupRead {
        SQLiteDatabase.deleteDatabase(restored)
        return try {
            val isWhole =
                restored.outputStream().use { copyAtMost(source, it, MAX_BACKUP_BYTES) }
            if (!isWhole) return BackupRead.Failed
            // An empty file would open as a new, empty database.
            if (restored.length() == 0L) return BackupRead.Refused
            val db =
                FinanceDb.open(appContext, restored, backupPassword(password), isSingleFile = true)
            try {
                // Room upgrades one from an older version here.
                BackupRead.Read(db.dao().snapshot())
            } finally {
                db.close()
            }
        } catch (e: SQLException) {
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            if (e.isDamage) BackupRead.Refused else BackupRead.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            if (e.isLockFailure) BackupRead.Failed else BackupRead.Unsupported
        } catch (e: IllegalArgumentException) {
            // It has a kind of account this version doesn't know.
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            BackupRead.Unsupported
        } catch (e: IOException) {
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            BackupRead.Failed
        } finally {
            SQLiteDatabase.deleteDatabase(restored)
        }
    }

    /** Puts a backup in place of everything here, all or nothing. Returns whether it did. */
    override suspend fun restore(snapshot: FinanceSnapshot): Boolean {
        val access = _access.value
        if (access is FinanceAccess.Ready) return replaceAll(access.db, snapshot)
        if (access !is FinanceAccess.Unreadable) return false
        return mutex.withLock {
            // Opened again while waiting: it's no longer the data the user gave up on.
            if (_access.value !is FinanceAccess.Unreadable) return@withLock false
            withContext(NonCancellable + Dispatchers.IO) { replaceUnreadable(snapshot) }
        }
    }

    /** Unreadable data is given up on only once the backup is safely in its place. */
    private suspend fun replaceUnreadable(snapshot: FinanceSnapshot): Boolean {
        val version = dataVersion
        try {
            old.setAside()
            val db = (openFile() as? FinanceAccess.Ready)?.db
            val isIn = db != null && replaceAll(db, snapshot)
            // Closing writes it all to its file, and opening it again shows its key was kept.
            db?.close()
            val access = if (isIn) openFile() else null
            if (access is FinanceAccess.Ready) {
                try {
                    old.forget()
                } catch (e: IOException) {
                    access.db.close()
                    throw e
                }
                _access.value = access
                return true
            }
        } catch (e: IOException) {
            Log.w(TAG, "Restore failed: ${e.javaClass.simpleName}")
        }
        // The old data is put back, whatever was in its place meanwhile.
        _dataVersion.set(version)
        if (!tidy()) _access.value = FinanceAccess.Unavailable
        return false
    }

    private suspend fun replaceAll(db: FinanceDb, snapshot: FinanceSnapshot): Boolean {
        var raised: Int? = null
        return try {
            db.withWriteTransaction {
                db.dao().replaceAll(snapshot)
                // In here, so that no change comes between the two.
                raised = _dataVersion.incrementAndGet()
            }
            true
        } catch (e: SQLException) {
            Log.w(TAG, "Restore failed: ${e.javaClass.simpleName}")
            // A full phone may only show when it's all written, and then nothing was replaced.
            raised?.let { _dataVersion.compareAndSet(it, it - 1) }
            false
        }
    }

    companion object {
        @Volatile
        private var instance: FinanceStore? = null

        /** In the folder Android never backs up or moves to another phone. */
        fun getInstance(context: Context): FinanceStore = instance ?: synchronized(this) {
            instance ?: FinanceStore(
                context,
                context.applicationContext.noBackupFilesDir,
                keyAlias = "finance_key"
            ).also { instance = it }
        }
    }
}

/** Far more than a lifetime of transactions. */
private const val MAX_BACKUP_BYTES = 128 * 1024 * 1024

private val SQLException.isDamage: Boolean
    get() = this is SQLiteNotADatabaseException || this is SQLiteDatabaseCorruptException

/** Trying again later may help. */
private val SQLException.isPassing: Boolean
    get() = this is SQLiteFullException || this is SQLiteOutOfMemoryException ||
        this is SQLiteDatabaseLockedException || this is SQLiteTableLockedException

/** Room makes a lock file to open a database, which it can't on a full phone. */
private val IllegalStateException.isLockFailure: Boolean
    get() = generateSequence<Throwable>(this) { it.cause }.any { it is IOException }

/** The same password typed on another keyboard may be other bytes. */
private fun backupPassword(password: String): ByteArray =
    Normalizer.normalize(password, Normalizer.Form.NFC).encodeToByteArray()

/**
 * [key] the way SQLCipher takes a key as it is. Anything else is a password it first strengthens,
 * which takes a while and adds nothing to a random key.
 */
internal fun rawKey(key: ByteArray): ByteArray =
    key.joinToString("", prefix = "x'", postfix = "'") { "%02x".format(it) }.encodeToByteArray()
