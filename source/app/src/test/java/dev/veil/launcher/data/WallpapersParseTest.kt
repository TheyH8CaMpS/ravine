package dev.veil.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wallpaper feed parser against the real overflight.json shape (TheyH8CaMpS/shield-wallpaper-library). */
class WallpapersParseTest {
    private val overflight = """
        [
          {"location": "Moody green", "title": "Fog in the green valley", "author": "V2osk",
           "url_img": "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?fm=jpg&w=3840&h=2160&q=90"},
          {"location": "Dodgers", "title": "The Ravine at night", "author": null,
           "url_img": "https://upload.wikimedia.org/wikipedia/commons/thumb/f/f3/Dodger_Stadium.jpg/3840px-Dodger_Stadium.jpg"},
          {"location": "Broken", "title": "No image"},
          {"location": "Broken", "title": "Local path", "url_img": "/sdcard/x.jpg"}
        ]
    """.trimIndent()

    @Test fun parsesOverflightArray() {
        val list = Wallpapers.parse(overflight)
        assertEquals(2, list.size)
        assertEquals("Moody green", list[0].collection)
        assertEquals("Fog in the green valley", list[0].title)
        assertEquals("V2osk", list[0].author)
        assertTrue(list[0].url.startsWith("https://images.unsplash.com/"))
        assertNull(list[1].author)
    }

    @Test fun acceptsWrappedObject() {
        val list = Wallpapers.parse("""{"items":[{"title":"A","url":"https://x/a.jpg"}]}""")
        assertEquals(1, list.size)
        assertEquals("", list[0].collection)
    }

    @Test fun parserPreservesTeamTagsForRotation() {
        val pair = Wallpapers.parse("""[
            {"url":"https://example.invalid/photo.jpg"},
            {"url":"https://example.invalid/photo.jpg","team":"lakers","moment":"win"}
        ]""")
        assertNotEquals(pair.first(), pair.last())
        assertNull(pair.first().team)
        assertEquals("lakers", pair.last().team)
        assertEquals("win", pair.last().moment)
    }

    @Test fun parsesOptionalTagsAndAllSeasonForms() {
        val photos = Wallpapers.parse("""[
            {"url":"https://example.invalid/a","id":"forest","mood":"landscape","season":["spring","summer"],
             "time":"night","added":"2026-06-01"},
            {"url":"https://example.invalid/b","season":"winter"},
            {"url":"https://example.invalid/c","season":"any"},
            {"url":"https://example.invalid/d"}
        ]""")
        assertEquals(listOf(setOf("spring", "summer"), setOf("winter"), setOf("any"), setOf("any")), photos.map { it.seasons })
        assertEquals("forest", photos.first().id)
        assertEquals("landscape", photos.first().mood)
        assertEquals("night", photos.first().time)
        assertEquals(java.time.LocalDate.of(2026, 6, 1), photos.first().added)
        assertEquals("any", photos.last().time)
        assertNull(photos.last().added)
    }
}
