package dev.veil.launcher.data

import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.ln
import kotlin.random.Random

/** The inputs that can change the rotation between two ticks. */
data class WallpaperRotation(
    val day: LocalDate,
    val night: Boolean,
    val team: String?,
    val moment: String?,
) {
    fun order(photos: List<Wallpaper>, votes: Map<String, PhotoVote> = emptyMap()): List<Wallpaper> {
        val available = photos.filter { votes[it.id] != PhotoVote.HIDE }
        val moodScores = mutableMapOf<String, Int>()
        for (photo in photos) {
            val mood = photo.mood ?: continue
            val vote = votes[photo.id] ?: continue
            moodScores[mood] = moodScores.getOrDefault(mood, 0) + vote.weight
        }
        val teamPhotos = if (team == null) emptyList() else available.filter { it.team == team }
        val featured = when (moment) {
            "game" -> teamPhotos.filter { it.moment == "game" || it.moment == "any" }
            "pregame", "win" -> teamPhotos.filter { it.moment == moment }
                .ifEmpty { teamPhotos.filter { it.moment == "any" } }
            else -> emptyList()
        }
        val eligible = featured.ifEmpty {
            val season = when (day.monthValue) {
                in 3..5 -> "spring"
                in 6..8 -> "summer"
                in 9..11 -> "fall"
                else -> "winter"
            }
            val time = if (night) "night" else "day"
            available.filter { it.team == null && ("any" in it.seasons || season in it.seasons) &&
                (it.time == "any" || it.time == time) }
        }
        val random = Random(day.toEpochDay())
        val firstRecentDay = day.minusDays(13)
        // One exponential draw per photo gives a weighted shuffle without replacement.
        return eligible.map { photo ->
            val recency = if (photo.added != null && photo.added in firstRecentDay..day) 3 else 1
            // Each net vote shifts the mood by 15%, capped at ±30%. The shuffle still draws each photo once.
            val score = (moodScores[photo.mood] ?: 0).coerceIn(-2, 2)
            val weight = recency * (1.0 + 0.15 * score)
            photo to -ln(1.0 - random.nextDouble()) / weight
        }.sortedBy { it.second }.map { it.first }
    }

    companion object {
        fun at(now: ZonedDateTime, games: List<Game>): WallpaperRotation {
            val day = now.toLocalDate()
            val ms = now.toInstant().toEpochMilli()
            val finalDay = if (now.hour < 6) day.minusDays(1) else day
            val earliestFinal = finalDay.atStartOfDay(now.zone).toInstant().toEpochMilli()
            val game = games.filter { it.state == Game.State.LIVE }.minByOrNull { it.startMs }
                // As on the game strip, allow a delayed switch from scheduled to live.
                ?: games.filter { it.state == Game.State.PRE && it.startMs in (ms - 4 * 3_600_000L)..(ms + 3_600_000L) }
                    .minByOrNull { it.startMs }
                ?: games.filter { it.state == Game.State.FINAL && it.startMs in earliestFinal..ms }
                    .maxByOrNull { it.startMs }?.takeIf { it.won == true }
            val moment = when (game?.state) {
                Game.State.PRE -> "pregame"
                Game.State.LIVE -> "game"
                Game.State.FINAL -> "win"
                null -> null
            }
            return WallpaperRotation(day, now.hour !in 6..17, game?.team?.key, moment)
        }
    }
}
