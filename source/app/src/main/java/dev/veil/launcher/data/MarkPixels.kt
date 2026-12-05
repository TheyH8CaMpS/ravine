package dev.veil.launcher.data

import kotlin.math.abs

/** Work on straight ARGB pixels so legacy and adaptive foregrounds use the same cutout rules. */
internal object MarkPixels {
    private fun distance(a: Int, b: Int) = maxOf(
        abs((a ushr 16 and 255) - (b ushr 16 and 255)),
        abs((a ushr 8 and 255) - (b ushr 8 and 255)),
        abs((a and 255) - (b and 255)),
    )

    /** Return the original array for floating artwork, a new array for a cutout, or null for no usable mark. */
    fun cutout(pixels: IntArray, size: Int): IntArray? {
        if (pixels.none { it ushr 24 != 0 }) return null
        // Inspect the original canvas, not the bounding box of a floating or rounded logo.
        val background = pixels[size / 2]
        var tolerance = 0
        for (i in 0 until size) {
            for (edge in intArrayOf(i, pixels.lastIndex - i, i * size, (i + 1) * size - 1)) {
                val p = pixels[edge]
                if (p ushr 24 < 240) return pixels
                tolerance = maxOf(tolerance, distance(p, background))
            }
        }
        if (tolerance > 24) return pixels.takeIf { it.any { p -> p ushr 24 < 240 } }

        // Clear the backing inside outlined marks as well as around them.
        val mark = IntArray(pixels.size) { i ->
            if (distance(pixels[i], background) <= tolerance) 0 else pixels[i]
        }
        return mark.takeIf { it.any { p -> p ushr 24 != 0 } }
    }

    /** Encode contrast in alpha so a single bone tint preserves the drawing inside the silhouette. */
    fun bone(mark: IntArray, tint: Int): IntArray {
        val coverage = mutableMapOf<Int, Int>()
        var peak = 0
        for (p in mark) {
            val alpha = p ushr 24
            if (alpha == 0) continue
            peak = maxOf(peak, alpha)
            val rgb = p and 0x00ffffff
            coverage[rgb] = (coverage[rgb] ?: 0) + alpha
        }
        val body = coverage.maxByOrNull { it.value }?.key ?: return mark
        // A nearly transparent edge can have very different RGB after bitmap scaling.
        val contrast = mark.maxOf { distance(it, body) * (it ushr 24) / peak }
        return IntArray(mark.size) { i ->
            val p = mark[i]
            val alpha = p ushr 24
            // A flat glyph keeps its full coverage. On a multicolour mark, reserve brighter ink for detail.
            val ink = if (contrast <= 12) 255 else 136 + 119 * minOf(distance(p, body), contrast) / contrast
            if (alpha == 0) 0 else ((alpha * ink / peak) shl 24) or (tint and 0x00ffffff)
        }
    }

    /** Tint a dark or low-opacity mark to bone, retaining antialiased edges. */
    fun readable(mark: IntArray, bone: Int): IntArray {
        var alphaSum = 0L
        var light = 0.0
        var peak = 0
        for (p in mark) {
            val a = p ushr 24
            peak = maxOf(peak, a)
            alphaSum += a
            val luma = .2126 * (p ushr 16 and 255) + .7152 * (p ushr 8 and 255) + .0722 * (p and 255)
            light += luma * a * a / 255.0
        }
        if (peak == 0 || light >= 56 * alphaSum) return mark
        return IntArray(mark.size) { i ->
            val a = mark[i] ushr 24
            if (a == 0) 0 else ((a * 255 / peak) shl 24) or (bone and 0x00ffffff)
        }
    }
}
