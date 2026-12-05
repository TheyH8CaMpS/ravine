package dev.veil.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class WallpaperRotationTest {
    private val start = ZonedDateTime.of(2026, 7, 8, 19, 0, 0, 0, ZoneId.of("America/Los_Angeles"))
    private val everyday = Wallpaper("Landscape", "Forest", null, "https://example.invalid/forest")
    private val anyTeamPhoto = everyday.copy(team = "dodgers")
    private val pregame = anyTeamPhoto.copy(moment = "pregame")
    private val live = anyTeamPhoto.copy(moment = "game")
    private val win = anyTeamPhoto.copy(moment = "win")
    private val photos = listOf(everyday, anyTeamPhoto, pregame, live, win, win.copy(team = "raiders"))
    private val game = Game("test", MyTeams.DODGERS, "Visitors", "VIS", true, start.toInstant().toEpochMilli(),
        Game.State.PRE, "", null, null, null)

    private fun order(time: ZonedDateTime, vararg games: Game) = WallpaperRotation.at(time, games.toList()).order(photos)

    @Test fun everydayRotationExcludesEveryTaggedTeam() {
        assertEquals(listOf(everyday), order(start))
        val noTeams = WallpaperRotation.at(start, emptyList())
        assertTrue(noTeams.order(listOf(anyTeamPhoto)).isEmpty())
    }

    @Test fun pregameStartsOneHourBeforeAndPrefersPregamePhotos() {
        assertEquals(listOf(everyday), order(start.minusMinutes(61), game))
        assertEquals(listOf(pregame), order(start.minusHours(1), game))
        assertEquals(listOf(pregame), order(start.minusMinutes(59), game))
        val rotation = WallpaperRotation.at(start, listOf(game))
        assertEquals(listOf(anyTeamPhoto), rotation.order(photos - pregame))
        assertEquals(listOf(everyday), rotation.order(listOf(everyday, win)))
    }

    @Test fun liveUsesGameAndAnyPhotosAheadOfOtherGames() {
        val anotherStart = game.copy(team = MyTeams.RAIDERS, startMs = game.startMs + 30 * 60_000L)
        assertEquals(setOf(live, anyTeamPhoto), order(start, anotherStart, game.copy(state = Game.State.LIVE)).toSet())
    }

    @Test fun aWinLastsUntilSixLocalAndALossEndsTheTeamRotation() {
        val won = game.copy(state = Game.State.FINAL, ourScore = 4, theirScore = 2)
        val evening = start.withHour(23)
        val six = start.plusDays(1).withHour(6)
        assertEquals(listOf(win), order(evening, won))
        assertEquals(listOf(win), order(six.minusMinutes(1), won))
        assertEquals(listOf(everyday), order(six, won))
        assertEquals(listOf(everyday), order(six.plusMinutes(1), won))
        assertEquals(listOf(everyday), order(evening, won.copy(ourScore = 1)))
        assertEquals(listOf(anyTeamPhoto), WallpaperRotation.at(evening, listOf(won)).order(photos - win))
    }

    @Test fun everydayPhotosRespectLocalSeasonAndDaylight() {
        val winter = everyday.copy(seasons = setOf("winter"))
        val summer = everyday.copy(seasons = setOf("spring", "summer"))
        val day = everyday.copy(time = "day")
        val night = everyday.copy(time = "night")
        fun choices(time: ZonedDateTime) = WallpaperRotation.at(time, emptyList()).order(listOf(winter, summer, day, night)).toSet()
        assertEquals(setOf(summer, day), choices(start.withHour(12)))
        assertEquals(setOf(summer, night), choices(start.withHour(18)))
        assertEquals(setOf(winter, night), choices(start.withMonth(1).withHour(5)))
        assertEquals(setOf(winter, day), choices(start.withMonth(1).withHour(6)))
    }

    @Test fun freshPhotosComeEarlierInDeterministicRepeatFreeCycles() {
        var recentFirst = 0
        repeat(500) { n ->
            val now = start.plusDays(n.toLong())
            val fresh = everyday.copy(added = now.toLocalDate().minusDays(13))
            val old = everyday.copy(added = now.toLocalDate().minusDays(14))
            val inputs = listOf(fresh, old, everyday)
            val rotation = WallpaperRotation.at(now, emptyList())
            val cycle = rotation.order(inputs)
            assertEquals(inputs.size, cycle.size)
            assertEquals(inputs.toSet(), cycle.toSet())
            assertEquals(cycle, rotation.order(inputs))
            if (cycle.indexOf(fresh) < cycle.indexOf(old)) recentFirst++
        }
        // With a 3:1 weight the fresh photo should lead the old one about 75% of the time.
        assertTrue("fresh led on $recentFirst of 500 days", recentFirst in 330..420)
    }

    @Test fun hiddenPhotosStayOutOfEveryFallbackUntilCleared() {
        val forest = everyday.copy(id = "forest")
        val stadium = pregame.copy(id = "stadium")
        val feed = listOf(forest, stadium)
        val rotation = WallpaperRotation.at(start.minusMinutes(30), listOf(game))
        assertEquals(listOf(forest), rotation.order(feed, mapOf("stadium" to PhotoVote.HIDE)))
        assertTrue(rotation.order(feed, mapOf("stadium" to PhotoVote.HIDE, "forest" to PhotoVote.HIDE)).isEmpty())
        assertEquals(listOf(stadium), rotation.order(feed, emptyMap()))
    }

    @Test fun votesChangeMoodRankWithoutAddingTurns() {
        val feed = listOf("moody-green", "moody-green", "landscape", "desert", "blue", "winter").mapIndexed { i, mood ->
            everyday.copy(id = "photo-$i", mood = mood)
        }
        // Measure the other photo sharing the liked mood, not just the one that received the vote.
        val sibling = feed[1]
        var before = 0
        var after = 0
        repeat(500) { day ->
            val rotation = WallpaperRotation.at(start.plusDays(day.toLong()), emptyList())
            val liked = rotation.order(feed, mapOf("photo-0" to PhotoVote.MORE))
            assertEquals(feed.size, liked.size)
            assertEquals(feed.toSet(), liked.toSet())
            before += rotation.order(feed).indexOf(sibling)
            after += liked.indexOf(sibling)
        }
        assertTrue("liked mood ranks: $after vs $before", after < before)
    }

    @Test fun repeatedHidesLowerButNeverExcludeOtherPhotosOfTheMood() {
        val hidden = (1..3).map { everyday.copy(id = "hidden-$it", mood = "desert") }
        val dune = everyday.copy(id = "dune", mood = "desert")
        val field = everyday.copy(id = "field", mood = "green")
        val remaining = listOf(dune, field)
        val votes = hidden.associate { it.id!! to PhotoVote.HIDE }
        var neutralRank = 0
        var votedRank = 0
        repeat(500) { day ->
            val rotation = WallpaperRotation.at(start.plusDays(day.toLong()), emptyList())
            val cycle = rotation.order(remaining + hidden, votes)
            assertEquals(remaining.toSet(), cycle.toSet())
            assertEquals(remaining.size, cycle.size)
            assertEquals(rotation.order(remaining + hidden.take(2), votes), cycle)
            neutralRank += rotation.order(remaining).indexOf(dune)
            votedRank += cycle.indexOf(dune)
        }
        assertTrue(votedRank > neutralRank)
    }

    @Test fun legacyFeedRotatesWithoutInferringATeamFromLocation() {
        val legacy = Wallpapers.parse("""[
            {"location":"Dodgers","title":"A","url":"https://example.invalid/a"},
            {"title":"B","url":"https://example.invalid/b"}
        ]""")
        val cycle = WallpaperRotation.at(start, emptyList()).order(legacy)
        assertEquals(2, cycle.size)
        assertEquals(setOf("A", "B"), cycle.map { it.title }.toSet())
    }
}
