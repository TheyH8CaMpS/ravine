package dev.veil.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Courtside's TV scores format (courtside lib/tv-scores.ts), parsed as the Scores panel reads it. */
class CourtsideScoresTest {
    private val scores = """{"games":[
      {"id":"NFL-1","eventId":"1","feed":"NFL","league":"NFL","date":"2026-11-22T21:25Z","state":"in","status":"4:12 - 3rd",
       "favorite":true,"pick":"Close game","situation":"DEN ball, 2nd & 6 at LV 34",
       "channel":{"name":"US: CBS Los Angeles HD","number":"2"},
       "teams":[{"id":"13","abbr":"LV","name":"Raiders","logo":"https://a/lv.png","color":"#a5acaf","score":"17","record":"4-6"},
                {"id":"7","abbr":"DEN","name":"Broncos","logo":null,"color":"bad","score":"20","record":"8-2"}]},
      {"id":"NFL-5","eventId":"5","feed":"NFL","league":"NFL","date":"2026-11-22T18:00:00Z","state":"post","status":"Final","favorite":false,"channel":null,
       "teams":[{"id":"3","abbr":"CHI","name":"Bears","color":"#c83803","score":"27","result":"win"},{"id":"9","abbr":"GB","name":"Packers","color":"#ffb612","score":"23","result":"loss"}]}]}"""

    @Test fun collegeFootballUsesCfbLabel() {
        assertEquals("CFB", CourtsideScores.leagueLabel("NCAAF"))
    }

    @Test fun parsesGames() {
        val (live, done) = CourtsideScores.parseScores(scores)
        assertTrue(live.live && live.favorite)
        assertEquals("2 · CBS Los Angeles", live.channel)
        assertEquals(java.time.Instant.parse("2026-11-22T21:25:00Z").toEpochMilli(), live.startMs)
        assertEquals(0xFFA5ACAF, live.teams[0].color)
        assertEquals(0xFFD8D8DC, live.teams[1].color) // unreadable colour → neutral
        assertNull(live.teams[1].logo)
        assertTrue(done.final)
        assertNull(done.channel)
        assertEquals("loss", done.teams[1].result)
        assertEquals("Raiders", live.team("13")?.name)
    }

    @Test fun channelOmitsMatchupTitlesButKeepsStations() {
        fun channel(name: String): String? {
            val board = """{"games":[{"channel":{"name":"$name","number":"512"},"teams":[
                {"name":"Maple Leafs","abbr":"TOR"},{"name":"Hurricanes","abbr":"CAR"}]}]}"""
            return CourtsideScores.parseScores(board).single().channel
        }

        for (title in listOf("Maple Leafs @ Hurricanes", "Carolina Hurricanes at Toronto Maple Leafs",
                             "tor vs. CAR", "Hurricanes v TOR", "NHL: TOR@CAR HD")) {
            assertNull(title, channel(title))
        }
        assertEquals("512 · Spectrum SportsNet LA", channel("US: Spectrum SportsNet LA FHD"))
        assertEquals("512 · Hurricanes TV", channel("Hurricanes TV"))
        assertEquals("512 · TOR at Boston", channel("TOR at Boston"))
        assertEquals("512 · Motors at Cardiff", channel("Motors at Cardiff"))
    }

    @Test fun parsesDetailAndStandings() {
        val d = CourtsideScores.parseDetail(
            """{"teamIds":["13","7"],"compare":[{"label":"Total Yards","values":["288","311"],"bars":[93,100],"winner":"home"},{"label":"Possession","values":["19:02","20:46"]}],
               "performers":[{"teamId":"13","label":"Passing Yards","athlete":"G. Smith","line":"17/24"}],
               "moments":[{"teamId":"7","kind":"score","period":"3","clock":"8:51","text":"TD","score":"17–20"},{"kind":"turnover","period":"2","clock":"6:10","text":"INT","score":null}]}""",
        )
        assertEquals(listOf(93, 100), d.compare[0].bars)
        assertNull(d.compare[1].bars)
        assertEquals("G. Smith", d.performers[0].athlete)
        assertNull(d.moments[1].teamId)
        assertNull(d.moments[1].score)
        val s = CourtsideScores.parseStandings("""{"league":"NFL","standings":{"season":"2026","groups":[{"name":"AFC West","rows":[{"abbr":"DEN","name":"Broncos","record":"8-2","gamesBack":0,"streak":"W3"}]}]}}""")
        assertEquals("Broncos", s?.groups?.first()?.rows?.first()?.name)
        assertNull(CourtsideScores.parseStandings("""{"league":"NFL","standings":null}"""))
    }

