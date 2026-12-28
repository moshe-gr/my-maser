package com.example.mymaser.document.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.example.mymaser.document.PdfGlyph
import java.nio.FloatBuffer
import org.json.JSONArray

/** Finds and reads the text of a page's picture. */
internal interface TextModels {
    /** Where there is text on [page]. */
    fun find(page: GrayImage): TextMap

    /** What's printed on [line], a single one. */
    fun read(line: GrayImage): LineScores

    /** What the scores of [read] are of, in their order. */
    val alphabet: String
}

/** The model isn't to be trusted with a line it's less sure of than this, by its own makers. */
private const val SURE_LINE = 0.932

/**
 * Everything printed on [page], the [index]-th, as if it was in a PDF. [checkActive] is called
 * before each line, to throw when it isn't needed any more.
 */
internal fun TextModels.glyphsOn(
    page: GrayImage,
    index: Int,
    checkActive: () -> Unit = {}
): List<PdfGlyph> {
    checkActive()
    val map = find(page.forFinder())
    val read = textPieces(map, page.width, page.height).map { piece ->
        checkActive()
        val cut = page.cut(piece)
        val characters = trusted(charactersOf(read(cut.image.forReader()), alphabet))
        ReadPiece(
            piece,
            characters.map { character ->
                val [x, y] = cut.onPage(character.place)
                PlacedCharacter(character.text, x, y, character.sureness)
            }
        )
    }
    return glyphsOf(index, read)
}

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
internal class OnnxTextModels(finder: ByteArray, reader: ByteArray) :
    TextModels,
    AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()

    // Has to stay open for as long as the sessions made with it.
    private val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(THREADS) }
    private val finderSession = environment.createSession(finder, options)
    private val readerSession = environment.createSession(reader, options)

    /** The model carries it as a JSON list of single characters. */
    override val alphabet: String =
        JSONArray(readerSession.metadata.customMetadata.getValue(ALPHABET)).let { letters ->
            (0 until letters.length()).joinToString("") { letters.getString(it) }
        }

    override fun find(page: GrayImage): TextMap {
        val size = page.shades.size
        // The model wants blue, green and red apart, which are the same in shades of gray.
        val colors = FloatArray(size * MEANS.size) {
            (page.shades[it % size] / WHITE - MEANS[it / size]) / SPREADS[it / size]
        }
        val found = finderSession.run(colors, MEANS.size, page)
        return TextMap(page.width, page.height, found)
    }

    override fun read(line: GrayImage): LineScores {
        val ink = FloatArray(line.shades.size) { 1 - line.shades[it] / WHITE }
        val scores = readerSession.run(ink, 1, line)
        return LineScores(scores.size / (alphabet.length + 1), scores)
    }

    private fun OrtSession.run(values: FloatArray, colors: Int, image: GrayImage): FloatArray {
        val shape = longArrayOf(1, colors.toLong(), image.height.toLong(), image.width.toLong())
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape).use { input ->
            run(mapOf(inputNames.single() to input)).use { result ->
                val output = (result[0] as OnnxTensor).floatBuffer
                FloatArray(output.remaining()).also(output::get)
            }
        }
    }

    override fun close() {
        readerSession.close()
        finderSession.close()
        options.close()
    }

    private companion object {
        const val ALPHABET = "heocr.crnn.alphabet"

        /** More would only heat the phone: the fast cores are few. */
        const val THREADS = 4

        /** What the finder's pictures were evened out by when it learned. */
        val MEANS = floatArrayOf(0.485f, 0.456f, 0.406f)
        val SPREADS = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
