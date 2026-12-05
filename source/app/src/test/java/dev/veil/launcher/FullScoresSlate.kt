package dev.veil.launcher

import dev.veil.launcher.data.CourtsideScores

/** A busy scoreboard shared by the state checks and the TV preview. */
internal fun fullScoresSlate(leagues: List<String> = CourtsideScores.LEAGUE_ORDER): String =
    leagues.joinToString(",", """{"games":[""", "]}") { league ->
        val (state, status) = when (league) {
            "NFL", "NHL" -> "in" to "Live"
            "MLS" -> "post" to "Final"
            else -> "pre" to "7:00 PM"
        }
        """{"id":"$league-1","eventId":"1","league":"$league","feed":"$league","state":"$state",
            "status":"$status","date":"2026-12-05T23:00:00Z","favorite":${league in listOf("NFL", "NBA", "NHL")},
            "teams":[{"id":"1","name":"North City","abbr":"NC","score":"2"},
                     {"id":"2","name":"South City","abbr":"SC","score":"1"}]}"""
    }
