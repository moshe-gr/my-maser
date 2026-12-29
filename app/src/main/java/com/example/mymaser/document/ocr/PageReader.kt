package com.example.mymaser.document.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.example.mymaser.document.PdfGlyph
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray

/** Finds and reads the text of a page's picture. */
internal interface TextModels {
    /** Where there is text on [page]. */
    fun find(page: GrayImage): TextMap

    /** What's printed on [line], a single one. Several may be read at once. */
    fun read(line: GrayImage): LineScores

    /** What the scores of [read] are of, in their order. */
    val alphabet: String
}

/** The model isn't to be trusted with a line it's less sure of than this, by its own makers. */
private const val SURE_LINE = 0.932

/** More would only heat the phone: the fast cores are few. */
private const val THREADS = 4

/**
 * Everything printed on [page], the [index]-th, as if it was in a PDF. It stops at the next line
 * when it isn't needed any more. [onRead] is told the share of its lines that were read so far,
 * from several threads.
 */
internal suspend fun TextModels.glyphsOn(
    page: GrayImage,
    index: Int,
    onRead: (Float) -> Unit = {}
): List<PdfGlyph> {
    val upright = upright(page)
    val rest = upright.pieces.filterNot { it in upright.read }
    val done = AtomicInteger(upright.read.size)

    fun tell(lines: Int) = onRead(lines.toFloat() / upright.pieces.size)
    if (rest.isNotEmpty()) tell(done.get())
    val read = upright.read +
        rest.zip(readEach(upright.image, rest) { tell(done.incrementAndGet()) })
    return glyphsOf(index, upright.pieces.map { read.getValue(it).asPlaced })
}

/** A piece of text as the reader reads it: how [sureness] goes on the whole, and what to take. */
private class ReadLine(val sureness: Double, val asPlaced: ReadPiece)

private suspend fun TextModels.readEach(
    page: GrayImage,
    pieces: List<TextPiece>,
    onRead: () -> Unit = {}
): List<ReadLine> = coroutineScope {
    val lines = Dispatchers.Default.limitedParallelism(THREADS)
    pieces.map { piece -> async(lines) { read(page, piece).also { onRead() } } }.awaitAll()
}

private fun TextModels.read(page: GrayImage, piece: TextPiece): ReadLine {
    val cut = page.cut(piece)
    val characters = charactersOf(read(cut.image.forReader()), alphabet)
    val placed = trusted(characters).map { character ->
        val [x, y] = cut.onPage(character.place)
        PlacedCharacter(character.text, x, y, character.sureness)
    }
    return ReadLine(
        if (characters.isEmpty()) 0.0 else characters.map { it.sureness }.average(),
        ReadPiece(piece, placed, isUnread = placed.isEmpty(), isBlank = characters.isEmpty())
    )
}

private suspend fun TextModels.piecesOn(page: GrayImage): List<TextPiece> {
    currentCoroutineContext().ensureActive()
    return textPieces(find(page.forFinder()), page.width, page.height)
}

/** A page the right way up, with its pieces of text and those that were [read] to tell the way. */
private class UprightPage(
    val image: GrayImage,
    val pieces: List<TextPiece>,
    val read: Map<TextPiece, ReadLine>
)

/** How many times as long one way as the other text is, at the least. */
private const val LONGER = 1.5f

/** The longest lines of a page, which tell which way up it is. */
private const val WAY_LINES = 6

/** Photos come as the phone was held, and people scan sheets any way around. */
private suspend fun TextModels.upright(page: GrayImage): UprightPage {
    val given = piecesOn(page)
    val level = given.filter { it.width > LONGER * it.height }.sumOf { it.width.toInt() }
    val standing = given.filter { it.height > LONGER * it.width }.sumOf { it.height.toInt() }
    val lying = if (standing > level) page.turned() else page
    val pieces = if (standing > level) piecesOn(lying) else given
    val longest = pieces.sortedByDescending { it.width }.take(WAY_LINES)
    val asIs = readEach(lying, longest)
    // Upside down, hardly any line reads as well as this.
    if (longest.isEmpty() || asIs.sureness() >= SURE_LINE) {
        return UprightPage(lying, pieces, longest.zip(asIs).toMap())
    }
    val turned = lying.upsideDown()
    val overturned = longest.map { it.upsideDown(lying) }
    val again = readEach(turned, overturned)
    return if (again.sureness() > asIs.sureness()) {
        UprightPage(turned, pieces.map { it.upsideDown(lying) }, overturned.zip(again).toMap())
    } else {
        UprightPage(lying, pieces, longest.zip(asIs).toMap())
    }
}

