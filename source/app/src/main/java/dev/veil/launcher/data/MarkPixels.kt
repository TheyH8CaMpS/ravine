package dev.veil.launcher.data

import kotlin.math.abs

/** Work on straight ARGB pixels so legacy and adaptive foregrounds use the same cutout rules. */
internal object MarkPixels {
    private fun distance(a: Int, b: Int) = maxOf(
        abs((a ushr 16 and 255) - (b ushr 16 and 255)),
        abs((a ushr 8 and 255) - (b ushr 8 and 255)),
        abs((a and 255) - (b and 255)),
    )

    /** Return a transparent mark, or null if a full-bleed picture has no separable mark. */
    fun cutout(pixels: IntArray, size: Int): IntArray? {
        val threshold = minOf(8, pixels.maxOf { it ushr 24 })
        if (threshold == 0) return null
        var left = size
        var top = size
        var right = -1
        var bottom = -1
        var visible = 0
        for (i in pixels.indices) {
            if (pixels[i] ushr 24 < threshold) continue
            visible++
            val x = i % size
            val y = i / size
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
        }
        val width = right - left + 1
        val height = bottom - top + 1
        if (minOf(width, height) < maxOf(width, height) * .6 || visible < width * height * .6) return pixels

        val edge = buildList {
            for (x in left..right) { add(top * size + x); add(bottom * size + x) }
            for (y in top + 1 until bottom) { add(y * size + left); add(y * size + right) }
        }
        val midX = (left + right) / 2
        val midY = (top + bottom) / 2
        val samples = listOf(top * size + midX, bottom * size + midX, midY * size + left, midY * size + right)
        val paintedEdge = edge.filter { pixels[it] ushr 24 > 64 }
        val background = samples.map { pixels[it] }.firstOrNull { sample ->
            sample ushr 24 > 64 && paintedEdge.size >= edge.size * .25 &&
                paintedEdge.count { distance(pixels[it], sample) <= 24 } >= paintedEdge.size * .6
        } ?: return pixels.takeUnless { visible > width * height * .88 }

        // A flat border needs little tolerance. Keep low-contrast ink for the readability pass.
        val tolerance = paintedEdge.map { distance(pixels[it], background) }.filter { it <= 24 }.maxOrNull() ?: 0
        // Remove the backing inside outlined marks too, so their holes show the wallpaper.
        val mark = IntArray(pixels.size) { i ->
            if (distance(pixels[i], background) <= tolerance) 0 else pixels[i]
        }
        if (mark.any { p -> p ushr 24 >= threshold }) return mark
        // A single-colour glyph (for example an H) can itself touch much of its bounding box.
        return pixels.takeIf { visible < width * height * .8 }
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
