package dev.veil.launcher.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import dev.veil.launcher.ui.Veil

enum class DockMarkStyle { Plates, Cutout, Bone }

internal class DockArtwork(val color: ImageBitmap?, val readable: ImageBitmap?, val bone: ImageBitmap?)

class AppIcon internal constructor(private val plate: ImageBitmap, makeMarks: () -> DockArtwork) {
    private val marks by lazy(makeMarks)

    fun image(style: DockMarkStyle, focused: Boolean): ImageBitmap? = when (style) {
        DockMarkStyle.Plates -> plate
        DockMarkStyle.Cutout -> marks.readable
        DockMarkStyle.Bone -> if (focused) marks.color else marks.bone
    }
}

/**
 * Plates keeps the original D50 treatment. Build the other styles on first use, once per cached app.
 */
object AppIcons {
    const val SIZE = 160

    fun load(drawable: Drawable): AppIcon {
        val plate = plate(drawable)
        val plateImage = plate.asImageBitmap()
        return AppIcon(plateImage) {
            val adaptive = drawable as? AdaptiveIconDrawable
            // An adaptive plate may include a rounded backing drawn by Ravine. Inspect only the original layers.
            val source = if (adaptive == null) plate else (adaptive.foreground ?: adaptive.background)?.let { layer(it, SIZE) }
            val original = source?.pixels()
            val dropBackground = adaptive?.foreground != null && adaptive.background?.let(::isSolidLayer) == true
            val mark = original?.let { pixels ->
                if (dropBackground) pixels.takeIf { it.any { p -> p ushr 24 != 0 } }
                else MarkPixels.cutout(pixels, SIZE)
            }
            val color = when {
                mark == null -> null
                mark === original && (source === plate || plate.sameAs(source)) -> plateImage
                else -> mark.asIcon()
            }
            val tint = Veil.Text.toArgb()
            val readable = when {
                mark == null -> null
                mark === original && !dropBackground -> plateImage
                else -> MarkPixels.readable(mark, tint).let { if (it === mark) color else it.asIcon() }
            }
            val mono = if (Build.VERSION.SDK_INT >= 33) adaptive?.monochrome?.let { drawable ->
                val mask = layer(drawable, SIZE)
                val clear = mask.pixels().count { it ushr 24 < 8 }
                mask.takeIf { clear in (SIZE * SIZE / 20) until SIZE * SIZE }
            } else null
            val bone = mono?.asImageBitmap() ?: mark?.let { MarkPixels.bone(it, tint).asIcon() }
            DockArtwork(if (dropBackground) readable else color, readable, bone)
        }
    }

    private fun isSolidLayer(background: Drawable): Boolean {
        if (background is ColorDrawable) return background.alpha != 0
        val pixels = layer(background, SIZE).pixels()
        val first = pixels.first()
        return first ushr 24 != 0 && pixels.all { it == first }
    }

    private fun Bitmap.pixels(): IntArray {
        val bitmap = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
        return IntArray(SIZE * SIZE).also { bitmap.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
    }

    private fun IntArray.asIcon() = Bitmap.createBitmap(this, SIZE, SIZE, Bitmap.Config.ARGB_8888).asImageBitmap()

    fun plate(d: Drawable, size: Int = SIZE): Bitmap {
        if (d !is AdaptiveIconDrawable) return d.toBitmap(size, size)
        val fg = d.foreground
        if (fg != null) {
            val mark = layer(fg, size)
            if (usableAlone(mark)) return mark
        }
        // Background + foreground, rounded square.
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val r = size * 0.22f
        c.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), r, r, Path.Direction.CW) })
        d.background?.let { c.drawBitmap(layer(it, size), 0f, 0f, null) }
        fg?.let { c.drawBitmap(layer(it, size), 0f, 0f, null) }
        return out
    }

    /** One adaptive layer (108 units, 72 of them the visible area) scaled so the visible area fills [size]. */
    private fun layer(l: Drawable, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val full = (size * 1.5f).toInt()
        val off = (size - full) / 2
        l.setBounds(off, off, off + full, off + full)
        l.draw(Canvas(bmp))
        return bmp
    }

    /**
     * A foreground works alone if it has real transparency around the mark (not a full-bleed picture) and the
     * mark is light or colourful enough to read on a dark photo.
     */
    internal fun usableAlone(b: Bitmap): Boolean {
        var opaque = 0; var total = 0; var lum = 0.0
        val step = 4
        for (y in 0 until b.height step step) for (x in 0 until b.width step step) {
            total++
            val p = b.getPixel(x, y)
            if (Color.alpha(p) > 200) {
                opaque++
                lum += (0.2126 * Color.red(p) + 0.7152 * Color.green(p) + 0.0722 * Color.blue(p)) / 255.0
            }
        }
        if (opaque == 0) return false
        val cover = opaque.toDouble() / total
        return cover in 0.04..0.85 && lum / opaque > 0.22
    }
}