private fun List<ReadLine>.sureness(): Double = map { it.sureness }.average()

/**
 * What to take of a line. One read badly may be a stain, so it's left out, unless there are digits
 * in it: an amount has to be seen to be missing, so none of them counts as read.
 */
internal fun trusted(line: List<LineCharacter>): List<LineCharacter> = when {
    line.isEmpty() || line.map { it.sureness }.average() >= SURE_LINE -> line
    line.none { it.text.isDigit() } -> emptyList()
    else -> line.map { if (it.text.isDigit()) it.copy(sureness = 0f) else it }
}

/** The two models, run by ONNX Runtime on the phone's processor. Nothing leaves the phone. */
internal class OnnxTextModels private constructor(
    private val environment: OrtEnvironment,
    private val finder: OrtSession,
    private val reader: OrtSession,
    private val opened: Opened
) : TextModels,
    AutoCloseable by opened {

    /** The model carries it as a JSON list of single characters. */
    override val alphabet: String =
        JSONArray(reader.metadata.customMetadata.getValue(ALPHABET)).let { letters ->
            (0 until letters.length()).joinToString("") { letters.getString(it) }
        }

    override fun find(page: GrayImage): TextMap {
        val size = page.shades.size
        // The model wants blue, green and red apart, which are the same in shades of gray.
        val found = finder.run(MEANS.size, page) {
            (page.shades[it % size] / WHITE - MEANS[it / size]) / SPREADS[it / size]
        }
        return TextMap(page.width, page.height, found)
    }

    override fun read(line: GrayImage): LineScores {
        val scores = reader.run(1, line) { 1 - line.shades[it] / WHITE }
        return LineScores(scores.size / (alphabet.length + 1), scores)
    }

    private inline fun OrtSession.run(
        colors: Int,
        image: GrayImage,
        value: (Int) -> Float
    ): FloatArray {
        val shape = longArrayOf(1, colors.toLong(), image.height.toLong(), image.width.toLong())
        val size = colors * image.shades.size
        // The model reads it as it is here; from an array it would be copied first.
        val values = ByteBuffer.allocateDirect(size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (index in 0 until size) values.put(index, value(index))
        return OnnxTensor.createTensor(environment, values, shape).use { input ->
            run(mapOf(inputNames.single() to input)).use { result ->
                val output = (result[0] as OnnxTensor).floatBuffer
                FloatArray(output.remaining()).also(output::get)
            }
        }
    }

    companion object {
        private const val ALPHABET = "heocr.crnn.alphabet"

        /** What the finder's pictures were evened out by when it learned. */
        private val MEANS = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val SPREADS = floatArrayOf(0.229f, 0.224f, 0.225f)

        fun open(finder: ByteArray, reader: ByteArray): OnnxTextModels = opening {
            val environment = OrtEnvironment.getEnvironment()
            // Have to stay open for as long as the sessions made with them.
            val finding = keep(OrtSession.SessionOptions()).apply {
                setIntraOpNumThreads(THREADS)
                // It would hold on to all that a page takes, which is a lot, until it's closed.
                setMemoryPatternOptimization(false)
                setCPUArenaAllocator(false)
            }
            // Lines are short, so several of them at once are faster than each on several threads.
            val reading = keep(OrtSession.SessionOptions()).apply { setIntraOpNumThreads(1) }
            OnnxTextModels(
                environment,
                keep(environment.createSession(finder, finding)),
                keep(environment.createSession(reader, reading)),
                opened = this
            )
        }
    }
}

/** What was opened, to be closed together: the last one first. */
internal class Opened : AutoCloseable {
    private val all = ArrayDeque<AutoCloseable>()

    fun <T : AutoCloseable> keep(one: T): T = one.also(all::addLast)

    override fun close() {
        while (all.isNotEmpty()) all.removeLast().close()
    }
}

/** What [open] makes. When it fails, what it had opened by then is closed. */
internal inline fun <T> opening(open: Opened.() -> T): T {
    val opened = Opened()
    var isOpen = false
    try {
        return opened.open().also { isOpen = true }
    } finally {
        if (!isOpen) opened.close()
    }
}
