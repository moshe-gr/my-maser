package com.example.mymaser.finance

import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatementFileTest {
    private val read = mutableListOf<Int>()

    private fun pagesOf(count: Int, unreadable: Int? = null) = runBlocking {
        photosAsPages(List(count) { it }) { photo ->
            read += photo
            byteArrayOf(photo.toByte()).takeIf { photo != unreadable }
        }
    }

    private fun inOrder(vararg names: String?) = inOrderOfNames(names.map { it to it })

    @Test
    fun `photos picked together are the pages of one statement`() {
        val file = pagesOf(MAX_SCAN_PAGES)!!
        assertEquals(List(MAX_SCAN_PAGES) { it.toByte() }, file.parts.map { it.single() })
        assertEquals(MAX_SCAN_PAGES, file.photos)
    }

    @Test
    fun `a photo that can't be read fails the statement, which would miss a page`() {
        assertNull(pagesOf(3, unreadable = 1))
    }

    @Test
    fun `too many photos are counted without reading them all`() {
        assertEquals(MAX_SCAN_PAGES + 5, pagesOf(MAX_SCAN_PAGES + 5)!!.photos)
        assertEquals(listOf(0), read)
    }

    @Test
    fun `photos go by their names, and numbers in them count as numbers`() {
        assertEquals(
            listOf("page 1.jpg", "Page 2.jpg", "page 10.jpg"),
            inOrder("page 10.jpg", "Page 2.jpg", "page 1.jpg")
        )
        val camera = listOf(
            "IMG_20261201_095959.jpg",
            "IMG_20261201_100001.jpg",
            "IMG_20261201_100001(1).jpg",
            "IMG_20261201_100130.jpg"
        )
        assertEquals(camera, inOrder(*camera.reversed().toTypedArray()))
        // Longer than any whole number type.
        val long = listOf("9".repeat(30), "1" + "0".repeat(30))
        assertEquals(long, inOrder(*long.reversed().toTypedArray()))
    }

    @Test
    fun `photos stay in the order they were picked when a name is missing or the same`() {
        assertEquals(listOf("2.jpg", null, "1.jpg"), inOrder("2.jpg", null, "1.jpg"))
        val same = listOf("a.jpg" to 1, "a.jpg" to 2)
        assertEquals(listOf(1, 2), inOrderOfNames(same.map { it.second to it.first }))
    }
}