    @Test fun parsesOptionalStandingsBranding() {
        val standings = CourtsideScores.parseStandings(
            """{"standings":{"groups":[{"name":"AFC West","logo":"https://preview.invalid/logo/AFC-C13C44.png","rows":[
               {"teamId":"7","name":"Broncos","color":"#f18b5a","logo":"https://preview/logo/den.png"},
               {"teamId":"13","name":"Raiders","color":"not a colour","logo":null},
               {"name":"Chiefs"}]}]}}""",
        )!!
        assertEquals("https://preview.invalid/logo/AFC-C13C44.png", standings.groups.single().logo)
        val (branded, noBrand, old) = standings.groups.single().rows
        assertEquals("7", branded.teamId)
        assertEquals("https://preview/logo/den.png", branded.logo)
        assertEquals(0xFFF18B5AL, branded.color)
        assertEquals("13", noBrand.teamId)
        assertNull(noBrand.logo)
        assertNull(noBrand.color)
        assertNull(old.teamId)
        assertNull(old.logo)
        assertNull(old.color)
    }

    @Test fun parsesAllTwentyFiveAPTeamsAndOptionalPreviousRanks() {
        val input = javaClass.getResourceAsStream("/courtside/tv-ap-top-25.json")!!.bufferedReader().use { it.readText() }
        val group = CourtsideScores.parseStandings(input)!!.groups.single()
        val table = CourtsideScores.standingTable("NCAAF", group)

        assertEquals("AP Top 25", group.name)
        assertEquals((1..25).toList(), table.rows.map { it.rank })
        assertEquals(listOf(2, 1, 3, null), table.rows.take(4).map { it.previousRank })
        assertEquals("Ohio State", table.rows.first().name)
        assertEquals("11-0", table.rows.first().record)
        assertEquals(0xFFBB0000L, table.rows.first().color)
        assertEquals("https://preview.invalid/logo/OSU-BB0000.png", table.rows.first().logo)
        assertNull(group.logo)
        assertTrue(table.cutoffs.isEmpty())
    }

    @Test fun drawsCutoffsForConferenceSeedsOnly() {
        val team = CourtsideScores.StandingRow("ABC", "Fixture team", "8-2", null, null, null)
        fun cutoffs(league: String, name: String, rows: Int = 16) =
            CourtsideScores.standingTable(league, CourtsideScores.StandingGroup(name, List(rows) { team })).cutoffs

        assertEquals(listOf(7), cutoffs("NFL", "AFC"))
        assertEquals(listOf(7), cutoffs("NFL", "National Football Conference"))
        assertTrue(cutoffs("NFL", "AFC West").isEmpty())
        assertTrue(cutoffs("NFL", "AFC", rows = 7).isEmpty())
        assertEquals(listOf(6, 10), cutoffs("NBA", "Western Conference"))
        assertEquals(listOf(6), cutoffs("NBA", "East", rows = 10))
        assertTrue(cutoffs("NBA", "Atlantic Division").isEmpty())
        assertTrue(cutoffs("MLB", "West").isEmpty())
    }

    @Test fun ranksNhlConferenceTeamsByPoints() {
        val teams = (1..9).map { points ->
            CourtsideScores.StandingRow("ABC", "Team $points", "8-2", null, points.toString(), null)
        }
        val conference = CourtsideScores.standingTable("NHL", CourtsideScores.StandingGroup("Eastern Conference", teams))
        assertEquals(teams.reversed(), conference.rows)
        assertEquals(listOf(8), conference.cutoffs)
        val division = CourtsideScores.standingTable("NHL", CourtsideScores.StandingGroup("Atlantic", teams))
        assertEquals(teams, division.rows)
        assertTrue(division.cutoffs.isEmpty())
    }

