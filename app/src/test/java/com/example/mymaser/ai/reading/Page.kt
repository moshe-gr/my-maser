package com.example.mymaser.ai.reading

import com.example.mymaser.document.PdfGlyph

private const val LETTER = 5f
private const val SPACE = 2.5f

/** Lays text out as a PDF does: each letter at its place, Hebrew from right to left. */
internal class Page {
    val glyphs = mutableListOf<PdfGlyph>()

    private fun widthOf(text: String) = text.sumOf { (if (it == ' ') SPACE else LETTER).toDouble() }

    fun left(page: Int, y: Float, x: Float, text: String) {
        var at = x
        text.asPrinted().forEach {
            if (it != ' ') glyphs += PdfGlyph(page, at, y, LETTER, it.toString())
            at += if (it == ' ') SPACE else LETTER
        }
    }

    fun right(page: Int, y: Float, x: Float, text: String) =
        left(page, y, x - widthOf(text).toFloat(), text)

    fun center(page: Int, y: Float, x: Float, text: String) =
        left(page, y, x - widthOf(text).toFloat() / 2, text)

    private fun String.asPrinted(): String {
        if (none { it in 'א'..'ת' }) return this
        return reversed().replace(Regex("\\d[\\d.,/]*\\d")) { it.value.reversed() }
            .map {
                if (it == '(') {
                    ')'
                } else if (it == ')') {
                    '('
                } else {
                    it
                }
            }.joinToString("")
    }
}
