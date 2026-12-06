package dev.veil.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.focusable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import dev.veil.launcher.LauncherState
import dev.veil.launcher.data.CourtsideScores
import dev.veil.launcher.data.CourtsideScores.Score
import dev.veil.launcher.data.LIVE_SCORE_MAX_AGE_MS
import dev.veil.launcher.data.MyTeams
import dev.veil.launcher.data.Game
import dev.veil.launcher.data.TeamScheduleSummary
import dev.veil.launcher.data.YouTubeShows
import dev.veil.launcher.state.GameDayState
import dev.veil.launcher.state.ScoresState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

// Scores panel (PROJECT.md D49): Courtside's scoreboard in a sheet from the right, the photo still in view.
// Two levels only: the list (tabs by league) and a game's page; Back always goes up one.

private val Live = Color(0xFFE07A5F)
private val Dim get() = Veil.Text.copy(alpha = 0.55f)
private val Faint get() = Veil.Text.copy(alpha = 0.12f)

internal object ScoreLogoStyle {
    val precision = Precision.EXACT
    val filterQuality = FilterQuality.High
    fun decodeSize(drawnPx: Int) = drawnPx * 2
}

@Composable
fun ScoresPanel(state: LauncherState) {
    BackHandler { Sfx.back(); state.scores.back() }
    ScoresPanelContent(state.scores, state.gameDay, state::showToast)
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun ScoresPanelContent(s: ScoresState, gameDay: GameDayState, onMessage: (String) -> Unit) {
    val now = scoreClock(s.lastGoodAt)
    val stale = s.staleSince(now) != null
    // Keep it current while open: scores every 30 s, the open game's page with them.
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            s.refresh()
            if (s.game?.live == true && !s.detailFailed) s.refreshDetail()
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.1f), 0.5f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.7f)),
            ),
        )
        Box(
            Modifier.align(Alignment.CenterEnd).width(430.dp).fillMaxHeight()
                .background(ThemeState.current.bg.copy(alpha = 0.95f))
                .clearAndSetSemantics { }
                // Keep the remote inside the sheet (Home is still composed underneath).
                .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(),
        ) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(Veil.Text.copy(alpha = 0.1f)))
            Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 34.dp, top = 28.dp, bottom = 18.dp)) {
                val g = s.game
                if (g == null) ScoreList(gameDay, s, now, stale) else GamePage(gameDay, s, g, stale, onMessage)
            }
        }
    }
}