    @Test fun periodLabels() {
        assertEquals("Q3", CourtsideScores.periodLabel("NFL", "3"))
        assertEquals("OT", CourtsideScores.periodLabel("NBA", "5"))
        assertEquals("P2", CourtsideScores.periodLabel("NHL", "2"))
        assertEquals("Bot 7", CourtsideScores.periodLabel("MLB", "Bottom 7"))
    }

    // ravine#20: every colour in a list row comes from the API's per-team `color` (away first, home second).
    private val rows = """{"games":[
      {"id":"NBA-1","eventId":"1","feed":"NBA","league":"NBA","state":"in","status":"5:02 - 3rd","favorite":true,
       "teams":[{"id":"13","abbr":"LAL","name":"Lakers","color":"#8f6ac7","score":"88"},{"id":"26","abbr":"UTAH","name":"Jazz","color":"#4a7bd0","score":"81"}]},
      {"id":"NBA-2","eventId":"2","feed":"NBA","league":"NBA","state":"post","status":"Final","favorite":false,
       "teams":[{"id":"9","abbr":"GS","name":"Warriors","color":"#3f6fd1","score":"104","result":"loss"},{"id":"24","abbr":"SA","name":"Spurs","color":"#c4ced4","score":"110","result":"win"}]},
      {"id":"NBA-3","eventId":"3","feed":"NBA","league":"NBA","state":"pre","status":"7:30 PM","favorite":false,
       "teams":[{"id":"2","abbr":"BOS","name":"Celtics","color":"#3aa35b","score":"0"},{"id":"18","abbr":"NY","name":"Knicks","color":"#2f6bc8","score":"0"}]}]}"""

    @Test fun rowColoursComeFromTheApiColour() {
        val (live, final, later) = CourtsideScores.parseScores(rows)

        val l = CourtsideScores.rowColors(live)
        assertEquals(listOf(0xFF8F6AC7 to 1f, 0xFF4A7BD0 to 1f), l.bars)
        assertEquals(listOf(0xFF8F6AC7, null), l.scores) // the leader's score in its colour
        assertEquals(0xFF4A7BD0, l.focusTint) // home team (second)

        val f = CourtsideScores.rowColors(final)
        assertEquals(listOf(0xFF3F6FD1 to 0.4f, 0xFFC4CED4 to 1f), f.bars) // loser's bar at 40%
        assertEquals(listOf<Long?>(null, null), f.scores) // only live games tint a score
        assertEquals(0xFFC4CED4, f.focusTint)

        val p = CourtsideScores.rowColors(later)
        assertEquals(listOf(0xFF3AA35B to 1f, 0xFF2F6BC8 to 1f), p.bars)
        assertEquals(listOf<Long?>(null, null), p.scores)
    }

    @Test fun tiedLiveGameTintsNoScore() {
        val tied = CourtsideScores.parseScores(rows).first().let { g -> g.copy(teams = g.teams.map { it.copy(score = "90") }) }
        assertEquals(listOf<Long?>(null, null), CourtsideScores.rowColors(tied).scores)
    }

    // ravine#22: Courtside's GET /api/tv/notable (courtside#249), from a fixture in its response shape.
    @Test fun parsesNotableLines() {
        val text = javaClass.getResourceAsStream("/courtside/tv-notable.json")!!.bufferedReader().readText()
        val rows = CourtsideScores.parseNotable(text)
        assertEquals(listOf("Luka Doncic", "Brock Bowers", "Cam Thomas", "Kirill Kaprizov"), rows.map { it.name })
        val luka = rows[0]
        assertEquals("LAL", luka.team)
        assertEquals(0xFF8F6AC7, luka.teamColor)
        assertEquals("Triple-double", luka.label)
        assertEquals("achievement", luka.type)
        assertEquals("34 PTS · 12 REB · 11 AST", luka.statLine)
        assertEquals("W 121–110 vs UTAH", luka.context)
        assertTrue(luka.onRoster)
        assertEquals("NBA" to "401810101", luka.feed to luka.eventId)
        assertEquals("rough", rows[2].type)
        assertNull(rows[2].context) // empty context → none
        assertEquals(0xFFD8D8DC, rows[3].teamColor) // unreadable colour → neutral
        assertTrue(!rows[3].onRoster) // missing → false
        assertTrue(CourtsideScores.parseNotable("[]").isEmpty())
    }

