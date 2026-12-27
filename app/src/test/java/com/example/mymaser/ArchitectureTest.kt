package com.example.mymaser

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val APP = "com.example.mymaser"

/** Lowest first: a package may import only from its own layer and those before it. */
private val LAYERS = listOf(
    setOf("core"),
    setOf("currency"),
    setOf("preferences"),
    setOf("document"),
    setOf("history"),
    setOf("data"),
    setOf("finance.core"),
    setOf("ai"),
    setOf("records"),
    setOf("finance"),
    setOf("reminders"),
    setOf("gmail"),
    setOf("gui", "settings"),
    setOf("app")
)

/** What `finance` is built on, which knows nothing of the rest of the app's features. */
private val FINANCE_CORE = setOf("data", "domain", "paper", "scan", "statement")

/** Made by the build. */
private val GENERATED = setOf("R", "BuildConfig")

/** A notification has to name the screen it opens. */
private val ALLOWED = setOf("reminders/DeepLink.kt -> MainActivity")

/** Still to be untangled. Take out what's fixed, and never add to it. */
private val KNOWN = setOf(
    "ai/ImportViewModel.kt -> gmail.PendingImport",
    "currency/Conversion.kt -> history.History",
    "currency/Conversion.kt -> history.localDate",
    "currency/Conversion.kt -> history.maserDelta",
    "currency/CurrencyRepository.kt -> history.HistoryDb",
    "currency/CurrencyRepository.kt -> preferences.SettingsKeys",
    "currency/CurrencyRepository.kt -> preferences.displayCurrency",
    "finance/domain/MaserGaps.kt -> ai.ExtractedEntry",
    "finance/domain/MaserGaps.kt -> ai.ReviewEntry",
    "finance/domain/MaserGaps.kt -> ai.aliasKey",
    "finance/domain/MaserGaps.kt -> ai.names",
    "finance/domain/MaserGaps.kt -> ai.prepareReview",
    "history/HistoryDb.kt -> gmail.PendingImport",
    "history/HistoryDb.kt -> gmail.PendingImportDao",
    "history/HistoryViewModel.kt -> ai.AppliedChanges",
    "history/HistoryViewModel.kt -> ai.ChatData",
    "history/HistoryViewModel.kt -> ai.ChosenChanges",
    "history/HistoryViewModel.kt -> ai.addsToUndo",
    "history/HistoryViewModel.kt -> ai.aliasesFrom",
    "history/HistoryViewModel.kt -> ai.editsToUndo",
    "history/HistoryViewModel.kt -> ai.nameAliasesFlow",
    "history/HistoryViewModel.kt -> ai.rememberNameAliases",
    "history/HistoryViewModel.kt -> ai.restoreNameAliases",
    "history/HistoryViewModel.kt -> ai.splitsOf",
    "history/HistoryViewModel.kt -> reminders.ReminderScheduler",
    "history/HistoryViewModel.kt -> reminders.reminderSettingsFlow",
    "history/Prefill.kt -> ai.QuickNote",
    "reminders/Notifications.kt -> gui.formatCurrency",
    "reminders/Notifications.kt -> gui.formatPercent"
)

/** Comments and text, which may name anything. */
private val NOT_CODE = Regex("(?s:/\\*.*?\\*/)|(?m:^\\s*//.*$)|\"[^\"\\n]*\"")
private val REFERENCE = Regex("${Regex.escape(APP)}((?:\\.[a-z]\\w*)*)(?:\\.(\\w+))?")

/** The layer's name for a [path] of packages, such as `finance/domain`. */
private fun unitOf(path: List<String>): String = when {
    path.isEmpty() -> "app"
    path[0] == "finance" && path.getOrNull(1) in FINANCE_CORE -> "finance.core"
    else -> path[0]
}

private fun layerOf(unit: String): Int = LAYERS.indexOfFirst { unit in it }

class ArchitectureTest {
    private val root = File("src/main/java/com/example/mymaser")
    private val files = root.walk().filter { it.extension == "kt" }.toList()

    @Test
    fun `every package has its place among the layers`() {
        assertTrue(files.size > 100)
        val units = files.map { unitOf(it.packages()) }.toSet()
        assertEquals(emptySet<String>(), units.filter { layerOf(it) < 0 }.toSet())
    }

    /** The layer is told by the folder, so a file that names another package would be misjudged. */
    @Test
    fun `every file names the package of its folder`() {
        val wrong = files.filter { file ->
            val expected = (listOf(APP) + file.packages()).joinToString(".")
            file.readLines().firstOrNull { it.startsWith("package ") } != "package $expected"
        }
        assertEquals(emptyList<String>(), wrong.map { it.relativeTo(root).invariantSeparatorsPath })
    }

    @Test
    fun `packages import only from the layers below them`() {
        val wrong = files.flatMap { file ->
            val own = layerOf(unitOf(file.packages()))
            val name = file.relativeTo(root).invariantSeparatorsPath
            file.references().filter { [path, _] -> layerOf(unitOf(path)) > own }
                .map { [path, symbol] ->
                    "$name -> ${(path + symbol).filter { it.isNotEmpty() }.joinToString(".")}"
                }
        }.toSet() - ALLOWED
        assertEquals("New ones", emptyList<String>(), (wrong - KNOWN).sorted())
        assertEquals("Fixed, so take them out", emptyList<String>(), (KNOWN - wrong).sorted())
    }

    private fun File.packages(): List<String> =
        relativeTo(root).invariantSeparatorsPath.split('/').dropLast(1)

    /** What of the app the file names in full, imported or not, as packages and a symbol. */
    private fun File.references(): List<Pair<List<String>, String>> {
        val code = readText().replace(NOT_CODE, "").lines()
            .filterNot { it.startsWith("package ") }.joinToString("\n")
        return REFERENCE.findAll(code).map { match ->
            val path = match.groupValues[1].split('.').filter { it.isNotEmpty() }
            val symbol = match.groupValues[2]
            // An import of a function looks like one more package.
            val isPackage = File(root, path.joinToString("/")).isDirectory
            if (isPackage) path to symbol else path.dropLast(1) to path.last()
        }.filterNot { [path, symbol] -> path.isEmpty() && symbol in GENERATED }.toList()
    }
}
