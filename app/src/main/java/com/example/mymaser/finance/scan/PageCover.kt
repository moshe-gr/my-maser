package com.example.mymaser.finance.scan

/** A place on a page, where 1 is the page's width both across and down. */
data class PagePoint(val x: Float, val y: Float)

/** A line the user drew over what isn't to be seen, [width] wide in the same measure. */
data class PageCover(val points: List<PagePoint>, val width: Float)

/** Where a page is drawn on the screen, in pixels. */
internal data class PagePlace(val left: Float, val top: Float, val width: Float) {
    fun toPage(x: Float, y: Float) = PagePoint((x - left) / width, (y - top) / width)
}

/** How far the user zoomed in, and moved the page from the middle. */
internal data class PageZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f)

internal const val MAX_ZOOM = 6f

/** Width and height, of the screen's part for the page or of the page itself. */
internal data class PageSize(val width: Float, val height: Float)

/** [page] as large as fits in [view], then as [zoom] says, but never moved out of sight. */
internal fun placeOf(page: PageSize, view: PageSize, zoom: PageZoom): PagePlace {
    val scale = minOf(view.width / page.width, view.height / page.height) * zoom.scale
    val inSight = zoom.inSight(page, view)
    return PagePlace(
        left = (view.width - page.width * scale) / 2 + inSight.x,
        top = (view.height - page.height * scale) / 2 + inSight.y,
        width = page.width * scale
    )
}

/** The same, moved no further than the page's edges. */
internal fun PageZoom.inSight(page: PageSize, view: PageSize): PageZoom {
    val drawn = minOf(view.width / page.width, view.height / page.height) * scale
    val sideways = maxOf(0f, (page.width * drawn - view.width) / 2)
    val upright = maxOf(0f, (page.height * drawn - view.height) / 2)
    return copy(x = x.coerceIn(-sideways, sideways), y = y.coerceIn(-upright, upright))
}

/**
 * Zoomed by [by] around the point ([atX], [atY]) of [view], which stays under the fingers, and moved
 * along with them.
 */
internal fun PageZoom.changed(
    by: Float,
    atX: Float,
    atY: Float,
    movedX: Float,
    movedY: Float,
    page: PageSize,
    view: PageSize
): PageZoom {
    val scaled = (scale * by).coerceIn(1f, MAX_ZOOM)
    val change = scaled / scale
    val fromMiddleX = atX - view.width / 2
    val fromMiddleY = atY - view.height / 2
    return PageZoom(
        scale = scaled,
        x = fromMiddleX - (fromMiddleX - x) * change + movedX,
        y = fromMiddleY - (fromMiddleY - y) * change + movedY
    ).inSight(page, view)
}
