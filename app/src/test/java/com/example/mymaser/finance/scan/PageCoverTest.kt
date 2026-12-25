package com.example.mymaser.finance.scan

import com.example.mymaser.finance.StatementImport
import org.junit.Assert.assertEquals
import org.junit.Test

private const val CLOSE = 0.01f

class PageCoverTest {
    private val page = PageSize(1_000f, 2_000f)
    private val view = PageSize(600f, 800f)

    @Test
    fun `a page fits the screen, and is in its middle`() {
        assertEquals(PagePlace(100f, 0f, 400f), placeOf(page, view, PageZoom()))
    }

    @Test
    fun `a finger's place on the page is the same however far it's zoomed`() {
        val at = placeOf(page, view, PageZoom()).toPage(300f, 200f)
        assertEquals(PagePoint(0.5f, 0.5f), at)
        val zoom = PageZoom().changed(3f, 300f, 200f, 0f, 0f, page, view)
        val zoomed = placeOf(page, view, zoom).toPage(300f, 200f)
        assertEquals(at.x, zoomed.x, CLOSE)
        assertEquals(at.y, zoomed.y, CLOSE)
    }

    @Test
    fun `a page can't be moved out of sight or made smaller than the screen`() {
        val moved = PageZoom().changed(1f, 0f, 0f, 5_000f, -5_000f, page, view)
        assertEquals(placeOf(page, view, PageZoom()), placeOf(page, view, moved))
        val zoomed = PageZoom().changed(3f, 300f, 400f, 5_000f, 5_000f, page, view)
        // Its left and top edges are at those of the screen.
        assertEquals(PagePlace(0f, 0f, 1_200f), placeOf(page, view, zoomed))
        assertEquals(1f, zoomed.changed(0.1f, 0f, 0f, 0f, 0f, page, view).scale)
        assertEquals(MAX_ZOOM, zoomed.changed(9f, 0f, 0f, 0f, 0f, page, view).scale)
    }

    @Test
    fun `what's covered is of its own page, and the last of it is undone first`() {
        fun cover(at: Float) = PageCover(listOf(PagePoint(at, at)), 0.1f)
        val pages = List(2) { ScanPage(ByteArray(0)) }
        val shown = StatementImport.Covering(pages, "").covering(1, cover(1f))
            .covering(0, cover(2f)).covering(1, cover(3f))
        assertEquals(listOf(listOf(cover(2f)), listOf(cover(1f), cover(3f))), shown.covers)
        val undone = shown.uncovering(1).uncovering(0).uncovering(0)
        assertEquals(listOf(emptyList(), listOf(cover(1f))), undone.covers)
    }
}
