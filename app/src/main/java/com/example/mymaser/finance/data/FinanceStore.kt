package com.example.mymaser.finance.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import com.example.mymaser.ai.readAtMost
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.text.Normalizer
import kotlinx.coroutines.Dispatchers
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

/** Opens, backs up and deletes the encrypted finance data. */
class FinanceStore internal constructor(context: Context, private val directory: File) {

    private val appContext = context.applicationContext
    private val file = File(directory, "finance.db")
    private val key = FinanceKey(File(directory, "finance.key"))
    private val mutex = Mutex()
    private val _access = MutableStateFlow<FinanceAccess?>(null)

    /** Null until it was opened. */
    val access: StateFlow<FinanceAccess?> = _access.asStateFlow()

    /** Opens the data, or tries again if it couldn't be. */
    suspend fun open() = mutex.withLock {
        if (_access.value !is FinanceAccess.Ready) {
            _access.value = withContext(Dispatchers.IO) { openFile() }
        }
    }

    private fun openFile(): FinanceAccess {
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
            db.openHelper.writableDatabase
            FinanceAccess.Ready(db)
        } catch (e: SQLiteException) {
            db.close()
            Log.w(TAG, "Couldn't open: ${e.javaClass.simpleName}")
            if (e.isDamage) FinanceAccess.Unreadable else FinanceAccess.Unavailable
        } catch (e: IllegalStateException) {
            // From a newer version of the app.
            db.close()
            Log.w(TAG, "Couldn't open: ${e.javaClass.simpleName}")
            FinanceAccess.Unreadable
        }
    }

    private fun unavailable(e: Exception): FinanceAccess {
        Log.w(TAG, "No key: ${e.javaClass.simpleName}")
        return FinanceAccess.Unavailable
    }

    /** Deletes everything, with the key, and starts empty. */
    suspend fun deleteAll() = mutex.withLock {
        val open = _access.value as? FinanceAccess.Ready
        // Whoever is reading lets go before it's closed.
        _access.value = null
        _access.value = withContext(Dispatchers.IO) {
            open?.db?.close()
            SQLiteDatabase.deleteDatabase(file)
            try {
                key.destroy()
            } catch (e: GeneralSecurityException) {
                // Its file is gone, which is enough.
                Log.w(TAG, "Couldn't remove the key: ${e.javaClass.simpleName}")
            }
            openFile()
        }
    }

    /**
     * Writes a copy of everything to [target], encrypted with [password] instead of this phone's
     * key. Returns whether it's all there.
     */
    suspend fun export(target: Uri, password: String): Boolean {
        val db = (_access.value as? FinanceAccess.Ready)?.db ?: return false
        // Without one SQLCipher wouldn't encrypt at all.
        if (password.isEmpty()) return false
        return withContext(Dispatchers.IO) {
            val copy = File(directory, "export.db")
            try {
                writeBackup(db.dao().snapshot(), copy, password)
                val out = appContext.contentResolver.openOutputStream(target, "wt")
                    ?: return@withContext false
                out.use { stream -> copy.inputStream().use { it.copyTo(stream) } }
                true
            } catch (e: IOException) {
                Log.w(TAG, "Backup failed: ${e.javaClass.simpleName}")
                false
            } catch (e: SQLiteException) {
                Log.w(TAG, "Backup failed: ${e.javaClass.simpleName}")
                false
            } catch (e: SecurityException) {
                Log.w(TAG, "Backup failed: ${e.javaClass.simpleName}")
                false
            } finally {
                SQLiteDatabase.deleteDatabase(copy)
            }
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
    suspend fun readBackup(source: Uri, password: String): BackupRead =
        withContext(Dispatchers.IO) {
            val bytes = try {
                appContext.contentResolver.openInputStream(source)
                    ?.use { readAtMost(it, MAX_BACKUP_BYTES) }
            } catch (e: IOException) {
                Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
                null
            } catch (e: SecurityException) {
                Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
                null
            }
            if (bytes == null) BackupRead.Failed else readBackup(bytes, password)
        }

    internal suspend fun readBackup(bytes: ByteArray, password: String): BackupRead {
        // An empty file would open as a new, empty database.
        if (bytes.isEmpty()) return BackupRead.Refused
        val copy = File(directory, "restore.db")
        SQLiteDatabase.deleteDatabase(copy)
        return try {
            copy.writeBytes(bytes)
            val db = FinanceDb.open(appContext, copy, backupPassword(password), isSingleFile = true)
            try {
                // Room upgrades one from an older version here.
                BackupRead.Read(db.dao().snapshot())
            } finally {
                db.close()
            }
        } catch (e: SQLiteException) {
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            if (e.isDamage) BackupRead.Refused else BackupRead.Failed
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            BackupRead.Unsupported
        } catch (e: IOException) {
            Log.w(TAG, "Backup unreadable: ${e.javaClass.simpleName}")
            BackupRead.Failed
        } finally {
            SQLiteDatabase.deleteDatabase(copy)
        }
    }

    /** Puts a backup in place of everything here, all or nothing. Returns whether it did. */
    suspend fun restore(snapshot: FinanceSnapshot): Boolean {
        // Only once the backup was read whole is unreadable data given up on.
        if (_access.value is FinanceAccess.Unreadable) deleteAll()
        val db = (_access.value as? FinanceAccess.Ready)?.db ?: return false
        return try {
            db.dao().replaceAll(snapshot)
            true
        } catch (e: SQLiteException) {
            Log.w(TAG, "Restore failed: ${e.javaClass.simpleName}")
            false
        }
    }

    companion object {
        @Volatile
        private var instance: FinanceStore? = null

        /** In the folder Android never backs up or moves to another phone. */
        fun getInstance(context: Context): FinanceStore = instance ?: synchronized(this) {
            instance ?: FinanceStore(context, context.applicationContext.noBackupFilesDir)
                .also { instance = it }
        }
    }
}

/** Far more than a lifetime of transactions. */
private const val MAX_BACKUP_BYTES = 128 * 1024 * 1024

private val SQLiteException.isDamage: Boolean
    get() = this is SQLiteNotADatabaseException || this is SQLiteDatabaseCorruptException

/** The same password typed on another keyboard may be other bytes. */
private fun backupPassword(password: String): ByteArray =
    Normalizer.normalize(password, Normalizer.Form.NFC).encodeToByteArray()