/** Recompose at the freshness boundary even when the next network request is still pending. */
@Composable
internal fun scoreClock(fetchedAt: Long?): Long {
    var now by remember(fetchedAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(fetchedAt) {
        now = System.currentTimeMillis()
        val remaining = fetchedAt?.let { it + LIVE_SCORE_MAX_AGE_MS + 1 - now } ?: 0L
        if (remaining > 0) { delay(remaining); now = System.currentTimeMillis() }
    }
    return now
}

private const val SCORE_LOAD_FAILED = "Couldn't load. Press OK to retry"

// ---- The list ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.ScoreList(gameDay: GameDayState, s: ScoresState, now: Long, stale: Boolean) {
    val context = LocalContext.current
    val firstRow = remember { FocusRequester() }
    val games = s.gamesFor(s.tab)
    val zone = ZoneId.systemDefault()
    val offDay = if (s.tab == ScoresState.YOURS) gameDay.offDaySummaries(now, zone, s.games) else emptyList()
    val cards = offDay.filter { it.inSeason }
    val leagues = cards.map { it.team.league.label }.distinct()
    LaunchedEffect(s.tab, leagues) { if (s.tab == ScoresState.YOURS) s.loadStandings(leagues) }
    var focusedCardHasPage by remember(s.tab) { mutableStateOf<Boolean?>(null) }
    val summariesOnly = games.isEmpty() && offDay.isNotEmpty()
    Eyebrow("Courtside")
    Text("Scores", style = Type.Title, fontSize = 18.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 3.dp))
    Text(
        listOfNotNull(
            java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d")),
            s.asOfLabel(now) { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it)) },
            "Updating…".takeIf { s.updating },
        ).joinToString("  ·  "),
        style = Type.Body, fontSize = 8.sp, color = Dim,
    )
    val tabs = s.tabs
    // Left/Right anywhere in the list moves between tabs; the tabs themselves are labels, not stops.
    fun step(delta: Int) {
        val i = (tabs.indexOf(s.tab) + delta).coerceIn(0, tabs.lastIndex)
        if (tabs[i] != s.tab) { Sfx.move(1.05f); s.selectTab(tabs[i]) }
    }
    val selectedTab = remember { BringIntoViewRequester() }
    Row(
        Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 2.dp).horizontalScroll(rememberScrollState()),
        // Tight enough that every tab, Yesterday included (ravine#100), fits on one line at 1920×1080.
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        tabs.forEach { t ->
            val selected = t == s.tab
            val modifier = if (selected) Modifier.bringIntoViewRequester(selectedTab) else Modifier
            Tab(CourtsideScores.leagueLabel(t), selected, modifier)
        }
    }
    LaunchedEffect(s.tab, tabs) { selectedTab.bringIntoView() }
    val rowKeys = Modifier.onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) false
        else when (it.key) { Key.DirectionLeft -> { step(-1); true }; Key.DirectionRight -> { step(1); true }; else -> false }
    }
    if (s.tab == ScoresState.STANDINGS) {
        StandingsView(s, gameDay.teams, firstRow, rowKeys)
    } else if (s.tab == ScoresState.NOTABLE) {
        NotableView(s, firstRow, rowKeys)
    } else if (s.tab == ScoresState.YESTERDAY) {
        YesterdayView(s, context, firstRow, rowKeys)
    } else {
        val sections = listOf(
            (if (stale) "Last reported" else "Live now") to games.filter { it.live },
            "Later today" to games.filter { !it.live && !it.final }.sortedBy { it.startMs },
            "Final" to games.filter { it.final },
        ).filter { it.second.isNotEmpty() }
        val list = key(s.tab) { rememberLazyListState() }
        // The list holds focus on off days so Left/Right still work without focusing each summary.
        val listFocus = if (summariesOnly && cards.isEmpty()) Modifier.focusRequester(firstRow).then(rowKeys).focusable() else Modifier
        LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth().then(listFocus)) {
            sections.forEachIndexed { i, (name, gs) ->
                item(key = "h-$name") { Section(name) }
                itemsIndexed(gs, key = { _, g -> g.id }) { index, g ->
                    val m = if (i == 0 && index == 0) Modifier.focusRequester(firstRow) else Modifier
                    val keys = m.then(rowKeys).onFocusChanged { if (it.isFocused) focusedCardHasPage = null }
                    if (s.tab == ScoresState.YOURS) {
                        GameDayCard(g, s, stale, keys) { Sfx.open(); s.openGame(g) }
                    } else GameRow(g, context, keys, stale, showLeague = s.tab == ScoresState.MORE) { Sfx.open(); s.openGame(g) }
                }
            }
            itemsIndexed(cards, key = { _, it -> it.team.key }) { index, summary ->
                val anchor = if (sections.isEmpty() && index == 0) Modifier.focusRequester(firstRow) else Modifier
                val page = s.cachedPage(summary.last)
                TeamCard(summary, s, zone, now, anchor.then(rowKeys).onFocusChanged {
                    if (it.isFocused) focusedCardHasPage = page != null
                }) { page?.let(s::openCached) }
            }
            // Courtside's daily note (ravine#98): below the cards, above the out-of-season lines. Not focusable.
            if (s.tab == ScoresState.YOURS) s.dailyNote(now)?.let { note -> item(key = "daily-note") { DailyNote(note) } }
            itemsIndexed(offDay.filterNot { it.inSeason }, key = { _, it -> it.team.key }) { _, summary ->
                val date = summary.next?.let { Instant.ofEpochMilli(it.startMs).atZone(zone).format(DateTimeFormatter.ofPattern("MMM d")) }
                val label = when {
                    date == null -> "Season over"
                    summary.team.league.label == "MLB" -> "Opening Day $date"
                    else -> "Next game $date"
                }
                Note("${summary.team.name} · $label")
            }
            if (sections.isEmpty() && offDay.isEmpty()) item {
                NoteRow(
                    when {
                        s.failed -> "Courtside unreachable. Retrying shortly."
                        s.loading && s.games.isEmpty() -> "Loading…"
                        else -> "No games today."
                    },
                    Modifier.focusRequester(firstRow).then(rowKeys),
                )
            }
        }
    }
    Hint(when {
        s.tab == ScoresState.STANDINGS -> "▲ ▼ scroll  ·  ◀ ▶ tabs  ·  Back close"
        focusedCardHasPage == false || (summariesOnly && focusedCardHasPage != true) -> "◀ ▶ tabs  ·  Back close"
        else -> "OK game details  ·  ◀ ▶ tabs  ·  Back close"
    })
    // Focus sits on the first row of the tab (a game, a team, or the "nothing today" line), re-placed whenever
    // the tab or its content changes underneath it.
    val shape = when (s.tab) {
        ScoresState.STANDINGS -> s.standings.size
        ScoresState.NOTABLE -> s.notable.size
        else -> games.size
    }
    LaunchedEffect(s.tab, shape, summariesOnly, cards.firstOrNull()?.team?.key, s.standingsFailed, s.yesterdayFailed, s.yesterdayLoaded) { delay(60); runCatching { firstRow.requestFocus() } }
}

