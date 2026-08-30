package com.guidedview.reader.detection

/**
 * Real panel boundary in source-image pixel coordinates.
 * score is a heuristic "cut clarity" indicator (0..1), not a trained-model
 * confidence -- see PanelDetector KDoc for why.
 */
data class Panel(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val score: Float
)

enum class ReadingOrder { LTR, RTL }

/**
 * Gutter-based recursive panel detector (classical computer vision, no ML).
 *
 * Ported line-for-line from the browser demo (guided-view-demo.html) at the
 * point where it had: deskew correction, the caption-box/blinds density
 * veto, the sparse-splash trim fix, and a degenerate-box safety net. It does
 * NOT include the later "connected components" alternate method or the
 * text-page heuristic -- those were tried and explicitly rolled back in the
 * web demo, so this port matches that same decision. See README.txt.
 *
 * Deliberate, load-bearing design choices (do not "simplify" these away):
 *
 * 1. Local-detail (gradient) classification instead of "distance from one
 *    global background color". A gutter or panel border is visually FLAT --
 *    no lines, no texture -- regardless of whether that flat area is white,
 *    black, or any other color.
 * 2. Nearest-neighbor downscaling for the analysis copy, not bilinear.
 *    Bilinear resampling blurs thin gutters until they read as "content".
 * 3. A minimum CONTENT DENSITY check on both sides of every candidate cut,
 *    so a caption/speech box on a plain background doesn't get carved off
 *    as its own fake panel.
 * 4. A small-angle deskew search (probe a handful of rotations on a cheap
 *    downsampled copy, keep whichever gives the cleanest gutter) for scans
 *    or photos of a physical page that came in slightly tilted -- straight
 *    horizontal/vertical scanning otherwise misses a tilted gutter entirely.
 * 5. A sparse-content trim guard: below a density floor, don't tightly crop
 *    to the bounding box of the few content pixels found -- a splash page
 *    that's mostly deliberate dark negative space around one bright detail
 *    should stay whole, not get cropped down to just that detail.
 * 6. A minimum size ("sliver") floor on the final panel list.
 * 7. A degenerate-box sanity clamp: if a box ever comes out with nonsense
 *    dimensions (NaN, zero, negative, or absurdly tiny/out-of-bounds), it is
 *    replaced by the whole page rather than reaching the renderer broken.
 *    Added after a real (not fully root-caused) bad-box sighting following
 *    a deskew-affected rescan in the web demo -- see README.txt.
 *
 * Known, architectural limits (confirmed against real comic pages, not
 * hypothetical): this method can only ever produce a PARTITION of the page
 * (regions that never overlap and never touch each other's interior). It
 * cannot represent panels that bleed into / touch each other with no gutter,
 * or one panel nested inside / overlapping another. Those require a trained
 * instance-segmentation model (SAM / YOLO-seg / MAGI-style), not a
 * geometry-only detector.
 */
object PanelDetector {

    /** Tunable knobs -- exposed to the UI as "detector sensitivity" etc. */
    data class Config(
        /** Local gradient magnitude above which a pixel counts as "content". */
        val sensitivity: Int = 26,
        /** Cap on the analysis copy's long edge, in pixels. */
        val analysisMaxDim: Int = 1300,
        /** Minimum content-pixel density required on EACH side of a cut. */
        val minRegionDensity: Float = 0.045f
    )

