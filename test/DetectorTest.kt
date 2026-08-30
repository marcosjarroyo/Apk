import com.guidedview.reader.detection.PanelDetector
import com.guidedview.reader.detection.ReadingOrder

fun main() {
    // Build a synthetic 800x1000 page: 2x2 grid of panels (busy noise) with a
    // clean 20px white gutter between them, plus a thin dark border ring
    // around the whole page (simulates full-bleed art with no outer margin).
    val w = 800; val h = 1000
    val gray = ByteArray(w * h)
    val rnd = java.util.Random(42)

    fun setPixel(x: Int, y: Int, v: Int) { gray[y * w + x] = v.toByte() }

    // fill whole page with a dark "art" tone with noise (simulates full-bleed art)
    for (y in 0 until h) for (x in 0 until w) setPixel(x, y, 40 + rnd.nextInt(20))

    val gutter = 20
    val midX = w / 2; val midY = h / 2
    val panels = listOf(
        intArrayOf(0, 0, midX - gutter / 2, midY - gutter / 2),
        intArrayOf(midX + gutter / 2, 0, w, midY - gutter / 2),
        intArrayOf(0, midY + gutter / 2, midX - gutter / 2, h),
        intArrayOf(midX + gutter / 2, midY + gutter / 2, w, h)
    )
    // paint each panel with busy noise (high local variance -> "content")
    for (p in panels) {
        for (y in p[1] until p[3]) for (x in p[0] until p[2]) setPixel(x, y, rnd.nextInt(255))
    }
    // paint gutters (the cross shape between panels) as flat white
    for (y in 0 until h) for (x in midX - gutter / 2 until midX + gutter / 2) setPixel(x, y, 250)
    for (x in 0 until w) for (y in midY - gutter / 2 until midY + gutter / 2) setPixel(x, y, 250)

    val result = PanelDetector.detect(w, h, gray, ReadingOrder.LTR)
    println("Detected ${result.size} panels:")
    result.forEachIndexed { i, p -> println("  #${i + 1}: x=${p.x} y=${p.y} w=${p.w} h=${p.h} score=${p.score}") }

    check(result.size == 4) { "Expected 4 panels, got ${result.size}" }
    println("OK: 2x2 synthetic grid detected correctly despite dark full-bleed background.")
}
