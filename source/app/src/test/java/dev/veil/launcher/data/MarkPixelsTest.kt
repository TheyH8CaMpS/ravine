package dev.veil.launcher.data

import org.junit.Assert.*
import org.junit.Test

class MarkPixelsTest {
    private val white = -1
    private val navy = 0xff172133.toInt()
    private val blue = 0xff268bdd.toInt()
    private val bone = 0xffede7da.toInt()

    private fun tile(background: Int, mark: Int) = IntArray(81) { i ->
        if (i / 9 in 2..6 && i % 9 in 2..6) mark else background
    }

    @Test fun whiteAndDarkPlatesLeaveOnlyTheirColoredMarks() {
        for ((background, ink) in listOf(white to blue, navy to white)) {
            val result = MarkPixels.cutout(tile(background, ink), 9)!!
            assertArrayEquals(tile(0, ink), result)
            assertArrayEquals(result, MarkPixels.readable(result, bone))
        }
    }

    @Test fun faintAndDarkMarksLiftToBone() {
        for ((background, ink) in listOf(0xff000000.toInt() to 0xff111111.toInt(), white to 0x20707070)) {
            val mark = MarkPixels.cutout(tile(background, ink), 9)!!
            assertArrayEquals(tile(0, bone), MarkPixels.readable(mark, bone))
            assertEquals(ink, mark[40])
        }
    }

    @Test fun roundedBackingKeepsTheAppArtwork() {
        val plate = tile(navy, blue)
        for (i in plate.indices) {
            val x = i % 9
            val y = i / 9
            if ((x == 0 || x == 8) && y !in 3..5 || (y == 0 || y == 8) && x !in 3..5) plate[i] = 0
        }
        assertArrayEquals(plate, MarkPixels.cutout(plate, 9))
    }

    @Test fun floatingMulticolorAndRoundedTileMatchTheirPlatesPixelForPixel() {
        for (fixture in listOf(DockIconFixture.Pennant, DockIconFixture.RoundedTile)) {
            val original = fixture.pixels()
            assertArrayEquals(fixture.name, original, MarkPixels.cutout(original.clone(), DockIconFixture.SIZE))
        }
    }

    @Test fun bonePreservesDiscRingGlyphAndCogCentre() {
        fun alpha(fixture: DockIconFixture, vararg points: Pair<Int, Int>): List<Int> {
            val mark = MarkPixels.cutout(fixture.pixels(), DockIconFixture.SIZE)!!
            val image = MarkPixels.bone(mark, bone)
            assertEquals(0, image[0])
            return points.map { (x, y) ->
                val p = image[y * DockIconFixture.SIZE + x]
                assertEquals(bone and 0x00ffffff, p and 0x00ffffff)
                p ushr 24
            }
        }
        val (body, ring, glyph) = alpha(DockIconFixture.Disc, 41 to 24, 36 to 24, 24 to 24)
        assertTrue(body > 0 && ring >= body + 40 && glyph >= body + 40)
        val (tooth, centre) = alpha(DockIconFixture.Cog, 38 to 24, 24 to 24)
        assertTrue(tooth > 0 && centre >= tooth + 40)
    }

    @Test fun boneKeepsSingleColourGlyphsAndSoftEdges() {
        val ink = 0x00553399
        assertArrayEquals(intArrayOf(0, (bone and 0x00ffffff) or (128 shl 24), bone),
            MarkPixels.bone(intArrayOf(0, ink or (128 shl 24), ink or (255 shl 24)), bone))
    }

    @Test fun nearlyTransparentEdgeDoesNotDimTheWholeTvGlyph() {
        val mark = intArrayOf(0x02000000, 0xff191919.toInt(), 0xff191919.toInt())
        val result = MarkPixels.bone(mark, bone)
        assertEquals(2, result[0] ushr 24)
        assertEquals(bone, result[1])
    }

    @Test fun fullBleedPictureWithoutAMarkFallsBackToTheAppInitial() {
        val picture = IntArray(81) { index -> if (index % 2 == 0) blue else white }
        assertNull(MarkPixels.cutout(picture, 9))
        assertNull(MarkPixels.cutout(IntArray(81) { navy }, 9))
    }

    @Test fun nearSolidBackingAlsoClearsInsideAnOutlinedMark() {
        val pixels = tile(white, blue)
        pixels[0] = 0xfff9faf7.toInt()
        pixels[40] = white
        pixels[41] = navy
        val result = MarkPixels.cutout(pixels, 9)!!
        assertEquals(0, result[0])
        assertEquals(0, result[40])
        assertEquals(navy, result[41])
    }
}
