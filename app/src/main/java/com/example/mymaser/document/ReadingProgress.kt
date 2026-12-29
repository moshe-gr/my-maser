package com.example.mymaser.document

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What's done with a document, in the order that it's done in. */
enum class ReadingStep {
    Open,

    /** The phone reads pictures, to tell whether they may be sent. */
    CheckPictures,

    /** The phone reads the pages of a photo or a scan. */
    ReadPages,

    /** The pages are made ready for the user to cover what's private. */
    DrawPages,

    /** What the user covered is taken out of the pages. */
    PreparePages,
    Gemini,
    CheckAnswer,
    FindDetails,
    Compare
}

/** What left the phone, as far as the document being read goes. */
enum class SentToGemini { Nothing, CoveredPages, Documents, Text }

/**
 * How far the phone is with pages, or with files: at the [part]th of [parts], counted from 0, of
 * which it read the share [read]. That's null until it knows how much there is to read.
 */
class ReadShare(val part: Int, val parts: Int, val read: Float? = null) {
    /** Of all the parts; null while nothing is known yet. */
    val ofAll: Float?
        get() = if (part == 0 && read == null) null else (part + (read ?: 0f)) / parts
}

/** Where the reading of a document is, for the user to see. It only ever goes forward. */
data class ReadingProgress(
    val steps: List<ReadingStep>,
    val current: ReadingStep = steps.first(),
    /** Something the user typed or said, rather than a document. */
    val isNote: Boolean = false,
    val name: String? = null,
    /** How many are read together; 0 when it's only text. */
    val documents: Int = 1,
    /** Its place among those that are read one after the other. */
    val file: Int = 1,
    val files: Int = 1,
    val part: Int = 1,
    val parts: Int = 1,
    /** How much of the [current] step is done, where that can be counted. */
    val percent: Int? = null,
    val sent: SentToGemini = SentToGemini.Nothing
) {
    fun isDone(step: ReadingStep) = steps.indexOf(step) < steps.indexOf(current)

    /** Goes on to [step]. It stays as it is when it's there already, or past it. */
    fun at(step: ReadingStep): ReadingProgress =
        if (steps.indexOf(step) <= steps.indexOf(current)) this else moved(step)

    private fun moved(step: ReadingStep) = copy(current = step, part = 1, parts = 1, percent = null)

    /** The phone read some more in [step]. Lines are read side by side, so it may come late. */
    fun reading(step: ReadingStep, share: ReadShare): ReadingProgress {
        val now = at(step)
        val done = share.ofAll?.let { (it * 100).toInt().coerceIn(0, 100) }
        val isLate = now.current != step || share.part + 1 < now.part ||
            (now.percent != null && (done == null || done < now.percent))
        return if (isLate) {
            now
        } else {
            now.copy(part = share.part + 1, parts = share.parts, percent = done)
        }
    }

    /** Also has [more], which weren't known to be needed. */
    fun adding(vararg more: ReadingStep) = copy(steps = (steps + more).distinct().sorted())

    /** Something else is done with the same document, in these [steps]. */
    fun startingOver(steps: List<ReadingStep>) = copy(steps = steps).moved(steps.first())

    fun sending(what: SentToGemini) =
        adding(ReadingStep.Gemini).at(ReadingStep.Gemini).copy(sent = what)
}

/** Shows where one reading at a time is. What still comes from an earlier one is ignored. */
class ReadingBoard {
    private val shown = MutableStateFlow<ReadingProgress?>(null)
    val progress: StateFlow<ReadingProgress?> = shown.asStateFlow()
    private var latest: Reading? = null

    @Synchronized
    fun start(first: ReadingProgress): Reading {
        shown.value = first
        return Reading().also { latest = it }
    }

    @Synchronized
    fun stop() {
        latest = null
        shown.value = null
    }

    @Synchronized
    private fun change(by: Reading, change: (ReadingProgress) -> ReadingProgress) {
        if (by === latest) shown.update { it?.let(change) }
    }

    /** Tells how it goes, from any thread. */
    inner class Reading {
        fun change(change: (ReadingProgress) -> ReadingProgress) = change(this, change)
    }
}
