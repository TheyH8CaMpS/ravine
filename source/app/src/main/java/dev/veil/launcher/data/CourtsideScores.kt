package dev.veil.launcher.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Courtside's scores for the Scores panel (PROJECT.md D49): the day's games, one game's page and standings,
 * from Courtside's TV routes (/api/tv/scores, /api/tv/game, /api/tv/standings). Parsing is pure and unit-tested.
 */
object CourtsideScores {
    data class Team(
        val id: String, val abbr: String, val name: String, val logo: String?, val color: Long,
        val score: String, val record: String, val result: String?,
    )

    data class Score(
        val id: String, val eventId: String, val feed: String, val league: String, val startMs: Long,
        val state: String, val status: String, val favorite: Boolean, val pick: String?, val situation: String?,
        /** "2 · CBS Los Angeles", from the provider guide TiviMate uses. */
        val channel: String?, val teams: List<Team>,
        val period: Int = 0,
        /** Courtside's close-and-late. */
        val clutch: Boolean = false,
        /** Courtside's "worth an alert" for games beyond your teams: (kind, text), e.g. ("upset", "Upset · …"). */
        val notable: Pair<String, String>? = null,
    ) {
        val live get() = state == "in"
        val final get() = state == "post"
        val canWatch get() = !final
        fun showsLive(stale: Boolean) = live && !stale
        fun team(id: String?) = teams.firstOrNull { it.id == id }
    }

    data class Compare(val label: String, val values: List<String>, val bars: List<Int>?, val winner: String?)
    data class Performer(val teamId: String, val label: String, val athlete: String, val line: String)
    data class Moment(val teamId: String?, val period: String, val clock: String, val text: String, val score: String?)
    data class Highlight(val title: String, val videoId: String) {
        fun thumbnailUrl(): String? =
            if (videoIdPattern.matches(videoId)) "https://i.ytimg.com/vi/$videoId/mqdefault.jpg" else null
    }
    data class Detail(
        val teamIds: List<String>, val compare: List<Compare>, val performers: List<Performer>, val moments: List<Moment>,
        val highlights: List<Highlight> = emptyList(),
        /** Courtside's one-line recap of the game; null when it has none. */
        val headline: String? = null,
    )
    private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")

    /** One of Courtside's Notable lines (GET /api/tv/notable, courtside#249); [feed] + [eventId] open its game. */
    data class Notable(
        val league: String, val name: String, val team: String, val teamColor: Long, val label: String, val type: String,
        val statLine: String, val context: String?, val onRoster: Boolean, val feed: String, val eventId: String,
    )

    data class StandingRow(
        val abbr: String, val name: String, val record: String, val gamesBack: String?, val points: String?, val streak: String?,
        val teamId: String? = null, val logo: String? = null, val color: Long? = null,
        val rank: Int? = null, val previousRank: Int? = null,
    )
    data class StandingGroup(val name: String, val rows: List<StandingRow>, val logo: String? = null)
    data class Standings(val season: String, val groups: List<StandingGroup>, val inSeason: Boolean = false)
    data class StandingTable(val rows: List<StandingRow>, val cutoffs: List<Int>)

    private val footballConferences = setOf("afc", "nfc", "american football", "national football")
    private val eastWestConferences = setOf("east", "west", "eastern", "western")

    /** Leagues in the order the tabs show them. */
    val LEAGUE_ORDER = listOf("NFL", "NBA", "NHL", "NCAAF", "MLB", "WNBA", "EPL", "MLS", "UFC")
    fun leagueLabel(league: String) = when (league) { "NCAAF" -> "CFB"; "EPL" -> "Premier League"; else -> league }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.str(key: String): String? = optString(key, "").takeIf { has(key) && !isNull(key) && it.isNotBlank() }

    private fun argb(hex: String?): Long? =
        hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.takeIf { it >= 0 }?.let { 0xFF000000 or it }

    fun color(hex: String?): Long = argb(hex) ?: 0xFFD8D8DC

    fun startMs(iso: String?): Long = runCatching {
        // ESPN times can omit seconds ("2026-11-22T21:25Z").
        java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    }.getOrDefault(0L)

    private val matchupSeparator = Regex("""@|\b(?:at|vs?)\b\.?""", RegexOption.IGNORE_CASE)
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")

    private fun words(text: String) = nonWord.replace(text.lowercase(), " ").trim()