internal fun standingLabel(place: Int, conference: String): String {
    val suffix = if (place % 100 in 11..13) "th" else when (place % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    val short = when (conference.lowercase()) {
        "american football conference", "afc" -> "AFC"
        "national football conference", "nfc" -> "NFC"
        "western conference", "west" -> "West"
        "eastern conference", "east" -> "East"
        "american league", "al" -> "AL"
        "national league", "nl" -> "NL"
        else -> conference
    }
    return "$place$suffix in $short"
}

private fun Game.outcome() = when {
    ourScore == theirScore -> "T"
    won == true -> "W"
    else -> "L"
}

@Composable
private fun CardLogo(url: String?, abbr: String, color: Color, size: Dp) {
    val context = LocalContext.current
    val fallback: @Composable () -> Unit = {
        Box(Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Text(abbr, fontSize = (size.value / 3).sp, maxLines = 1)
        }
    }
    if (url.isNullOrBlank()) fallback() else {
        val sizePx = with(LocalDensity.current) { size.roundToPx() }
        val request = remember(url, context, sizePx) {
            ImageRequest.Builder(context).data(url)
                .size(ScoreLogoStyle.decodeSize(sizePx))
                .precision(ScoreLogoStyle.precision)
                .setParameter("score_logo_size", sizePx).build()
        }
        coil.compose.SubcomposeAsyncImage(request, null, Modifier.size(size), error = { fallback() })
    }
}

@Composable
private fun TeamCard(summary: TeamScheduleSummary, s: ScoresState, zone: ZoneId, now: Long, modifier: Modifier, click: () -> Unit) {
    val next = summary.next ?: return
    val team = summary.team
    val groups = s.standings.firstOrNull { it.first == team.league.label }?.second?.groups.orEmpty()
    val group = groups.firstOrNull { g -> g.rows.any { it.teamId == team.espnId } }
    val standing = group?.rows?.firstOrNull { it.teamId == team.espnId }
    val opponent = groups.flatMap { it.rows }.firstOrNull { it.abbr == next.opponentAbbr }
    val day = Instant.ofEpochMilli(next.startMs).atZone(zone)
    val days = day.toLocalDate().toEpochDay() - Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
    val whenDay = when (days) {
        0L -> "Today"
        1L -> "Tomorrow"
        in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEEE"))
        else -> day.format(DateTimeFormatter.ofPattern("MMM d"))
    }
    val time = android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(Date(next.startMs))
    Surface(onClick = click, modifier = modifier.testTag("team-card-${team.key}").fillMaxWidth().padding(vertical = 2.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(7.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Veil.Text.copy(alpha = 0.04f), contentColor = Veil.Text,
            focusedContainerColor = Veil.Text.copy(alpha = 0.12f), focusedContentColor = Veil.Text),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val abbr = next.teamAbbr.ifBlank { when (team.key) { "dodgers" -> "LAD"; "lakers" -> "LAL"; else -> "LV" } }
                CardLogo(next.teamLogo ?: standing?.logo, abbr, Color(team.color), 22.dp)
                Text(team.name, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                if (standing != null) {
                    val place = CourtsideScores.standingTable(team.league.label, group).rows.indexOf(standing) + 1
                    val standingLabel = listOfNotNull(standing.record.takeIf { it.isNotBlank() },
                        group.name.takeIf { it.isNotBlank() && place > 0 }?.let { standingLabel(place, it) })
                    if (standingLabel.isNotEmpty()) Text(standingLabel.joinToString(" · "), fontSize = 8.sp, color = Dim)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                CardLogo(next.opponentLogo ?: opponent?.logo, next.opponentAbbr.ifBlank { next.opponent.take(3).uppercase() }, Dim, 15.dp)
                Text("Next  ·  ${if (next.home) "vs" else "at"} ${next.opponent}  ·  $whenDay  ·  $time", fontSize = 9.sp)
            }
            summary.last?.let { Text("Last  ·  ${it.outcome()} ${it.ourScore}–${it.theirScore} ${if (it.home) "vs" else "at"} ${it.opponent}", fontSize = 9.sp) }
            if (summary.results.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Form", fontSize = 8.sp, color = Dim)
                summary.results.forEach { Text(it.outcome(), fontSize = 8.sp, color = when (it.outcome()) {
                    "W" -> Color(0xff9bc7a4); "L" -> Color(0xffd49a95); else -> Dim
                }) }
            }
            Standout(s, team.league.label, setOf(next.teamAbbr.ifBlank {
                when (team.key) { "dodgers" -> "LAD"; "lakers" -> "LAL"; else -> "LV" }
            }))
            if (summary.upcoming.size > 1) Text(summary.upcoming.drop(1).joinToString(" · ") {
                val date = Instant.ofEpochMilli(it.startMs).atZone(zone)
                val daysAway = date.toLocalDate().toEpochDay() - Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
                val weekday = date.format(DateTimeFormatter.ofPattern(if (daysAway in 0L..6L) "EEE" else "MMM d"))
                "$weekday ${if (it.home) "vs" else "at"} ${it.opponentAbbr.ifBlank { it.opponent }}"
            }, fontSize = 8.sp, color = Dim)
        }
    }
}

@Composable
private fun Tab(label: String, selected: Boolean, modifier: Modifier) {
    Column(modifier.padding(horizontal = 3.dp, vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, maxLines = 1, softWrap = false, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp, color = if (selected) Veil.Text else Dim)
        Box(Modifier.padding(top = 2.dp).width(14.dp).height(1.dp).background(if (selected) Veil.Accent else Color.Transparent))
    }
}

/**
 * The team's standout Notable line (ravine#105): only `achievement` lines, never a rough or mixed night. Notable
 * responses cover one day; prefer a later game when its start is already in the scoreboard.
 */
internal fun standoutLine(
    notable: List<CourtsideScores.Notable>, games: List<Score>, league: String, abbreviations: Set<String>,
): CourtsideScores.Notable? {
    val abbrs = abbreviations.map(String::uppercase)
    return notable.filter { it.type == "achievement" && it.league == league && it.team.uppercase() in abbrs }
        .maxByOrNull { n -> games.firstOrNull { it.feed == n.feed && it.eventId == n.eventId }?.startMs ?: 0L }
}

/** "Statement game · Luka Doncic · 45 PTS · 12 REB · 11 AST"; the label leads when Courtside sends one. */
internal fun standoutText(n: CourtsideScores.Notable): String =
    listOf(n.label, n.name, n.statLine).filter { it.isNotBlank() }.joinToString(" · ")

/**
 * A pregame card's status from the owner's team's side (ravine#105): "4:00 PM · at Thunder · ESPN 2". Courtside lists
 * away first, home second. With none or both of [ours] in the game, only the time and channel.
 */
internal fun pregameStatus(time: String, g: Score, ours: Set<String>): String {
    val mine = g.teams.indices.filter { g.teams[it].id in ours }
    val side = mine.singleOrNull()?.let { i ->
        g.teams.getOrNull(1 - i)?.let { other -> "${if (i == 1) "vs" else "at"} ${other.name}" }
    }
    return listOfNotNull(time, side, g.channel).joinToString(" · ")
}

@Composable
private fun Standout(s: ScoresState, league: String, abbreviations: Set<String>) {
    standoutLine(s.notable, s.games, league, abbreviations)?.let { Text(standoutText(it), fontSize = 8.sp, color = Dim) }
}

@Composable
private fun GameDayCard(g: Score, s: ScoresState, stale: Boolean, modifier: Modifier, click: () -> Unit) {
    val context = LocalContext.current
    val live = g.showsLive(stale)
    Surface(onClick = click, modifier = modifier.testTag("game-day-card-${g.id}").fillMaxWidth().padding(vertical = 2.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(7.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Veil.Text.copy(alpha = 0.04f), contentColor = Veil.Text,
            focusedContainerColor = Veil.Text.copy(alpha = 0.12f), focusedContentColor = Veil.Text),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val mine = MyTeams.all.filter { it.league.label == g.league }.map { it.espnId }.toSet()
                Text(when {
                    g.live && stale -> "Last reported · ${g.status}"
                    g.state == "pre" -> pregameStatus(statusText(context, g), g, mine)
                    else -> statusText(context, g)
                },
                    Modifier.weight(1f), fontSize = 8.sp, color = if (live) Live else Veil.Text)
                if (!(g.live && stale)) {
                    when {
                        live && g.clutch -> Text("Close", fontSize = 7.sp, color = Dim)
                        g.notable != null -> Text(g.notable.second, fontSize = 7.sp, color = Dim)
                        g.pick != null -> Text(if (live && closeGame(g.pick)) "Close" else "Worth watching", fontSize = 7.sp, color = Dim)
                    }
                }
            }
            g.teams.forEach { t ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardLogo(t.logo, t.abbr, Color(t.color), 22.dp)
                    // A final dims the loser, as GameRow does (ravine#105).
                    val lost = t.result == "loss"
                    val weight = if (lost) FontWeight.Medium else FontWeight.Bold
                    Text(t.name, Modifier.weight(1f), fontSize = 11.sp, fontWeight = weight, color = if (lost) Dim else Veil.Text)
                    if (g.state != "pre") Text(t.score, fontSize = 17.sp, fontWeight = weight, color = if (lost) Dim else Veil.Text)
                }
            }
            val ours = MyTeams.all.filter { it.league.label == g.league && g.team(it.espnId) != null }
            Standout(s, g.league, ours.mapNotNull { g.team(it.espnId)?.abbr }.toSet())
        }
    }
}

