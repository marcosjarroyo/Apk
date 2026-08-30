import com.guidedview.reader.detection.PanelDetector
import com.guidedview.reader.detection.ReadingOrder

fun main() {
    // Same 2x2 grid as DetectorTest, but rotated 3 degrees before detection
    // (simulates a slightly tilted photo/scan of a physical page).
    val w = 900; val h = 1200
    val base = ByteArray(w * h)
    val rnd = java.util.Random(7)
    for (i in base.indices) base[i] = (40 + rnd.nextInt(20)).toByte()

    val gutter = 24; val midX = w / 2; val midY = h / 2
    val panels = listOf(
        intArrayOf(0, 0, midX - gutter / 2, midY - gutter / 2),
        intArrayOf(midX + gutter / 2, 0, w, midY - gutter / 2),
        intArrayOf(0, midY + gutter / 2, midX - gutter / 2, h),
        intArrayOf(midX + gutter / 2, midY + gutter / 2, w, h)
    )
    for (p in panels) {
        for (y in p[1] until p[3]) for (x in p[0] until p[2]) base[y * w + x] = (rnd.nextInt(255)).toByte()
    }
    for (y in 0 until h) for (x in midX - gutter / 2 until midX + gutter / 2) base[y * w + x] = 250.toByte()
    for (x in 0 until w) for (y in midY - gutter / 2 until midY + gutter / 2) base[y * w + x] = 250.toByte()

    // rotate the whole page by 3 degrees, filling exposed corners with a dark
    // tone (worst case -- not white, so it can't be mistaken for a real gutter)
    val angleDeg = 3.0
    val rad = -angleDeg * Math.PI / 180.0
    val cos = Math.cos(rad); val sin = Math.sin(rad)
    val cx = w / 2.0; val cy = h / 2.0
    val rotated = ByteArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val dx = x - cx; val dy = y - cy
            val sx = Math.round(cx + dx * cos - dy * sin).toInt()
            val sy = Math.round(cy + dx * sin + dy * cos).toInt()
            rotated[y * w + x] = if (sx in 0 until w && sy in 0 until h) base[sy * w + sx] else 30.toByte()
        }
    }

    val result = PanelDetector.detect(w, h, rotated, ReadingOrder.LTR)
    println("Detected ${result.size} panels on a page rotated $angleDeg degrees:")
    result.forEachIndexed { i, p -> println("  #${i + 1}: x=${p.x} y=${p.y} w=${p.w} h=${p.h}") }

    check(result.size == 4) { "Expected 4 panels despite the tilt, got ${result.size}" }
    println("OK: deskew correction recovered all 4 panels from a 3-degree tilted page.")
}
