package com.example.mymaser.records

import android.content.Context
import android.util.Log
import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.aliasesFrom
import com.example.mymaser.ai.review.nameAliasesFlow
import com.example.mymaser.ai.review.rememberNameAliases
import com.example.mymaser.ai.review.restoreNameAliases
import java.io.IOException
import kotlinx.coroutines.flow.first

private const val TAG = "MyMaserRecords"

/** The names [added], and what was remembered in their place before. */
class RememberedNames(val added: Map<String, String>, val previous: Map<String, String>)

/** The user's own names for what documents call otherwise. */
interface NameMemory {
    /** Remembers those in [chosen]. Null when they couldn't be stored. */
    suspend fun remember(chosen: ChosenChanges): RememberedNames?

    suspend fun restore(names: RememberedNames)
}

internal class StoredNames(private val appContext: Context) : NameMemory {

    override suspend fun remember(chosen: ChosenChanges): RememberedNames? = try {
        val names = aliasesFrom(chosen, appContext.nameAliasesFlow().first())
        RememberedNames(names, appContext.rememberNameAliases(names))
    } catch (e: IOException) {
        Log.w(TAG, "Couldn't remember the names of saved changes", e)
        null
    }

    override suspend fun restore(names: RememberedNames) = try {
        appContext.restoreNameAliases(names.added, names.previous)
    } catch (e: IOException) {
        Log.w(TAG, "Couldn't put back the names of undone changes", e)
        Unit
    }
}