    private fun Team.matchesSide(text: String): Boolean {
        val side = words(text)
        if (side.isEmpty()) return false
        val teamName = words(name)
        // The guide can use a full name where the feed has a short name, or just the nickname.
        return listOf(teamName, words(abbr)).any { it.isNotEmpty() && " $side ".contains(" $it ") } ||
            teamName.endsWith(" $side")
    }

    private fun channelLabel(channel: JSONObject, teams: List<Team>): String? {
        val name = CourtsideGuide.cleanName(channel.str("name") ?: return null)
        if (name.isEmpty()) return null
        if (teams.size == 2) {
            val (away, home) = teams
            for (separator in matchupSeparator.findAll(name)) {
                val left = name.substring(0, separator.range.first)
                val right = name.substring(separator.range.last + 1)
                if ((away.matchesSide(left) && home.matchesSide(right)) ||
                    (home.matchesSide(left) && away.matchesSide(right))) return null
            }
        }
        return channel.str("number")?.trim()?.let { "$it · $name" } ?: name
    }

    fun parseScores(text: String): List<Score> = JSONObject(text).optJSONArray("games").objects().map { g ->
        val teams = g.optJSONArray("teams").objects().map { t ->
            Team(
                t.optString("id"), t.optString("abbr"), t.optString("name"), t.str("logo"), color(t.str("color")),
                t.optString("score"), t.optString("record"), t.str("result"),
            )
        }
        Score(
            id = g.optString("id"), eventId = g.optString("eventId"), feed = g.optString("feed"),
            league = g.optString("league"), startMs = startMs(g.str("date")), state = g.optString("state"),
            status = g.optString("status"), favorite = g.optBoolean("favorite"), pick = g.str("pick"),
            situation = g.str("situation"),
            channel = g.optJSONObject("channel")?.let { channelLabel(it, teams) },
            period = g.optInt("period"), clutch = g.optBoolean("clutch"),
            notable = g.optJSONObject("notable")?.let { n -> n.str("kind")?.let { k -> k to n.optString("text") } },
            teams = teams,
        )
    }