    @Test fun highlightThumbnailUsesOnlyAValidVideoId() {
        val id = "AZ09abCde_-"
        val highlight = CourtsideScores.Highlight("Title is ignored", id)
        assertEquals("https://i.ytimg.com/vi/$id/mqdefault.jpg", highlight.thumbnailUrl())
        listOf("", "fixture000", "fixture00001", "AZ09abCde?/", " $id", "$id\n").forEach { invalid ->
            assertNull(highlight.copy(videoId = invalid).thumbnailUrl())
        }
    }

    @Test fun parsesGameHeadline() {
        assertEquals(
            "Bears rally past Packers with late drive",
            CourtsideScores.parseDetail("""{"headline":"  Bears rally past Packers with late drive "}""").headline,
        )
        assertNull(CourtsideScores.parseDetail("{}").headline)
        assertNull(CourtsideScores.parseDetail("""{"headline":""}""").headline)
        assertNull(CourtsideScores.parseDetail("""{"headline":"   "}""").headline)
        assertNull(CourtsideScores.parseDetail("""{"headline":null}""").headline)
    }

    @Test fun parsesUpToThreeValidHighlightVideos() {
        val detail = CourtsideScores.parseDetail(
            """{"highlights":[
              {"title":"Bad ID","videoId":"watch?v=invalid"},
              {"title":"  Full game recap  ","videoId":"fixture0001"},
              {"title":"Duplicate","videoId":"fixture0001"},
              {"title":"Fourth quarter","videoId":"fixture0002"},
              {"title":" ","videoId":"fixture0003"},
              {"title":"Game-winning drive","videoId":"fixture0004"},
              {"title":"Fourth valid clip","videoId":"fixture0005"}]}""",
        )
        assertEquals(
            listOf(
                CourtsideScores.Highlight("Full game recap", "fixture0001"),
                CourtsideScores.Highlight("Fourth quarter", "fixture0002"),
                CourtsideScores.Highlight("Game-winning drive", "fixture0004"),
            ),
            detail.highlights,
        )
        assertTrue(CourtsideScores.parseDetail("{}").highlights.isEmpty())
        assertTrue(CourtsideScores.parseDetail("""{"highlights":null}""").highlights.isEmpty())
    }

    // ravine#98: GET /api/tv/notes (courtside#305), and which note Your teams shows.
    @Test fun dailyNotesPickTonightThenRundownThenNothing() {
        val now = 1_765_000_000_000L
        fun notes(rundown: String?, tonight: String?, until: Long?) = CourtsideScores.parseNotes(
            org.json.JSONObject()
                .put("rundown", rundown?.let { org.json.JSONObject().put("text", it) } ?: org.json.JSONObject.NULL)
                .put("tonight", tonight?.let { t -> org.json.JSONObject().put("text", t).also { o -> until?.let { o.put("until", it) } } } ?: org.json.JSONObject.NULL)
                .toString(),
        )
        val both = notes("Last night…", "Tonight…", now + 60_000)
        assertEquals("Last night…", both.rundown)
        assertEquals(now + 60_000, both.tonightUntil)
        assertEquals(CourtsideScores.DailyNote("Tonight", "Tonight…"), CourtsideScores.noteToShow(both, now))
        // Tonight's note past its `until` falls back to the morning rundown.
        assertEquals(CourtsideScores.DailyNote("This morning", "Last night…"), CourtsideScores.noteToShow(both, now + 60_000))
        assertEquals(CourtsideScores.DailyNote("This morning", "Last night…"), CourtsideScores.noteToShow(notes("Last night…", null, null), now))
        assertNull(CourtsideScores.noteToShow(notes(null, null, null), now))
        assertNull(CourtsideScores.noteToShow(notes(null, "Tonight…", now - 1), now))
        assertNull(CourtsideScores.noteToShow(null, now))
    }
}
