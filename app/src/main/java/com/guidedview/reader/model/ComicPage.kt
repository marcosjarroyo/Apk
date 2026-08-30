package com.guidedview.reader.model

import com.guidedview.reader.detection.Panel

/** Where a page's bytes come from -- lets pages stay lightweight until actually decoded. */
sealed class PageSource {
    data class CbzEntry(val zipPath: android.net.Uri, val entryName: String) : PageSource()
    data class CbrEntry(val rarPath: android.net.Uri, val entryName: String) : PageSource()
    data class PdfPage(val pdfPath: android.net.Uri, val pageIndex: Int) : PageSource()
}

/** One physical page of the comic. Dimensions are 0 until first decoded. */
data class ComicPage(
    val index: Int,
    val source: PageSource,
    var width: Int = 0,
    var height: Int = 0
)

enum class ReaderMode { GUIDED, FULL_PAGE }

/** One entry in the flat, swipeable reading sequence. panelIndex == -1 means "show the full page". */
data class VirtualPage(
    val pageIndex: Int,
    val panelIndex: Int
)

/** Everything needed to render the currently-displayed VirtualPage. */
data class RenderTarget(
    val pageIndex: Int,
    val panelIndex: Int,
    val box: Panel,          // region of the full-res page bitmap to draw, in source pixels
    val totalPanelsOnPage: Int
)
