package dev.veil.launcher.ui

import dev.veil.launcher.data.CourtsideScores.Notable
import dev.veil.launcher.data.CourtsideScores.Score
import dev.veil.launcher.data.CourtsideScores.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ravine#105: the game-day card's standout line and pregame status. */
class GameDayCardTextTest {
    private fun notable(type: String, label: String, name: String, eventId: String = "1") =
        Notable("NBA", name, "LAL", 0xFFFDB927, label, type, "45 PTS · 12 REB · 11 AST", null, true, "NBA", eventId)

    private fun team(id: String, name: String) = Team(id, name.take(3).uppercase(), name, null, 0xFFFFFFFF, "", "", null)

    private fun game(channel: String?, vararg teams: Team, eventId: String = "1", startMs: Long = 0L) =
        Score("NBA-$eventId", eventId, "NBA", "NBA", startMs, "pre", "4:00 PM", true, null, null, channel, teams.toList())

    @Test fun achievementLineWinsOverRoughAndShowsItsLabel() {
        val rough = notable("rough", "Off night", "Austin Reaves")
        val good = notable("achievement", "Statement game", "Luka Doncic")
        val line = standoutLine(listOf(rough, good), emptyList(), "NBA", setOf("lal"))
        assertEquals(good, line)
        assertEquals("Statement game · Luka Doncic · 45 PTS · 12 REB · 11 AST", standoutText(line!!))
    }

    @Test fun onlyRoughOrMixedLinesShowNothing() {
        val lines = listOf(notable("rough", "Off night", "Austin Reaves"), notable("mixed", "Hot and cold", "Luka Doncic"))
        assertNull(standoutLine(lines, emptyList(), "NBA", setOf("LAL")))
    }

    @Test fun keepsTheMostRecentGameAmongAchievementLines() {
        val earlier = notable("achievement", "Triple-double", "Luka Doncic", eventId = "1")
        val later = notable("achievement", "Big night", "LeBron James", eventId = "2")
        val games = listOf(game(null, eventId = "1", startMs = 100), game(null, eventId = "2", startMs = 200))
        assertEquals(later, standoutLine(listOf(earlier, later), games, "NBA", setOf("LAL")))
    }

    @Test fun standoutTextSkipsABlankLabel() =
        assertEquals("Luka Doncic · 45 PTS · 12 REB · 11 AST", standoutText(notable("achievement", "", "Luka Doncic")))

    @Test fun awayTeamReadsAtOpponentWithChannel() {
        val g = game("2 · ESPN", team("13", "Lakers"), team("25", "Thunder"))
        assertEquals("4:00 PM · at Thunder · 2 · ESPN", pregameStatus("4:00 PM", g, setOf("13")))
    }

    @Test fun homeTeamReadsVsOpponentWithoutChannel() {
        val g = game(null, team("25", "Thunder"), team("13", "Lakers"))
        assertEquals("4:00 PM · vs Thunder", pregameStatus("4:00 PM", g, setOf("13")))
    }

    @Test fun noOwnedTeamShowsOnlyTimeAndChannel() {
        val g = game("4 · NBC", team("17", "Patriots"), team("25", "49ers"))
        assertEquals("4:00 PM · 4 · NBC", pregameStatus("4:00 PM", g, setOf("13")))
    }
}