    /**
     * @param width, height   full-resolution source image dimensions
     * @param grayscale       full-resolution luminance, length == width*height,
     *                        one byte (0..255) per pixel, row-major
     * @param readingOrder    LTR or RTL, affects left-to-right ordering within a row
     * @param forcedSingle    if true, skip detection entirely and return one panel
     *                        spanning the whole page (manual "treat as one panel")
     */
    fun detect(
        width: Int,
        height: Int,
        grayscale: ByteArray,
        readingOrder: ReadingOrder,
        config: Config = Config(),
        forcedSingle: Boolean = false
    ): List<Panel> {
        require(grayscale.size == width * height) {
            "grayscale array size ${grayscale.size} does not match ${width}x$height"
        }
        if (forcedSingle || width <= 0 || height <= 0) {
            return listOf(Panel(0, 0, width, height, 1.0f))
        }

        val sensitivity = config.sensitivity
        val deskewAngle = findDeskewAngle(grayscale, width, height, sensitivity)

        val scale = minOf(1.0, config.analysisMaxDim.toDouble() / maxOf(width, height))
        val aw = maxOf(1, Math.round(width * scale).toInt())
        val ah = maxOf(1, Math.round(height * scale).toInt())

        // Build the analysis grid -- nearest-neighbor downscale (KDoc point 2),
        // combined with the deskew rotation (KDoc point 4) in one sampling
        // pass when a correction angle was found. Off-canvas samples (after
        // rotation, the corners of a tilted page) are filled white, same as
        // the browser demo's white-filled rotated canvas.
        val gray = IntArray(aw * ah)
        if (deskewAngle == 0) {
            for (y in 0 until ah) {
                val sy = minOf(height - 1, (y / scale).toInt())
                val srcRow = sy * width
                val dstRow = y * aw
                for (x in 0 until aw) {
                    val sx = minOf(width - 1, (x / scale).toInt())
                    gray[dstRow + x] = grayscale[srcRow + sx].toInt() and 0xFF
                }
            }
        } else {
            val rad = -deskewAngle * Math.PI / 180.0
            val cos = Math.cos(rad); val sin = Math.sin(rad)
            val cx = aw / 2.0; val cy = ah / 2.0
            for (y in 0 until ah) {
                for (x in 0 until aw) {
                    val dx = x - cx; val dy = y - cy
                    val rx = cx + dx * cos - dy * sin
                    val ry = cy + dx * sin + dy * cos
                    val sx = (rx / scale).toInt()
                    val sy = (ry / scale).toInt()
                    gray[y * aw + x] = if (sx in 0 until width && sy in 0 until height) {
                        grayscale[sy * width + sx].toInt() and 0xFF
                    } else 255
                }
            }
        }

        // Local gradient magnitude (sum of |diff| to the 4 immediate neighbors).
        val grad = IntArray(aw * ah)
        for (y in 0 until ah) {
            for (x in 0 until aw) {
                val i = y * aw + x
                val gx = if (x in 1 until aw - 1) Math.abs(gray[i + 1] - gray[i - 1]) else 0
                val gy = if (y in 1 until ah - 1) Math.abs(gray[i + aw] - gray[i - aw]) else 0
                grad[i] = gx + gy
            }
        }

        val thresh = sensitivity
        fun isContent(idx: Int) = grad[idx] > thresh

        val minSlot = maxOf(10, Math.round(minOf(aw, ah) * 0.022).toInt())
        val minGutter = maxOf(2, Math.round(maxOf(aw, ah) * 0.004).toInt())
        val rowDensityLimit = 0.03
        val colDensityLimit = 0.03
        val maxDepth = 9
        // Below this density, don't trust a tight content-bbox trim (KDoc point 5).
        val sparseSkipTrim = 0.08

        data class Leaf(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val score: Float)
        val leaves = mutableListOf<Leaf>()

        fun rowFrac(y0: Int, y1: Int, x0: Int, x1: Int): DoubleArray {
            val w = x1 - x0
            val out = DoubleArray(y1 - y0)
            for (y in y0 until y1) {
                var c = 0
                val base = y * aw
                for (x in x0 until x1) if (isContent(base + x)) c++
                out[y - y0] = c.toDouble() / w
            }
            return out
        }

        fun colFrac(x0: Int, x1: Int, y0: Int, y1: Int): DoubleArray {
            val h = y1 - y0
            val out = DoubleArray(x1 - x0)
            for (x in x0 until x1) {
                var c = 0
                for (y in y0 until y1) if (isContent(y * aw + x)) c++
                out[x - x0] = c.toDouble() / h
            }
            return out
        }

        data class Band(val start: Int, val end: Int, val len: Int)

        fun bestBand(fracs: DoubleArray, limit: Double, minLen: Int, totalLen: Int): Band? {
            var best: Band? = null
            var runStart = -1
            val n = fracs.size
            for (i in 0..n) {
                val gutterHere = i < n && fracs[i] <= limit
                if (gutterHere && runStart == -1) runStart = i
                if ((!gutterHere || i == n) && runStart != -1) {
                    val runEnd = i
                    val len = runEnd - runStart
                    if (len >= minLen && runStart >= minSlot && (totalLen - runEnd) >= minSlot) {
                        val current = best
                        if (current == null || len > current.len) best = Band(runStart, runEnd, len)
                    }
                    runStart = -1
                }
            }
            return best
        }

        fun regionDensity(x0: Int, y0: Int, x1: Int, y1: Int): Double {
            var count = 0
            for (y in y0 until y1) {
                val base = y * aw
                for (x in x0 until x1) if (isContent(base + x)) count++
            }
            return count.toDouble() / ((x1 - x0) * (y1 - y0))
        }

        fun trimBox(x0: Int, y0: Int, x1: Int, y1: Int): Leaf? {
            var minX = x1; var minY = y1; var maxX = x0; var maxY = y0; var any = false; var count = 0
            for (y in y0 until y1) {
                val base = y * aw
                for (x in x0 until x1) {
                    if (isContent(base + x)) {
                        any = true; count++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (!any) return null
            val density = count.toDouble() / ((x1 - x0) * (y1 - y0))
            if (density < sparseSkipTrim) {
                // sparse and scattered -- likely intentional negative space
                // (splash with a small detail). Keep the full region instead
                // of cropping tight around just the bright bit.
                return Leaf(x0, y0, x1, y1, density.toFloat())
            }
            val marginX = maxOf(2, Math.round((x1 - x0) * 0.02).toInt())
            val marginY = maxOf(2, Math.round((y1 - y0) * 0.02).toInt())
            return Leaf(
                maxOf(x0, minX - marginX), maxOf(y0, minY - marginY),
                minOf(x1, maxX + 1 + marginX), minOf(y1, maxY + 1 + marginY),
                density.toFloat()
            )
        }

        fun split(x0: Int, y0: Int, x1: Int, y1: Int, depth: Int) {
            val w = x1 - x0
            val h = y1 - y0
            if (w < minSlot || h < minSlot || depth >= maxDepth) {
                trimBox(x0, y0, x1, y1)?.let { leaves.add(it) }
                return
            }
            val rf = rowFrac(y0, y1, x0, x1)
            val cf = colFrac(x0, x1, y0, y1)
            val hBand = bestBand(rf, rowDensityLimit, minGutter, h)
            val vBand = bestBand(cf, colDensityLimit, minGutter, w)
            val axis: Char
            val band: Band
            when {
                hBand != null && vBand != null -> {
                    if (hBand.len >= vBand.len) { axis = 'h'; band = hBand } else { axis = 'v'; band = vBand }
                }
                hBand != null -> { axis = 'h'; band = hBand }
                vBand != null -> { axis = 'v'; band = vBand }
                else -> {
                    trimBox(x0, y0, x1, y1)?.let { leaves.add(it) }
                    return
                }
            }

            val ax0: Int; val ay0: Int; val ax1: Int; val ay1: Int
            val bx0: Int; val by0: Int; val bx1: Int; val by1: Int
            if (axis == 'h') {
                val gy0 = y0 + band.start; val gy1 = y0 + band.end
                ax0 = x0; ay0 = y0; ax1 = x1; ay1 = gy0
                bx0 = x0; by0 = gy1; bx1 = x1; by1 = y1
            } else {
                val gx0 = x0 + band.start; val gx1 = x0 + band.end
                ax0 = x0; ay0 = y0; ax1 = gx0; ay1 = y1
                bx0 = gx1; by0 = y0; bx1 = x1; by1 = y1
            }

            val densA = regionDensity(ax0, ay0, ax1, ay1)
            val densB = regionDensity(bx0, by0, bx1, by1)
            if (densA < config.minRegionDensity || densB < config.minRegionDensity) {
                trimBox(x0, y0, x1, y1)?.let { leaves.add(it) }
                return
            }
            split(ax0, ay0, ax1, ay1, depth + 1)
            split(bx0, by0, bx1, by1, depth + 1)
        }

        split(0, 0, aw, ah, 0)

        if (leaves.isEmpty()) {
            return listOf(Panel(0, 0, width, height, 0.5f))
        }

        // Map each leaf back to full-res, UNROTATED source coordinates. If we
        // deskewed, a leaf's box is axis-aligned in the *rotated* analysis
        // grid -- its true shape in the original image is a tilted
        // rectangle. We can only crop axis-aligned rectangles, so we take
        // the bounding box of the 4 corners after rotating them back.
        // Deliberately a bit generous (includes a sliver of neighboring
        // gutter at the corners) rather than risking clipped content.
        fun mapLeafToSource(l: Leaf): Panel {
            if (deskewAngle == 0) {
                return Panel(
                    Math.round(l.x0 / scale).toInt(), Math.round(l.y0 / scale).toInt(),
                    Math.round((l.x1 - l.x0) / scale).toInt(), Math.round((l.y1 - l.y0) / scale).toInt(),
                    l.score
                )
            }
            val cx = aw / 2.0; val cy = ah / 2.0
            val rad = -deskewAngle * Math.PI / 180.0
            val cos = Math.cos(rad); val sin = Math.sin(rad)
            val corners = listOf(
                Pair(l.x0.toDouble(), l.y0.toDouble()), Pair(l.x1.toDouble(), l.y0.toDouble()),
                Pair(l.x0.toDouble(), l.y1.toDouble()), Pair(l.x1.toDouble(), l.y1.toDouble())
            )
            var minX = Double.POSITIVE_INFINITY; var minY = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
            for ((px, py) in corners) {
                val dx = px - cx; val dy = py - cy
                val rx = cx + dx * cos - dy * sin
                val ry = cy + dx * sin + dy * cos
                minX = minOf(minX, rx); maxX = maxOf(maxX, rx)
                minY = minOf(minY, ry); maxY = maxOf(maxY, ry)
            }
            minX = maxOf(0.0, minX); minY = maxOf(0.0, minY)
            maxX = minOf(aw.toDouble(), maxX); maxY = minOf(ah.toDouble(), maxY)
            return Panel(
                Math.round(minX / scale).toInt(), Math.round(minY / scale).toInt(),
                Math.round((maxX - minX) / scale).toInt(), Math.round((maxY - minY) / scale).toInt(),
                l.score
            )
        }

        var full = leaves.map { mapLeafToSource(it) }

        // Degenerate-box sanity clamp (KDoc point 7): never let a box with
        // nonsense dimensions reach the caller. If more than one leaf ends
        // up needing the fallback, keep only one whole-page instance rather
        // than showing the same fallback page repeated.
        val minSaneDim = minOf(width, height) * 0.02
        var fallbackSeen = false
        full = full.mapNotNull { p ->
            val bad = p.w < minSaneDim || p.h < minSaneDim ||
                p.x < -1 || p.y < -1 || p.x + p.w > width + 1 || p.y + p.h > height + 1
            if (bad) {
                if (fallbackSeen) null else { fallbackSeen = true; Panel(0, 0, width, height, 0.3f) }
            } else p
        }

        // Drop degenerate slivers (KDoc point 6).
        val sliverFloor = maxOf(width, height) * 0.035
        val filtered = full.filter { minOf(it.w, it.h) >= sliverFloor }
        if (filtered.isNotEmpty()) full = filtered

        return orderPanels(full, readingOrder)
    }

    /**
     * Small-angle deskew search (KDoc point 4). Tries a handful of candidate
     * rotations on a cheap, low-resolution probe and keeps whichever gives
     * the cleanest (longest) global gutter band -- never "corrects" a page
     * that was already fine, since angle 0 is always one of the candidates
     * and ties are broken in its favor via the small per-angle bias below.
     */
    private fun findDeskewAngle(grayscale: ByteArray, width: Int, height: Int, sensitivity: Int): Int {
        val probeMax = 500
        val pScale = minOf(1.0, probeMax.toDouble() / maxOf(width, height))
        val pw = maxOf(1, Math.round(width * pScale).toInt())
        val ph = maxOf(1, Math.round(height * pScale).toInt())
        val probe = IntArray(pw * ph)
        for (y in 0 until ph) {
            val sy = minOf(height - 1, (y / pScale).toInt())
            val srcRow = sy * width
            val dstRow = y * pw
            for (x in 0 until pw) {
                val sx = minOf(width - 1, (x / pScale).toInt())
                probe[dstRow + x] = grayscale[srcRow + sx].toInt() and 0xFF
            }
        }

        val candidates = listOf(0, -1, 1, -2, 2, -3, 3, -4, 4)
        var bestAngle = 0
        var bestScore = -1.0
        for (angle in candidates) {
            val rotated = if (angle == 0) probe else rotateGray(probe, pw, ph, angle.toDouble())
            val grad = gradientOfInt(rotated, pw, ph)
            val isC = { idx: Int -> grad[idx] > sensitivity }
            val score = globalBandScore(isC, pw, ph) * (if (angle == 0) 1.0 else 0.97)
            if (score > bestScore) { bestScore = score; bestAngle = angle }
        }
        return bestAngle
    }

    private fun rotateGray(gray: IntArray, w: Int, h: Int, angleDeg: Double): IntArray {
        val rad = -angleDeg * Math.PI / 180.0
        val cos = Math.cos(rad); val sin = Math.sin(rad)
        val cx = w / 2.0; val cy = h / 2.0
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - cx; val dy = y - cy
                val sx = Math.round(cx + dx * cos - dy * sin).toInt()
                val sy = Math.round(cy + dx * sin + dy * cos).toInt()
                out[y * w + x] = if (sx in 0 until w && sy in 0 until h) gray[sy * w + sx] else 255
            }
        }
        return out
    }

    private fun gradientOfInt(gray: IntArray, w: Int, h: Int): IntArray {
        val grad = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val gx = if (x in 1 until w - 1) Math.abs(gray[i + 1] - gray[i - 1]) else 0
                val gy = if (y in 1 until h - 1) Math.abs(gray[i + w] - gray[i - w]) else 0
                grad[i] = gx + gy
            }
        }
        return grad
    }

    /** Cheap top-level scan (no recursion) used only to score candidate deskew angles. */
    private fun globalBandScore(isContent: (Int) -> Boolean, w: Int, h: Int): Double {
        fun scanBands(fracs: DoubleArray, limit: Double, minLen: Int): Int {
            var longest = 0
            var runStart = -1
            for (i in 0..fracs.size) {
                val g = i < fracs.size && fracs[i] <= limit
                if (g && runStart == -1) runStart = i
                if ((!g || i == fracs.size) && runStart != -1) {
                    val len = i - runStart
                    if (len >= minLen && len > longest) longest = len
                    runStart = -1
                }
            }
            return longest
        }
        val rowFracs = DoubleArray(h) { y -> (0 until w).count { x -> isContent(y * w + x) }.toDouble() / w }
        val colFracs = DoubleArray(w) { x -> (0 until h).count { y -> isContent(y * w + x) }.toDouble() / h }
        val rf = scanBands(rowFracs, 0.03, maxOf(2, Math.round(h * 0.004).toInt()))
        val cf = scanBands(colFracs, 0.03, maxOf(2, Math.round(w * 0.004).toInt()))
        return maxOf(rf.toDouble() / maxOf(1, h), cf.toDouble() / maxOf(1, w))
    }

    /** Groups panels into reading rows (by vertical overlap), then orders each row L-to-R or R-to-L. */
    private fun orderPanels(boxes: List<Panel>, readingOrder: ReadingOrder): List<Panel> {
        if (boxes.size <= 1) return boxes
        val sorted = boxes.sortedBy { it.y }
        val rows = mutableListOf<MutableList<Panel>>()
        var currentRow = mutableListOf(sorted[0])
        var rowBottom = sorted[0].y + sorted[0].h
        for (i in 1 until sorted.size) {
            val b = sorted[i]
            val rowTopRef = currentRow[0].y
            if (b.y < rowBottom - minOf(b.h, rowBottom - rowTopRef) * 0.5) {
                currentRow.add(b)
                rowBottom = maxOf(rowBottom, b.y + b.h)
            } else {
                rows.add(currentRow)
                currentRow = mutableListOf(b)
                rowBottom = b.y + b.h
            }
        }
        rows.add(currentRow)
        val out = mutableListOf<Panel>()
        for (row in rows) {
            val sortedRow = if (readingOrder == ReadingOrder.RTL) row.sortedByDescending { it.x } else row.sortedBy { it.x }
            out.addAll(sortedRow)
        }
        return out
    }
}
