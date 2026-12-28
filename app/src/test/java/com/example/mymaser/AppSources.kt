package com.example.mymaser

import java.io.File

/** The app's own code, and what only a debug or a release build adds to it. */
internal val SOURCE_ROOTS =
    listOf("main", "debug", "release").map { File("src/$it/java/com/example/mymaser") }

/** Every Kotlin file of the app. A root without any fails here, rather than going unchecked. */
internal fun appSources(): List<File> = SOURCE_ROOTS.flatMap { root ->
    root.walk().filter { it.extension == "kt" }.toList().ifEmpty { error("No code in $root") }
}

/** The file's place in the app, such as `ai/quickadd/QuickAdd.kt`, whichever root holds it. */
internal fun File.inApp(): File = relativeTo(SOURCE_ROOTS.first { startsWith(it) })