/** A focusable line of text, so a tab with nothing in it still holds focus (and Left/Right still work). */
@Composable
private fun NoteRow(text: String, modifier: Modifier, onClick: () -> Unit = {}) {
    Surface(
        onClick = onClick, modifier = modifier.fillMaxWidth().padding(top = 8.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(7.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Veil.Text,
            focusedContainerColor = Veil.Text.copy(alpha = 0.06f), focusedContentColor = Veil.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Text(text, style = Type.Body, fontSize = 9.sp, color = Dim, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

@Composable
private fun GameRow(g: Score, context: android.content.Context, modifier: Modifier, stale: Boolean, showLeague: Boolean, onClick: () -> Unit) {
    val colors = CourtsideScores.rowColors(g, stale)
    val live = g.showsLive(stale)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(vertical = 1.dp).focusSound(1f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(7.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Veil.Text,
            // Only the focused row takes a tint, from the home team's colour (ravine#20).
            focusedContainerColor = Color(colors.focusTint).copy(alpha = 0.06f), focusedContentColor = Veil.Text,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(androidx.compose.foundation.BorderStroke(1.dp, Veil.Accent.copy(alpha = 0.6f)), shape = RoundedCornerShape(7.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                g.teams.forEachIndexed { i, t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Team colour bar, like the game page's performers (a final's loser at 40%).
                        colors.bars.getOrNull(i)?.let { (c, a) ->
                            Box(Modifier.width(3.dp).height(11.dp).clip(RoundedCornerShape(1.dp)).background(Color(c).copy(alpha = a)))
                            Spacer(Modifier.width(5.dp))
                        }
                        TeamLogo(t, 13.dp, slotHeight = 11.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            t.name, fontSize = 8.5.sp, fontWeight = if (t.result == "loss") FontWeight.Medium else FontWeight.SemiBold,
                            color = if (t.result == "loss") Dim else Veil.Text, maxLines = 1,
                        )
                        if (i == 0 && g.pick != null && !(g.live && stale)) Tag(if (live && closeGame(g.pick)) "Close" else "Worth watching")
                    }
                }
            }
            if (g.state != "pre") {
                Column(Modifier.width(30.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    g.teams.forEachIndexed { i, t ->
                        Text(
                            t.score, fontSize = 9.sp, fontWeight = if (t.result == "loss") FontWeight.Medium else FontWeight.Bold,
                            color = colors.scores.getOrNull(i)?.let { Color(it) } ?: if (t.result == "loss") Dim else Veil.Text, lineHeight = 13.sp,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.width(112.dp), horizontalAlignment = Alignment.End) {
                if (showLeague) Text(CourtsideScores.leagueLabel(g.league), fontSize = 7.sp, color = Dim, maxLines = 1)
                Text(
                    statusText(context, g), fontSize = 7.sp, fontWeight = FontWeight.Bold,
                    color = if (live) Live else Veil.Text, maxLines = 1,
                )
                g.channel?.let {
                    Text(it, fontSize = 6.5.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Courtside's live "One-score game" reason (game-interest.ts), shown as the short CLOSE tag. */
private fun closeGame(pick: String) = pick.contains("one-score", true) || pick.contains("close", true)

private fun statusText(context: android.content.Context, g: Score): String = when (g.state) {
    "pre" -> if (g.startMs > 0) android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(g.startMs)) else g.status
    else -> g.status
}

@Composable
private fun Tag(text: String) {
    Text(
        text, style = Type.Label, fontSize = 6.sp, color = Veil.Accent,
        modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(2.dp))
            .background(Veil.Accent.copy(alpha = 0.12f)).padding(horizontal = 3.dp, vertical = 1.dp),
    )
}

@Composable
private fun TeamLogo(t: CourtsideScores.Team, size: Dp, slotHeight: Dp = size) =
    TeamLogo(t.logo, Color(t.color), size, slotHeight)

@Composable
private fun TeamLogo(logo: String?, color: Color, size: Dp, slotHeight: Dp = size) {
    // Keep list rows at their existing height while the logo draws in the surrounding space.
    val modifier = Modifier.size(width = size, height = slotHeight).requiredSize(size)
    if (logo != null) {
        val context = LocalContext.current
        val sizePx = with(LocalDensity.current) { size.roundToPx() }
        val request = remember(context, logo, sizePx) {
            ImageRequest.Builder(context)
                .data(logo)
                .size(ScoreLogoStyle.decodeSize(sizePx))
                .precision(ScoreLogoStyle.precision)
                .setParameter("score_logo_size", sizePx)
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            filterQuality = ScoreLogoStyle.filterQuality,
            modifier = modifier,
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Box(Modifier.size(slotHeight / 2).clip(CircleShape).background(color))
        }
    }
}

// ---- Standings ----------------------------------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.StandingsView(
    s: ScoresState, favoriteTeams: Set<String>, firstRow: FocusRequester, rowKeys: Modifier,
) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (s.standingsFailed) item {
            NoteRow(SCORE_LOAD_FAILED, Modifier.focusRequester(firstRow).then(rowKeys), s::loadStandings)
        } else if (s.standings.isEmpty()) item {
            NoteRow("Loading standings…", Modifier.focusRequester(firstRow).then(rowKeys))
        }
        var first = !s.standingsFailed
        s.standings.forEachIndexed { leagueIndex, (league, st) ->
            val apPoll = league == "NCAAF"
            val favorites = MyTeams.all.filter { it.league.label == league && it.key in favoriteTeams }.associate { it.espnId to it.color }
            item(key = "l-$league") {
                Text(
                    if (apPoll) "College Football" else CourtsideScores.leagueLabel(league),
                    style = Type.Title, fontSize = 12.sp,
                    modifier = Modifier.padding(top = if (leagueIndex == 0) 6.dp else 16.dp),
                )
            }
            st.groups.forEachIndexed { gi, group ->
                val table = CourtsideScores.standingTable(league, group)
                val firstGroup = first && table.rows.isNotEmpty()
                if (firstGroup) first = false
                item(key = "$league-g$gi") { Section(group.name, group.logo) }
                items(table.rows.size, key = { "$league-g$gi-$it" }) { ri ->
                    val row = table.rows[ri]
                    val place = ri + 1
                    val m = if (firstGroup && ri == 0) Modifier.focusRequester(firstRow) else Modifier
                    Column {
                        StandingRow(place, row, row.teamId?.let(favorites::get), m.then(rowKeys), apPoll)
                        if (place in table.cutoffs) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(0.5.dp).background(Veil.Text.copy(alpha = 0.28f)))
                        }
                    }
                }
            }
        }
    }
}

// ---- Yesterday's finals (ravine#100) ----------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.YesterdayView(
    s: ScoresState, context: android.content.Context, firstRow: FocusRequester, rowKeys: Modifier,
) {
    val leagues = s.yesterdayLeagues()
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        leagues.forEachIndexed { li, (league, gs) ->
            item(key = "h-$league") { Section(CourtsideScores.leagueLabel(league)) }
            itemsIndexed(gs, key = { _, g -> g.id }) { gi, g ->
                val m = if (li == 0 && gi == 0) Modifier.focusRequester(firstRow) else Modifier
                GameRow(g, context, m.then(rowKeys), stale = false, showLeague = false) { Sfx.open(); s.openGame(g) }
            }
        }
        if (leagues.isEmpty()) item {
            val anchor = Modifier.focusRequester(firstRow).then(rowKeys)
            when {
                s.yesterdayFailed -> NoteRow(SCORE_LOAD_FAILED, anchor) { s.loadYesterday() }
                s.yesterdayLoaded -> NoteRow("No finals yesterday.", anchor)
                else -> NoteRow("Loading…", anchor)
            }
        }
    }
}

// ---- Notable lines (ravine#22) ----------------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.NotableView(s: ScoresState, firstRow: FocusRequester, rowKeys: Modifier) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        item(key = "h") { Section(s.notableLabel) }
        items(s.notable.size, key = { "n-$it" }) { i ->
            val n = s.notable[i]
            val m = if (i == 0) Modifier.focusRequester(firstRow) else Modifier
            val logoTeam = s.games.firstOrNull { it.feed == n.feed && it.eventId == n.eventId }
                ?.teams?.firstOrNull { it.abbr.equals(n.team, ignoreCase = true) && it.logo != null }
            NotableRow(n, logoTeam, m.then(rowKeys)) { Sfx.open(); s.openNotable(n) }
        }
    }
}

/** Label, player and team, then the stat line as the focus; a thin team-colour bar, and a soft wash when focused. */
@Composable
private fun NotableRow(n: CourtsideScores.Notable, logoTeam: CourtsideScores.Team?, modifier: Modifier, onClick: () -> Unit) {
    val team = Color(n.teamColor)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(vertical = 1.dp).focusSound(1f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(7.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Veil.Text,
            focusedContainerColor = team.copy(alpha = 0.08f), focusedContentColor = Veil.Text,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(androidx.compose.foundation.BorderStroke(1.dp, Veil.Accent.copy(alpha = 0.6f)), shape = RoundedCornerShape(7.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.height(IntrinsicSize.Min).padding(horizontal = 8.dp, vertical = 5.dp)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(1.dp)).background(team))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    n.label, style = Type.Label, fontSize = 6.5.sp, maxLines = 1,
                    color = when (n.type) { "rough" -> Veil.Text.copy(alpha = 0.7f); "mixed" -> Dim; else -> Veil.Accent },
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(n.name, fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    if (logoTeam != null) {
                        Spacer(Modifier.width(5.dp))
                        TeamLogo(logoTeam, 10.dp, slotHeight = 8.dp)
                    }
                    Text("  ${n.team}", fontSize = 7.sp, color = Dim, maxLines = 1)
                }
                Text(n.statLine, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                listOfNotNull(n.context, if (n.onRoster) "On your roster" else null).joinToString("  ·  ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, fontSize = 7.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun StandingRow(
    place: Int, r: CourtsideScores.StandingRow, favoriteColor: Long?, modifier: Modifier, apPoll: Boolean,
) {
    val team = (r.color ?: favoriteColor)?.let { Color(it) }
    val favorite = team?.takeIf { favoriteColor != null }
    val streak = if (r.streak?.startsWith("W", ignoreCase = true) == true) team ?: Dim else Dim
    val rank = r.rank.takeIf { apPoll }
    val change = if (rank != null && r.previousRank != null) r.previousRank - rank else 0
    Surface(
        onClick = {},
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(5.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = favorite?.copy(alpha = 0.08f) ?: Color.Transparent, contentColor = Veil.Text,
            focusedContainerColor = favorite?.copy(alpha = 0.16f) ?: Veil.Text.copy(alpha = 0.09f), focusedContentColor = Veil.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${rank ?: place}", style = Type.Value, fontSize = 8.sp, color = Dim, modifier = Modifier.width(16.dp))
            if (apPoll) {
                val marker = when {
                    change > 0 -> "▲"
                    change < 0 -> "▼"
                    else -> ""
                }
                Text(marker, fontSize = 6.sp, color = Dim, modifier = Modifier.width(10.dp))
            }
            Box(Modifier.width(3.dp).height(11.dp).clip(RoundedCornerShape(1.dp)).background(team ?: Color.Transparent))
            Spacer(Modifier.width(5.dp))
            TeamLogo(r.logo, team ?: Dim, 16.dp, slotHeight = 10.dp)
            Spacer(Modifier.width(6.dp))
            Text(r.name, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.record, fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(50.dp), textAlign = TextAlign.End)
            if (!apPoll) {
                Text(r.points?.let { "$it pts" } ?: r.gamesBack?.let { if (it == "-" || it == "0") "—" else "$it GB" } ?: "",
                    fontSize = 7.sp, color = Dim, modifier = Modifier.width(40.dp), textAlign = TextAlign.End)
                Text(r.streak ?: "", fontSize = 7.sp, color = streak, modifier = Modifier.width(30.dp), textAlign = TextAlign.End)
            }
        }
    }
}

// ---- A game's page ----------------------------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.GamePage(gameDay: GameDayState, s: ScoresState, g: Score, stale: Boolean, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val watch = remember { FocusRequester() }
    val stats = remember { FocusRequester() }
    val retry = remember { FocusRequester() }
    val firstHighlight = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val stepPx = with(LocalDensity.current) { 90.dp.toPx() }
    val detail = s.detail
    val highlights = if (g.final) detail?.highlights.orEmpty() else emptyList()
    fun scrollAtEnd(event: KeyEvent, atTop: Boolean, atBottom: Boolean): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val distance = when (event.key) {
            Key.DirectionDown -> if (atBottom) stepPx else return false
            Key.DirectionUp -> if (atTop) -stepPx else return false
            else -> return false
        }
        scope.launch { scroll.animateScrollBy(distance) }
        return true
    }
    val (away, home) = g.teams.getOrNull(0) to g.teams.getOrNull(1)
    Eyebrow(CourtsideScores.leagueLabel(g.league))
    Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        away?.let { TeamLogo(it, 16.dp); Spacer(Modifier.width(6.dp)); Text(it.name, style = Type.Title, fontSize = 16.sp) }
        if (g.state != "pre") {
            Text("  ${away?.score ?: ""}", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("  –  ", fontSize = 13.sp, color = Dim)
            Text("${home?.score ?: ""}  ", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        } else Text("  at  ", style = Type.Body, fontSize = 13.sp, color = Dim)
        home?.let { Text(it.name, style = Type.Title, fontSize = 16.sp); Spacer(Modifier.width(6.dp)); TeamLogo(it, 16.dp) }
    }
    Row(Modifier.padding(top = 3.dp)) {
        val status = if (g.live && stale) "Last reported · ${g.status}" else statusText(context, g)
        Text(status, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = if (g.showsLive(stale)) Live else Veil.Text)
        g.situation?.let { Text("  ·  $it", fontSize = 7.5.sp, color = Veil.Text.copy(alpha = 0.85f)) }
    }
    // Why Courtside picked it (Worth watching), in its own words.
    g.pick?.let { Text(it, fontSize = 7.sp, color = Veil.Accent.copy(alpha = 0.9f), modifier = Modifier.padding(top = 2.dp)) }
    // Courtside's one-line recap, under the score header (ravine#99).
    detail?.headline?.let {
        Text(it, style = Type.Body, fontSize = 9.sp, color = Veil.Text.copy(alpha = 0.85f), maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp).testTag("game-headline"))
    }
    if (g.canWatch) {
        GameAction(
            onClick = { Sfx.select(); s.close(); gameDay.openWatchApp() },
            modifier = Modifier.padding(top = 9.dp).focusRequester(watch)
                .onPreviewKeyEvent { scrollAtEnd(it, atTop = true, atBottom = true) },
        ) {
            Text("▶  Watch in ${gameDay.watchWithLabel}", fontSize = 8.sp, fontWeight = FontWeight.Bold)
            g.channel?.let {
                Spacer(Modifier.width(5.dp))
                Text(it, fontSize = 7.sp, modifier = Modifier.widthIn(max = 140.dp).graphicsAlpha(0.65f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (s.detailFailed) NoteRow(SCORE_LOAD_FAILED, Modifier.focusRequester(retry), s::refreshDetail)
    LaunchedEffect(g.id, g.canWatch, s.detailFailed) {
        delay(60)
        val first = if (s.detailFailed) retry else if (g.canWatch) watch else stats
        runCatching { first.requestFocus() }
    }

    val d = detail
    val statsFocus = if (g.canWatch) Modifier else Modifier
        .testTag("score-stats")
        .focusRequester(stats)
        .focusProperties { if (highlights.isNotEmpty()) down = firstHighlight }
        .focusable()
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).then(statsFocus)) {
        if (d == null) { if (!s.detailFailed) Note("Loading…"); return@Column }
        if (d.compare.isNotEmpty()) {
            Section("At a glance")
            d.compare.forEach { c -> CompareRow(c, g.team(d.teamIds.getOrNull(0)) ?: away, g.team(d.teamIds.getOrNull(1)) ?: home) }
        }
        if (d.performers.isNotEmpty()) {
            Section(if (g.state == "pre") "Season leaders" else "Top performers")
            val ids = (d.teamIds.filter { it.isNotBlank() }.ifEmpty { g.teams.map { it.id } })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ids.take(2).forEach { id ->
                    val t = g.team(id)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        t?.let { TeamHeader(it) }
                        d.performers.filter { it.teamId == id }.forEach { p -> Performer(p, t) }
                    }
                }
            }
        }
        if (highlights.isNotEmpty()) {
            Section("Highlights")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                highlights.forEachIndexed { index, highlight ->
                    val anchor = if (index == 0) Modifier.focusRequester(firstHighlight) else Modifier
                    HighlightCard(
                        highlight,
                        anchor.focusProperties { up = stats }
                            .onPreviewKeyEvent { scrollAtEnd(it, atTop = false, atBottom = true) },
                    ) {
                        Sfx.select()
                        if (!YouTubeShows.openVideo(context, highlight.videoId)) onMessage("No app could open this highlight.")
                    }
                }
            }
        }
        if (d.moments.isNotEmpty()) {
            Section("The moments that mattered")
            d.moments.forEach { m -> MomentRow(m, g) }
        }
        if (d.compare.isEmpty() && d.performers.isEmpty() && d.moments.isEmpty() && highlights.isEmpty()) {
            Note("Details appear once the game starts.")
        }
        Spacer(Modifier.height(10.dp))
    }
    Hint(if (highlights.isEmpty()) "Back scores  ·  ▲ ▼ scroll" else "Back scores  ·  ◀ ▶ highlights  ·  ▲ ▼ move or scroll")
}

@Composable
private fun HighlightCard(highlight: CourtsideScores.Highlight, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumbnail = remember(context, highlight.videoId) {
        highlight.thumbnailUrl()?.let { ImageRequest.Builder(context).data(it).size(320, 180).build() }
    }
    val shape = RoundedCornerShape(7.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.width(114.dp).focusSound(),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Faint, contentColor = Veil.Text,
            focusedContainerColor = Faint, focusedContentColor = Veil.Text,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(androidx.compose.foundation.BorderStroke(1.dp, Veil.Accent), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Column(Modifier.padding(4.dp)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(4.dp)).background(Faint),
                contentAlignment = Alignment.Center,
            ) {
                Text("▶", fontSize = 15.sp, color = Dim, modifier = Modifier.clearAndSetSemantics { })
                if (thumbnail != null) {
                    AsyncImage(
                        model = thumbnail, contentDescription = null, modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop, filterQuality = FilterQuality.High,
                    )
                }
            }
            Text(
                highlight.title, modifier = Modifier.padding(top = 4.dp), style = Type.Body,
                fontSize = 8.sp, lineHeight = 10.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GameAction(modifier: Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Veil.Text.copy(alpha = 0.12f), contentColor = Veil.Text,
            focusedContainerColor = Veil.Text, focusedContentColor = Veil.Ink,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

private fun Modifier.graphicsAlpha(a: Float) = this.graphicsLayer { alpha = a }

@Composable
private fun CompareRow(c: CourtsideScores.Compare, a: CourtsideScores.Team?, b: CourtsideScores.Team?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(c.values.getOrElse(0) { "—" }, fontSize = 8.sp, fontWeight = if (c.winner == "away") FontWeight.Bold else FontWeight.Medium,
            color = if (c.winner == "home") Dim else Veil.Text, modifier = Modifier.width(34.dp), textAlign = TextAlign.End)
        Bar(c.bars?.get(0), a, Modifier.weight(1f).padding(start = 6.dp), fromEnd = true)
        Text(c.label, style = Type.Label, fontSize = 6.5.sp, color = Dim, modifier = Modifier.width(90.dp), textAlign = TextAlign.Center, maxLines = 1)
        Bar(c.bars?.get(1), b, Modifier.weight(1f).padding(end = 6.dp), fromEnd = false)
        Text(c.values.getOrElse(1) { "—" }, fontSize = 8.sp, fontWeight = if (c.winner == "home") FontWeight.Bold else FontWeight.Medium,
            color = if (c.winner == "away") Dim else Veil.Text, modifier = Modifier.width(34.dp))
    }
}

@Composable
private fun Bar(percent: Int?, t: CourtsideScores.Team?, modifier: Modifier, fromEnd: Boolean) {
    Box(modifier.height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Faint), contentAlignment = if (fromEnd) Alignment.CenterEnd else Alignment.CenterStart) {
        if (percent != null && percent > 0) {
            Box(Modifier.fillMaxWidth(percent / 100f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Color(t?.color ?: 0xFFD8D8DC)))
        }
    }
}

/** A team's column header: its logo and name in the team's colour. */
@Composable
private fun TeamHeader(t: CourtsideScores.Team) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TeamLogo(t, 10.dp)
        Spacer(Modifier.width(5.dp))
        Text(t.name, style = Type.Label, fontSize = 7.sp, color = Color(t.color))
    }
}

/** One leader, marked with a short rule in the team's colour (owner: tell the teams apart at a glance, quietly). */
@Composable
private fun Performer(p: CourtsideScores.Performer, t: CourtsideScores.Team?) {
    Row(Modifier.heightIn(min = 18.dp)) {
        Box(Modifier.padding(top = 2.dp).width(1.5.dp).height(16.dp).background(Color(t?.color ?: 0xFFD8D8DC).copy(alpha = 0.85f)))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(p.label, style = Type.Label, fontSize = 6.5.sp, color = Dim)
            Text("${p.athlete}  ·  ${p.line}", fontSize = 7.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MomentRow(m: CourtsideScores.Moment, g: Score) {
    val t = g.team(m.teamId)
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(1.5.dp).height(14.dp).background(t?.let { Color(it.color).copy(alpha = 0.85f) } ?: Faint))
        Spacer(Modifier.width(6.dp))
        t?.let { TeamLogo(it, 9.dp); Spacer(Modifier.width(5.dp)) }
        Text(
            "${CourtsideScores.periodLabel(g.feed, m.period)} ${m.clock}".trim(), style = Type.Value,
            fontSize = 8.sp, color = Dim, modifier = Modifier.width(44.dp), maxLines = 1,
        )
        Text(m.text, fontSize = 7.5.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 10.sp)
        m.score?.let { Text(it, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = Veil.Text.copy(alpha = 0.8f), modifier = Modifier.padding(start = 8.dp)) }
    }
}

// ---- Shared bits --------------------------------------------------------------------------------------------

@Composable
private fun Eyebrow(text: String) =
    Text(text, style = Type.Label, fontSize = 7.sp, color = Veil.Accent)

/** "Live now ————": the menu's section style (sentence case, no numerals; ravine#15). */
@Composable
private fun Section(name: String, logo: String? = null) {
    val textSize = 7.sp
    Row(Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) {
            TeamLogo(logo, Dim, with(LocalDensity.current) { textSize.toDp() })
            Spacer(Modifier.width(4.dp))
        }
        Text(name, style = Type.Label, fontSize = textSize, color = Dim)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).height(0.5.dp).background(Faint))
    }
}

@Composable
private fun Note(text: String) =
    Text(text, style = Type.Body, fontSize = 9.sp, color = Dim, modifier = Modifier.padding(top = 14.dp))

/** A quiet AI note: eyebrow with an "AI-generated" label, then up to six lines of body text. No box, no colour. */
@Composable
private fun DailyNote(note: CourtsideScores.DailyNote) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(note.eyebrow, style = Type.Label, fontSize = 7.sp, color = Dim)
            Text("  ·  AI-generated", style = Type.Label, fontSize = 6.5.sp, color = Dim.copy(alpha = 0.7f))
        }
        Text(
            note.text, style = Type.Body, fontSize = 8.5.sp, lineHeight = 12.sp, color = Veil.Text.copy(alpha = 0.85f),
            maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, fontSize = 6.5.sp, color = Dim, modifier = Modifier.padding(top = 8.dp))

/** Top bar entry: "Scores", with a quiet live dot while one of your teams is playing. */
@Composable
fun ScoresButton(state: LauncherState, focus: FocusRequester) {
    val liveFavorite = state.gameDay.game?.state == dev.veil.launcher.data.Game.State.LIVE
    LaunchedEffect(state.scores.closedTick) { if (state.scores.closedTick > 0) { delay(80); runCatching { focus.requestFocus() } } }
    Surface(
        onClick = { Sfx.open(); state.scores.show() },
        modifier = Modifier.focusRequester(focus).focusSound(1.12f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Veil.Text,
            focusedContainerColor = Veil.Text, focusedContentColor = Veil.Ink,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (liveFavorite) { Box(Modifier.size(5.dp).clip(CircleShape).background(Live)); Spacer(Modifier.width(6.dp)) }
            Text("Scores", style = Type.Label, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}

