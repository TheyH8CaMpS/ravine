package dev.veil.launcher.data

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos

/** Synthetic artwork shared by the pixel tests and the dock screenshots. */
internal enum class DockIconFixture {
    Pennant, RoundedTile, Disc, Cog;

    fun pixels(): IntArray = IntArray(SIZE * SIZE) { index ->
        val x = 2 * (index % SIZE) + 1 - SIZE
        val y = 2 * (index / SIZE) + 1 - SIZE
        val radiusSquared = x * x + y * y
        when (this) {
            Pennant -> when {
                abs(y) > 32 || x < -36 || x > 40 - abs(y) / 2 -> 0
                abs(y) < 21 && x < y + 5 -> 0xffffbf52.toInt()
                abs(y) < 21 && x > 7 -> 0xffe85865.toInt()
                else -> 0xff2875c5.toInt()
            }
            RoundedTile -> {
                val dx = (abs(x) - 27).coerceAtLeast(0)
                val dy = (abs(y) - 27).coerceAtLeast(0)
                when {
                    dx * dx + dy * dy > 16 * 16 -> 0
                    abs(x) < 8 && abs(y) < 22 || abs(y) < 7 && abs(x) < 21 -> -1
                    else -> 0xff477479.toInt()
                }
            }
            Disc -> when {
                radiusSquared > 41 * 41 -> 0
                radiusSquared in 23 * 23..28 * 28 -> 0xfff1c8a6.toInt()
                x >= -8 && x <= 13 - 2 * abs(y) -> -1
                else -> 0xff9c464f.toInt()
            }
            Cog -> {
                val rim = 35 + 6 * cos(8 * atan2(y.toDouble(), x.toDouble()))
                when {
                    radiusSquared > rim * rim -> 0
                    radiusSquared < 14 * 14 -> 0xff404957.toInt()
                    else -> 0xffacbccf.toInt()
                }
            }
        }
    }

    companion object { const val SIZE = 48 }
}