    fun parseDetail(text: String): Detail {
        val o = JSONObject(text)
        val ids = o.optJSONArray("teamIds")
        return Detail(
            teamIds = (0 until (ids?.length() ?: 0)).map { ids!!.optString(it) },
            compare = o.optJSONArray("compare").objects().map { c ->
                val v = c.optJSONArray("values"); val b = c.optJSONArray("bars")
                Compare(
                    c.optString("label"), (0 until (v?.length() ?: 0)).map { v!!.optString(it) },
                    b?.takeIf { it.length() == 2 }?.let { listOf(it.optInt(0), it.optInt(1)) }, c.str("winner"),
                )
            },
            performers = o.optJSONArray("performers").objects().map {
                Performer(it.optString("teamId"), it.optString("label"), it.optString("athlete"), it.optString("line"))
            },
            moments = o.optJSONArray("moments").objects().map {
                Moment(it.str("teamId"), it.optString("period"), it.optString("clock"), it.optString("text"), it.str("score"))
            },
            highlights = o.optJSONArray("highlights").objects().mapNotNull {
                val videoId = (it.opt("videoId") as? String)?.takeIf(videoIdPattern::matches) ?: return@mapNotNull null
                val title = (it.opt("title") as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                Highlight(title, videoId)
            }.distinctBy { it.videoId }.take(3),
            headline = o.str("headline")?.trim(),
        )
    }

    /**
     * Courtside's two stored AI notes for the day (GET /api/tv/notes, courtside#305): the morning rundown of last
     * night and Tonight's note, which is valid until [tonightUntil] (epoch ms). Display only (ravine#98).
     */
    data class DailyNotes(val rundown: String?, val tonight: String?, val tonightUntil: Long?)

    /** The one note Your teams shows: (eyebrow, text). Tonight's while it hasn't expired, else the rundown. */
    data class DailyNote(val eyebrow: String, val text: String)

    fun parseNotes(text: String): DailyNotes {
        val o = JSONObject(text)
        val tonight = o.optJSONObject("tonight")
        return DailyNotes(
            rundown = o.optJSONObject("rundown")?.str("text"),
            tonight = tonight?.str("text"),
            tonightUntil = tonight?.takeIf { it.has("until") && !it.isNull("until") }?.optLong("until")?.takeIf { it > 0 },
        )
    }

    fun noteToShow(notes: DailyNotes?, now: Long): DailyNote? = when {
        notes == null -> null
        notes.tonight != null && (notes.tonightUntil == null || notes.tonightUntil > now) -> DailyNote("Tonight", notes.tonight)
        notes.rundown != null -> DailyNote("This morning", notes.rundown)
        else -> null
    }

    /** `/api/tv/notable`: a JSON array, best first. Rows without a stat line or a game to open are skipped. */
    fun parseNotable(text: String): List<Notable> = JSONArray(text).objects().mapNotNull { o ->
        val statLine = o.str("statLine") ?: return@mapNotNull null
        val eventId = o.str("eventId") ?: return@mapNotNull null
        Notable(
            league = o.optString("league"), name = o.optString("name"), team = o.optString("team"),
            teamColor = color(o.str("teamColor")), label = o.optString("label"), type = o.optString("type"),
            statLine = statLine, context = o.str("context"), onRoster = o.optBoolean("onRoster"),
            feed = o.optString("feed"), eventId = eventId,
        )
    }

    fun parseStandings(text: String): Standings? {
        val payload = JSONObject(text)
        val s = payload.optJSONObject("standings") ?: return null
        return Standings(
            s.optString("season"),
            s.optJSONArray("groups").objects().map { g ->
                StandingGroup(
                    name = g.optString("name"),
                    rows = g.optJSONArray("rows").objects().map { r ->
                        StandingRow(
                            r.optString("abbr"), r.optString("name"), r.optString("record"), r.str("gamesBack"), r.str("points"), r.str("streak"),
                            teamId = r.str("teamId"), logo = r.str("logo"), color = argb(r.str("color")),
                            rank = r.optInt("rank").takeIf { it in 1..25 },
                            previousRank = r.optInt("previousRank").takeIf { it in 1..25 },
                        )
                    },
                    logo = g.str("logo"),
                )
            },
            inSeason = payload.opt("inSeason") == true,
        )
    }

    /** Boundaries separate conference seeds. Divisions and tables ending at the boundary have no line. */
    fun standingTable(league: String, group: StandingGroup): StandingTable {
        val conference = group.name.trim().lowercase().removeSuffix(" conference")
        val cutoffs = when {
            league == "NFL" && conference in footballConferences -> listOf(7)
            league == "NBA" && conference in eastWestConferences -> listOf(6, 10)
            league == "NHL" && conference in eastWestConferences -> listOf(8)
            else -> emptyList()
        }
        val rows = if (league == "NHL" && cutoffs.isNotEmpty() && group.rows.all { it.points?.toIntOrNull() != null }) {
            group.rows.sortedByDescending { it.points?.toIntOrNull() }
        } else group.rows
        return StandingTable(rows, cutoffs.filter { it < rows.size })
    }

    /**
     * How a game row in the list uses team colours (ravine#20), all from the API's readable `color`: a bar per team
     * (a final's loser at 40%), the live leader's score in its colour, and the focused row's tint from the home
     * team (Courtside lists away first, home second). Pure, unit-tested.
     */
    data class RowColors(val bars: List<Pair<Long, Float>>, val scores: List<Long?>, val focusTint: Long)

    fun rowColors(g: Score, stale: Boolean = false): RowColors {
        val points = g.teams.map { it.score.trim().toDoubleOrNull() }
        val leader = if (g.showsLive(stale) && points.size == 2 && points[0] != null && points[1] != null && points[0] != points[1]) {
            if (points[0]!! > points[1]!!) 0 else 1
        } else -1
        return RowColors(
            bars = g.teams.map { it.color to if (g.final && it.result == "loss") 0.4f else 1f },
            scores = g.teams.mapIndexed { i, t -> if (i == leader) t.color else null },
            focusTint = (g.teams.getOrNull(1) ?: g.teams.firstOrNull())?.color ?: color(null),
        )
    }

    /** "Q3" style period labels for moments: football and basketball quarters, hockey periods, baseball halves. */
    fun periodLabel(feed: String, period: String): String = when {
        period.startsWith("Top") || period.startsWith("Bottom") -> period.replace("Bottom", "Bot")
        feed in setOf("NFL", "NCAAF", "NBA", "WNBA") -> period.toIntOrNull()?.let { if (it > 4) "OT" else "Q$it" } ?: period
        feed == "NHL" -> period.toIntOrNull()?.let { if (it > 3) "OT" else "P$it" } ?: period
        else -> period
    }
}
