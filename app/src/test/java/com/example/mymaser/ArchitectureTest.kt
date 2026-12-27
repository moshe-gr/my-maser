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
    "ai/ImportViewModel.kt -> gmail",
    "currency/Conversion.kt -> history",
    "currency/CurrencyRepository.kt -> history",
    "currency/CurrencyRepository.kt -> preferences",
    "finance/domain/MaserGaps.kt -> ai",
    "history/HistoryDb.kt -> gmail",
    "history/HistoryViewModel.kt -> ai",
    "history/HistoryViewModel.kt -> reminders",
    "history/Prefill.kt -> ai",
    "reminders/Notifications.kt -> gui"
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

    @Test
    fun `packages import only from the layers below them`() {
        val wrong = files.flatMap { file ->
            val own = layerOf(unitOf(file.packages()))
            val name = file.relativeTo(root).invariantSeparatorsPath
            file.references().filter { [path, _] -> layerOf(unitOf(path)) > own }
                .map { [path, symbol] ->
                    "$name -> ${(path + listOf(symbol).filter { path.isEmpty() }).joinToString(".")}"
                }
        }.toSet() - ALLOWED
        assertEquals("New ones", emptyList<String>(), (wrong - KNOWN).sorted())
        assertEquals("Fixed, so take them out", emptyList<String>(), (KNOWN - wrong).sorted())
    }

    private fun File.packages(): List<String> =
        parentFile.relativeTo(root).invariantSeparatorsPath.split('/').filter { it.isNotEmpty() }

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
