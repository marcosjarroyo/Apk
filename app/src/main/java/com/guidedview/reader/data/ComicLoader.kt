package com.guidedview.reader.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.github.junrar.Archive
import com.guidedview.reader.model.ComicPage
import com.guidedview.reader.model.PageSource
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Caps how large a decoded page bitmap can be (long edge, px). Real comic
 * scans are routinely 3000-6000px on the long edge -- far more than any
 * e-reader screen can use, and holding many of those in memory at once is
 * exactly what causes OOM crashes on large (~200MB) books. See README.txt
 * "Why the resolution cap".
 */
const val MAX_DECODE_DIM = 2400

private val IMAGE_EXT = Regex(""".*\.(jpe?g|png|webp|gif|bmp)$""", RegexOption.IGNORE_CASE)

sealed class LoadResult {
    data class Success(val pages: List<ComicPage>) : LoadResult()
    data class Failure(val reason: String, val detail: String? = null) : LoadResult()
}

object ComicLoader {

    /**
     * Lists the pages of a comic WITHOUT decoding any bitmaps -- this is what
     * makes opening a huge file feel instant. Actual pixel decoding happens
     * later, on demand, via [decodePage].
     */
    fun list(context: Context, uri: Uri, fileName: String): LoadResult {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".pdf") -> listPdf(context, uri)
            lower.endsWith(".cbz") || lower.endsWith(".zip") -> listCbz(context, uri)
            lower.endsWith(".cbr") || lower.endsWith(".rar") -> listCbr(context, uri)
            else -> LoadResult.Failure(
                "FORMAT_UNKNOWN",
                "No reconozco la extensión de \"$fileName\". Usá CBZ, CBR o PDF."
            )
        }
    }

    private fun listCbz(context: Context, uri: Uri): LoadResult {
        val names = mutableListOf<String>()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && IMAGE_EXT.matches(entry.name) && !entry.name.contains("__MACOSX")) {
                            names.add(entry.name)
                        }
                        entry = zip.nextEntry
                    }
                }
            } ?: return LoadResult.Failure("IO_ERROR", "No pude abrir el archivo.")
        } catch (e: Exception) {
            return LoadResult.Failure("ZIP_ERROR", e.message)
        }
        if (names.isEmpty()) return LoadResult.Failure("EMPTY", "No encontré imágenes adentro del CBZ.")
        names.sortWith(naturalOrderComparator())
        val pages = names.mapIndexed { i, name -> ComicPage(i, PageSource.CbzEntry(uri, name)) }
        return LoadResult.Success(pages)
    }

    private fun listCbr(context: Context, uri: Uri): LoadResult {
        val names = mutableListOf<String>()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                Archive(input).use { archive ->
                    // HARD LIMITATION, not a corner case: Junrar (this library)
                    // supports RAR4 and earlier ONLY. It has NO RAR5 support at
                    // all (confirmed against the library's own documentation --
                    // this is not "partial", it is a flat cut). RAR5 has been
                    // WinRAR's default output format since 2013, so a real
                    // fraction of "modern" .cbr files WILL fail here. There is
                    // no good pure-Java/Kotlin RAR5 decoder to swap in -- every
                    // option either wraps a native `unrar` binary (licensing +
                    // per-ABI packaging burden) or is itself incomplete. See
                    // README.txt "Known limitations: CBR / RAR5" for the
                    // reliable workaround (convert to CBZ).
                    for (header in archive.fileHeaders) {
                        if (!header.isDirectory && IMAGE_EXT.matches(header.fileNameString)) {
                            names.add(header.fileNameString)
                        }
                    }
                }
            } ?: return LoadResult.Failure("IO_ERROR", "No pude abrir el archivo.")
        } catch (e: Exception) {
            return LoadResult.Failure(
                "RAR_ERROR",
                "Este .cbr no se pudo leer (${e.message}). La causa más probable: " +
                    "es un RAR5 (el formato por defecto de WinRAR desde 2013), y esta app " +
                    "solo lee RAR4 y anteriores -- no es un bug puntual, es un límite real " +
                    "de la librería. Convertilo a CBZ (ver README.txt) y va a andar seguro."
            )
        }
        if (names.isEmpty()) return LoadResult.Failure("EMPTY", "No encontré imágenes adentro del CBR.")
        names.sortWith(naturalOrderComparator())
        val pages = names.mapIndexed { i, name -> ComicPage(i, PageSource.CbrEntry(uri, name)) }
        return LoadResult.Success(pages)
    }

    private fun listPdf(context: Context, uri: Uri): LoadResult {
        return try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return LoadResult.Failure("IO_ERROR", "No pude abrir el archivo.")
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                if (count == 0) return LoadResult.Failure("EMPTY", "El PDF no tiene páginas.")
                val pages = (0 until count).map { i -> ComicPage(i, PageSource.PdfPage(uri, i)) }
                LoadResult.Success(pages)
            }
        } catch (e: Exception) {
            LoadResult.Failure("PDF_ERROR", e.message)
        }
    }

    /**
     * Decodes ONE page to a full-resolution (capped) Bitmap. Call this lazily,
     * only for the page(s) currently needed -- see ReaderViewModel's small
     * LRU cache, which is what actually keeps a 200MB book from exhausting
     * memory (the resolution cap alone is not enough for very long books).
     */
    fun decodePage(context: Context, source: PageSource): Bitmap? {
        return when (source) {
            is PageSource.CbzEntry -> decodeCbzEntry(context, source)
            is PageSource.CbrEntry -> decodeCbrEntry(context, source)
            is PageSource.PdfPage -> decodePdfPage(context, source)
        }
    }

    private fun decodeCbzEntry(context: Context, src: PageSource.CbzEntry): Bitmap? {
        context.contentResolver.openInputStream(src.zipPath)?.use { input ->
            ZipInputStream(input).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (entry.name == src.entryName) {
                        val bytes = zip.readBytes()
                        return decodeCappedBitmap(bytes)
                    }
                    entry = zip.nextEntry
                }
            }
        }
        return null
    }

    private fun decodeCbrEntry(context: Context, src: PageSource.CbrEntry): Bitmap? {
        context.contentResolver.openInputStream(src.rarPath)?.use { input ->
            Archive(input).use { archive ->
                for (header in archive.fileHeaders) {
                    if (header.fileNameString == src.entryName) {
                        val out = ByteArrayOutputStream()
                        archive.extractFile(header, out)
                        return decodeCappedBitmap(out.toByteArray())
                    }
                }
            }
        }
        return null
    }

    private fun decodePdfPage(context: Context, src: PageSource.PdfPage): Bitmap? {
        val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(src.pdfPath, "r") ?: return null
        pfd.use {
            PdfRenderer(it).use { renderer ->
                renderer.openPage(src.pageIndex).use { page ->
                    val targetW = MAX_DECODE_DIM
                    val scale = (targetW.toFloat() / page.width).coerceAtMost(3f).coerceAtLeast(1f)
                    val w = Math.round(page.width * scale)
                    val h = Math.round(page.height * scale)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    // white background -- PDF pages can have transparent areas
                    val canvas = android.graphics.Canvas(bmp)
                    canvas.drawColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }

    /** Decodes an image byte array to a Bitmap capped at [MAX_DECODE_DIM] on the long edge. */
    private fun decodeCappedBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / sampleSize > MAX_DECODE_DIM * 2) sampleSize *= 2 // coarse pre-downsample, cheap

        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null

        // fine downsample to exactly MAX_DECODE_DIM if the coarse pass overshot
        val scale = MAX_DECODE_DIM.toFloat() / maxOf(decoded.width, decoded.height)
        if (scale >= 1f) return decoded
        val w = maxOf(1, Math.round(decoded.width * scale))
        val h = maxOf(1, Math.round(decoded.height * scale))
        val resized = Bitmap.createScaledBitmap(decoded, w, h, true)
        if (resized !== decoded) decoded.recycle()
        return resized
    }

    /** "page2.jpg" sorts before "page10.jpg" -- plain string sort gets this wrong. */
    private fun naturalOrderComparator(): Comparator<String> = Comparator { a, b ->
        val ax = splitNatural(a); val bx = splitNatural(b)
        var i = 0
        while (i < ax.size && i < bx.size) {
            val cmp = if (ax[i].first != null && bx[i].first != null) {
                ax[i].first!!.compareTo(bx[i].first!!)
            } else {
                ax[i].second.compareTo(bx[i].second)
            }
            if (cmp != 0) return@Comparator cmp
            i++
        }
        ax.size - bx.size
    }

    private fun splitNatural(s: String): List<Pair<Long?, String>> {
        val regex = Regex("""(\d+)|(\D+)""")
        return regex.findAll(s).map { m ->
            val numPart = m.groupValues[1]
            if (numPart.isNotEmpty()) numPart.toLongOrNull() to numPart else null to m.groupValues[2]
        }.toList()
    }
}
