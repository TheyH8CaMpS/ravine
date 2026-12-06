@file:OptIn(ExperimentalTvMaterial3Api::class)

package dev.veil.launcher.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.veil.launcher.AppSheet
import dev.veil.launcher.LauncherState
import dev.veil.launcher.Screen
import dev.veil.launcher.data.WatchItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val EDGE = 48.dp
private const val CONTINUE_LABEL = "continue-label"
private val DOCK_TOP = 6.dp

@Composable
fun HomeScreen(state: LauncherState) {
    val hero = state.focused ?: state.items.firstOrNull()
    // Ravine: the wallpaper is Home's picture. A show's artwork takes over only while a Continue Watching
    // card has focus (PROJECT.md §2); without a wallpaper yet, fall back to the show as Veil did.
    val wallpaper = state.walls.current
    // Music (D51): while a song plays, Home becomes its poster (unless a show card has focus).
    val music = state.musicTrack?.takeIf { state.focusArea != "cw" }
    val artistPick = rememberArtistPick(music)
    val showArt = music == null && hero != null && (state.focusArea == "cw" || wallpaper == null)
    val backdropUrl = when {
        music != null -> (artistPick as? dev.veil.launcher.data.ArtistArt.Pick.Wide)?.url?.takeIf { state.musicWallpaper == MusicPoster.POSTER }
            ?: wallpaper?.url
        showArt -> hero?.backdrop
        else -> wallpaper?.url
    }
    val requesters = remember { HashMap<String, FocusRequester>() }
    val focusKey: (String) -> FocusRequester = { k -> requesters.getOrPut(k) { FocusRequester() } }

    val labelFocus = focusKey(CONTINUE_LABEL).takeIf { state.items.isNotEmpty() }
    val dockFocus = remember { FocusRequester() }

    // On start and each time Home is pressed: go back to the item last used on Home (e.g. the app you
    // launched); fall back to the dock, then the Continue watching heading.
    LaunchedEffect(state.homeTick, state.items.isEmpty(), state.connected) {
        delay(60)
        val last = state.lastFocusKey?.let { requesters[it] }
        val ok = last != null && runCatching { last.requestFocus() }.isSuccess
        // Ravine: start on the app dock (wallpaper in view), not on a show.
        val dock = (state.pinnedApps.firstOrNull()?.let { "app:${it.pkg}" } ?: "all-apps").let { requesters[it] }
        if (!ok && !(dock != null && runCatching { dock.requestFocus() }.isSuccess)) labelFocus?.requestFocus()
    }

    // Colour and frost come from the small card image (the same picture as the 4K backdrop): both are
    // shrunk to ~100-200 px anyway, so decoding the 4K original three times per card change was wasted.
    val smallArt = if (showArt) hero?.thumb ?: hero?.backdrop else wallpaper?.url
    ArtTintEffect(smallArt, active = !state.veilMenuOpen)

    // Check title logos ahead of time, so the hero can show them without a text-to-logo swap.
    val context = LocalContext.current
    LaunchedEffect(state.items) {
        state.items.mapNotNull { it.logo }.forEach { runCatching { LogoCheck.check(context, it) } }
    }

    // Pre-blurred copy of the current backdrop, ready before any menu opens.
    var frostImg by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(smallArt) {
        frostImg = smallArt?.let { runCatching { FrostCache.get(context, it) }.getOrNull() }
    }

    // Frosted glass: while a menu is open, the artwork behind it turns soft and the page fades back, so
    // the menu's text always sits on a calm surface. Dropdown panels (Veil menu, privacy) leave the top
    // bar alone; full menus (hold menus, pickers) fade it too.
    val dialogOpen = state.sheet != null || state.privacySheet || state.musicSheet || state.watchSheet != null ||
        state.weatherPicker || state.vizSettingsOpen || state.scores.open
    val panelOpen = state.veilMenuOpen || (state.privacyFocused && state.dnsAvailable)
    // Read only at draw time (graphicsLayer blocks): reading these during composition rebuilt the whole of
    // Home on every frame of the 0.26 s animation whenever a menu opened or closed.
    val frosted = dialogOpen || panelOpen
    val frost = animateFloatAsState(if (frosted) 1f else 0f, tween(260), label = "frost")
    val frostTop = animateFloatAsState(if (dialogOpen) 1f else 0f, tween(260), label = "frost-top")

    Box(Modifier.fillMaxSize().background(Veil.Bg)) {
        // The drift also holds still while Veil Ambient covers Home (nobody can see it, and it cost frames).
        // (Lite mode: no drift at all; on slow TVs redrawing the full-screen artwork costs frames.)
        Backdrop(
            backdropUrl, paused = frosted || state.ambient || dev.veil.launcher.BuildConfig.LITE_MODE, depth = state.walls.pictureDepth,
            onResult = { url, ok -> if (url == wallpaper?.url) state.walls.onResult(ok) },
        )
        // Frost: the pre-blurred artwork fades in over the real one (cheap; a live blur is too slow here).
        val fi = frostImg
        if (fi != null) {
            androidx.compose.foundation.Image(
                fi, contentDescription = null, contentScale = ContentScale.Crop,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = frost.value }, // invisible (skipped) at 0
            )
        }
        // Music: the colour field / square photo / soft cover over the wallpaper (wide artist art is the backdrop).
        if (music != null) MusicBackground(music, state.musicWallpaper, artistPick)
        // Dark fades + artwork-colour glow, pre-rendered as one dithered image (see HomeShade: the GPU is
        // too slow for live full-screen gradients while the backdrop drifts).
        // Picture depth (Ravine): an extra even darkening under the text shading, for TVs that lift dark tones
        // while the interface is shown in HDR / Dolby Vision mode.
        HomeShade(bg = ThemeState.current.bg, glow = ArtTint.target, veil = PictureDepth.extraShade(state.walls.pictureDepth))
        GrainLayer(state.walls.grainLevel)

        Column(Modifier.fillMaxSize().padding(top = 26.dp, bottom = 22.dp)) {
            TopBar(state, modifier = Modifier.zIndex(1f).recede(frostTop).padding(horizontal = EDGE)
                .toContinueLabel(Key.DirectionDown, labelFocus.takeUnless { state.veilMenuOpen }))
            Spacer(Modifier.weight(1f))
            Column(Modifier.recede(frost)) {
                if (music != null) MusicCaption(
                    music, state.musicWallpaper, artistPick, state.apps.firstOrNull { it.pkg == music.pkg }?.label,
                    Modifier.padding(horizontal = EDGE),
                )
                else if (showArt || wallpaper == null) Hero(hero, state, Modifier.padding(horizontal = EDGE))
                if (music != null || showArt || wallpaper == null) Spacer(Modifier.height(24.dp))
                // Owner: nothing in progress → no row at all (minimalist).
                if (state.items.isNotEmpty()) {
                    ContinueRow(state, dockFocus, focusKey)
                    Spacer(Modifier.height(14.dp))
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // End the dock half a slot beyond the centre so the four-dot mark sits on it.
                    val dockWidth = maxWidth / 2 + DOCK_ITEM_WIDTH / 2
                    val marksCentre = with(LocalDensity.current) { (DOCK_TOP + DOCK_ITEM_TOP + DOCK_ICON / 2).roundToPx() }
                    Row(Modifier.fillMaxWidth()) {
                        AppsRow(state, focusKey, dockWidth, Modifier.width(dockWidth).alignBy { marksCentre }
                            .toContinueLabel(Key.DirectionUp, labelFocus.takeIf { state.movingPkg == null })
                            .focusRequester(dockFocus).focusGroup())
                        if (music == null && !showArt && wallpaper != null) {
                            Box(
                                Modifier.weight(1f).alignBy { it.measuredHeight / 2 }.padding(start = 16.dp, end = EDGE),
                                contentAlignment = Alignment.CenterEnd,
                            ) { WallpaperCaption(wallpaper, Modifier) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Backdrop(
    url: String?,
    paused: Boolean = false,
    depth: Int = PictureDepth.STANDARD,
    onResult: (url: String, ok: Boolean) -> Unit = { _, _ -> },
) {
    val filter = remember(depth) { PictureDepth.filter(depth) }
    val context = LocalContext.current
    Crossfade(targetState = url, animationSpec = tween(600), label = "backdrop") { u ->
        if (u != null) {
            // Rest on a show for a few seconds and its artwork starts a slow pan and zoom (Apple TV style),
            // drifting back and forth until you move on.
            // (Holds still while a menu is open, so the blurred page behind it isn't redrawn every frame.)
            // Updated at 30 fps (every other screen refresh): it moves far less than a pixel per frame, so
            // this looks the same and halves the work while Home sits idle.
            val drift = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
            val rising = remember { booleanArrayOf(true) }
            LaunchedEffect(paused) {
                if (paused) return@LaunchedEffect
                if (drift.floatValue == 0f) delay(3_000)
                while (true) {
                    val goal = if (rising[0]) 1f else 0f
                    val from = drift.floatValue
                    val dur = (24_000 * kotlin.math.abs(goal - from)).coerceAtLeast(1f)
                    val start = withFrameMillis { it }
                    while (true) {
                        delay(30)
                        val now = withFrameMillis { it }
                        val f = ((now - start) / dur).coerceIn(0f, 1f)
                        drift.floatValue = from + (goal - from) * FastOutSlowInEasing.transform(f)
                        if (f >= 1f) break
                    }
                    rising[0] = !rising[0]
                }
            }
            AsyncImage(
                model = ImageRequest.Builder(context).data(u).crossfade(true).size(1920, 1080).build(), // screen size, not 4K
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = filter,
                onSuccess = { onResult(u, true) },
                onError = { onResult(u, false) },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val d = drift.floatValue
                    val z = 1f + 0.08f * d
                    scaleX = z; scaleY = z
                    translationX = -size.width * 0.035f * d
                    translationY = -size.height * 0.012f * d
                },
            )
        } else {
            Box(Modifier.fillMaxSize().background(Color(0xFF1F2B22))) // forest, until a picture loads
        }
    }
}

/**
 * The hero text glides in with each new show: the old text fades out quickly, the new text fades in and
 * rises slightly, timed to land with the backdrop crossfade.
 */
@Composable
private fun Hero(hero: WatchItem?, state: LauncherState, modifier: Modifier) {
    val rise = with(LocalDensity.current) { 12.dp.roundToPx() }
    AnimatedContent(
        targetState = hero,
        contentKey = { it?.key },
        transitionSpec = {
            (fadeIn(tween(420, delayMillis = 120)) +
                slideInVertically(tween(560, delayMillis = 120, easing = FastOutSlowInEasing)) { rise }) togetherWith
                fadeOut(tween(160)) using SizeTransform(clip = false)
        },
        contentAlignment = Alignment.BottomStart,
        modifier = modifier,
        label = "hero",
    ) { h -> HeroBody(h, state) }
}

@Composable
private fun HeroBody(hero: WatchItem?, state: LauncherState) {
    Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (hero == null) {
            Text("Continue watching", style = Type.Label, fontSize = 12.sp, color = Veil.Accent)
            Text(
                if (state.connected) "Welcome back" else "Welcome to Ravine",
                fontSize = 48.sp, lineHeight = 48.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.6).sp,
            )
            Text(
                "Your shows from Nuvio will appear here.",
                fontSize = 14.sp, color = Veil.Text.copy(alpha = 0.85f),
            )
            return@Column
        }
        Text(
            when {
                hero.isNew -> "New episode"
                hero.upNext -> "Up next"
                else -> "Continue"
            },
            style = Type.Label, fontSize = 10.sp, color = Veil.Accent,
        )
        // Owner: the title about the size of the "Continue watching" label (serif 15 ≈ Manrope 12); logos to match.
        TitleOrLogo(hero, fontSize = 15.sp, maxLogoHeight = 30.dp)
        Text(
            hero.heroLine, fontSize = 10.sp, color = Veil.Text.copy(alpha = 0.75f),
            maxLines = if (state.compactContinueCards) 2 else 1, overflow = TextOverflow.Ellipsis,
        )
        // "done by": when you'd finish if you started now (refreshes every minute).
        val doneBy = hero.minutesLeft?.let { doneByText(it, state.minuteTick) }
        if (hero.progress > 0f) {
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                ProgressLine(hero.progress, color = Veil.Accent, track = Color.White.copy(alpha = 0.25f), modifier = Modifier.width(120.dp))
                Text(
                    hero.remainingLine + (doneBy?.let { " · done by $it" } ?: ""),
                    fontSize = 11.sp, color = Veil.Text.copy(alpha = 0.8f),
                )
            }
        } else if (doneBy != null) {
            Text(
                "${durationText(hero.minutesLeft!!)} · done by $doneBy",
                fontSize = 11.sp, color = Veil.Text.copy(alpha = 0.7f), modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

private fun Modifier.toContinueLabel(direction: Key, label: FocusRequester?): Modifier =
    if (label == null) this else onPreviewKeyEvent { event ->
        if (event.key == direction && event.type == KeyEventType.KeyDown) {
            label.requestFocus()
            true
        } else false
    }

@Composable
private fun ContinueRow(state: LauncherState, dockFocus: FocusRequester, focusKey: (String) -> FocusRequester) {
    val firstFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun enterCards() {
        if (listState.firstVisibleItemIndex == 0) firstFocus.requestFocus()
        else scope.launch {
            listState.scrollToItem(0)
            firstFocus.requestFocus()
        }
    }
    var labelFocused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.padding(horizontal = EDGE), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            val accent = Veil.Accent
            Surface(
                onClick = ::enterCards,
                modifier = Modifier.remembered(state, CONTINUE_LABEL, focusKey)
                    .focusProperties { down = dockFocus }
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.DirectionRight && event.type == KeyEventType.KeyDown) {
                            enterCards()
                            true
                        } else false
                    }
                    .focusSound().onFocusChanged { labelFocused = it.isFocused }
                    .drawBehind {
                        if (labelFocused) {
                            val y = size.height + 2.dp.toPx()
                            drawLine(accent, Offset(0f, y), Offset(14.dp.toPx(), y), 1.dp.toPx())
                        }
                    },
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent, contentColor = Veil.Text.copy(alpha = 0.85f),
                    focusedContainerColor = Color.Transparent, focusedContentColor = Veil.Text,
                    pressedContainerColor = Color.Transparent, pressedContentColor = Veil.Text,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            ) {
                Text("Continue watching", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            if (state.items.size > 1) {
                Text(
                    "${state.focusedIndex + 1} of ${state.items.size}",
                    fontSize = 9.sp, color = Veil.Text.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 1.dp),
                )
            }
            // Evenings only: a quiet summary of what's queued up.
            val hour = java.util.Calendar.getInstance().apply { timeInMillis = state.minuteTick }.get(java.util.Calendar.HOUR_OF_DAY)
            val queued = state.items.mapNotNull { it.minutesLeft }.sum()
            if ((hour >= 17 || hour < 3) && queued >= 10) {
                Text(
                    "·  Tonight · about ${durationText(queued)} to catch up",
                    fontSize = 9.sp, color = Veil.Text.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 1.dp),
                )
            }
        }
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            contentPadding = PaddingValues(start = EDGE, end = EDGE, top = 6.dp, bottom = 8.dp),
            modifier = Modifier.fillMaxWidth().edgeFade(left = listState.canScrollBackward, right = listState.canScrollForward),
        ) {
            when {
                state.items.isEmpty() -> item {
                    // Ravine: no account needed. The row fills from what Nuvio plays on this TV.
                    MessagePill(
                        if (state.loading) "Loading…" else (state.error ?: "Nothing in progress"),
                        if (state.loading) (if (state.connected) "Fetching from Trakt" else "Checking your history")
                        else "Start something in Nuvio and it appears here",
                        { state.refreshWatching(force = true) },
                        Modifier.focusRequester(firstFocus),
                    )
                }
                else -> itemsIndexed(state.items, key = { _, it -> it.key }) { index, item ->
                    WatchPill(
                        item = item, compact = state.compactContinueCards,
                        onClick = { state.open(item) },
                        onLongClick = { state.watchSheet = item },
                        modifier = Modifier
                            .then(if (index == 0) Modifier.focusRequester(firstFocus)
                                .focusProperties { left = focusKey(CONTINUE_LABEL) } else Modifier)
                            .remembered(state, "cw:${item.key}", focusKey)
                            .onFocusChanged { if (it.isFocused) { state.focused = item; state.focusedIndex = index } },
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchPill(item: WatchItem, compact: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier) {
    Pill(
        onClick = onClick, onLongClick = onLongClick, modifier = modifier,
        // Ravine: compact cards (owner: minimalist). Was a 74×42 thumbnail and up to 220 dp of text.
        padding = PaddingValues(start = 5.dp, end = 14.dp, top = 5.dp, bottom = 5.dp), soundPitch = 0.9f,
    ) {
        Box(Modifier.size(56.dp, 32.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f))) {
            item.thumb?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            if (item.isNew) {
                Text(
                    "New", style = Type.Label, fontSize = 7.sp, fontWeight = FontWeight.ExtraBold, color = Veil.Ink,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 7.dp, top = 3.dp)
                        .clip(RoundedCornerShape(50)).background(Veil.Accent).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            // Watch progress sits on the artwork (Apple TV style), so the text lines stay free for the episode.
            if (!compact && item.progress > 0f) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(14.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))),
                )
                ProgressLine(
                    item.progress, color = Veil.Accent, track = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = 4.dp).fillMaxWidth(),
                )
            }
        }
        if (compact) {
            Text(
                item.title, modifier = Modifier.widthIn(max = 104.dp), fontSize = 11.sp,
                lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        } else {
            Column(Modifier.widthIn(max = 140.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (item.isMovie && item.progress > 0f) item.remainingLine else item.episodeLine,
                    fontSize = 9.sp, color = dimColor(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MessagePill(title: String, body: String, onClick: () -> Unit, modifier: Modifier) {
    Pill(onClick = onClick, modifier = modifier, padding = PaddingValues(start = 6.dp, end = 20.dp, top = 6.dp, bottom = 6.dp), soundPitch = 0.9f) {
        Box(Modifier.size(74.dp, 42.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            androidx.tv.material3.Icon(VeilIcons.Play, contentDescription = null, modifier = Modifier.size(14.dp), tint = LocalContentColor.current)
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(body, fontSize = 9.5.sp, color = dimColor())
        }
    }
}

@Composable
private fun AppsRow(state: LauncherState, focusKey: (String) -> FocusRequester, width: Dp, modifier: Modifier) {
    val apps = state.pinnedApps
    val density = LocalDensity.current
    // Align the artwork with the heading. A square has room on both sides inside its focus target.
    val first = apps.firstOrNull()
    // Stock images can also have transparent padding baked into the bitmap. Use the resting image
    // so the row stays put when a focus treatment changes the artwork.
    val stock = first?.takeIf { it.packIcon == null }?.icon?.image(state.dockMarks, focused = false)
    val layoutDirection = LocalLayoutDirection.current
    val stockInset = remember(stock, layoutDirection) {
        if (stock == null) 0.dp else {
            val pixels = stock.toPixelMap()
            val inset = (0 until stock.width).firstOrNull { offset ->
                val x = if (layoutDirection == LayoutDirection.Ltr) offset else stock.width - 1 - offset
                (0 until stock.height).any { y -> pixels[x, y].alpha > 0f }
            } ?: 0
            DOCK_ICON * (inset.toFloat() / stock.width)
        }
    }
    val start = if (first == null) EDGE else with(density) {
        val logo = dockLogoWidth(first, DOCK_LOGO_HEIGHT)
        val slot = dockSlotWidth(logo, state.movingPkg == first.pkg)
        val mark = logo ?: first.packIcon?.let { icon ->
            // Pack artwork uses ContentScale.Inside, including icons smaller than the 33 dp mark.
            minOf(DOCK_ICON, icon.width.toDp(), DOCK_ICON * (icon.width.toFloat() / icon.height))
        } ?: DOCK_ICON
        (EDGE - (slot - mark) / 2 - stockInset).coerceAtLeast(0.dp)
    }
    val gap = 2.dp
    // Count the same rounded pixels the row measures, including the arrows in move mode.
    fun freePixels(height: Dp) = with(density) {
        width.roundToPx() - start.roundToPx() - DOCK_ITEM_WIDTH.roundToPx() - apps.sumOf { app ->
            dockSlotWidth(dockLogoWidth(app, height), state.movingPkg == app.pkg).roundToPx()
        }
    }
    val needed = with(density) { gap.roundToPx() * apps.size }
    val minHeight = DOCK_ICON * 0.45f
    val logoHeight = listOf(DOCK_LOGO_HEIGHT, DOCK_ICON * 0.55f, DOCK_ICON * 0.5f, minHeight)
        .firstOrNull { freePixels(it) >= needed } ?: minHeight
    val free = freePixels(logoHeight)
    // At the smallest size, let the gaps tighten to 1 dp before scrolling.
    val scrolls = free < with(density) { 1.dp.roundToPx() * apps.size }
    val keepStockGaps = apps.none { it.widePackLogo != null } && free >= with(density) { 6.dp.roundToPx() * apps.size }
    val scrollState = rememberScrollState()
    Row(
        modifier.then(if (scrolls) Modifier.horizontalScroll(scrollState) else Modifier)
            .padding(start = start, top = DOCK_TOP, bottom = 4.dp),
    ) {
        for (app in apps) {
            key(app.pkg) {
                val moving = state.movingPkg == app.pkg
                AppPill(
                    app = app, style = state.dockMarks, moving = moving, logoHeight = logoHeight,
                    onClick = { if (!moving) state.launch(app) },
                    onLongClick = { if (!moving) state.sheet = AppSheet(app, fromHome = true) },
                    modifier = Modifier.remembered(state, "app:${app.pkg}", focusKey).moveKeys(state, app, moving),
                )
            }
            when {
                scrolls -> Spacer(Modifier.width(gap))
                keepStockGaps -> Spacer(Modifier.width(6.dp))
                else -> Spacer(Modifier.weight(1f))
            }
        }
        if (apps.isEmpty() || keepStockGaps) Spacer(Modifier.weight(1f))
        AllAppsPill(onClick = { state.screen = Screen.DRAWER }, modifier = Modifier.remembered(state, "all-apps", focusKey))
    }
}

/**
 * The show's official title logo (TMDB) when it's light enough to read on Veil's dark hero; otherwise the
 * title in Veil's type. Swaps with a soft crossfade if the logo check finishes after the hero appears.
 */
@Composable
internal fun TitleOrLogo(item: WatchItem, fontSize: androidx.compose.ui.unit.TextUnit, maxLogoHeight: androidx.compose.ui.unit.Dp) {
    val logo = item.logo?.takeIf { LogoCheck.readable[it] == true }
    Crossfade(targetState = logo, animationSpec = tween(350), label = "logo") { url ->
        if (url != null) {
            AsyncImage(
                model = url, contentDescription = item.title, contentScale = ContentScale.Fit,
                alignment = Alignment.BottomStart,
                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp).sizeIn(maxWidth = 440.dp, maxHeight = maxLogoHeight),
            )
        } else {
            // Titles without a logo are Manrope titles (ravine#15: the serif is only for wordmark, clock and Now Playing).
            Text(
                item.title, style = Type.Title, fontSize = fontSize * 0.85f, lineHeight = fontSize,
                letterSpacing = (-0.3).sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Ravine move mode for a dock app: Left/Right slide it along the dock, OK or Back finishes. Up/Down are held
 * so focus can't wander off mid-move. Both key-down and key-up are consumed, so OK doesn't also open the app.
 */
private fun Modifier.moveKeys(state: LauncherState, app: dev.veil.launcher.data.AppEntry, moving: Boolean): Modifier =
    if (!moving) this else this.onPreviewKeyEvent { e ->
        val down = e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown
        when (e.key) {
            androidx.compose.ui.input.key.Key.DirectionLeft -> { if (down) state.move(app, -1); true }
            androidx.compose.ui.input.key.Key.DirectionRight -> { if (down) state.move(app, +1); true }
            androidx.compose.ui.input.key.Key.DirectionUp, androidx.compose.ui.input.key.Key.DirectionDown -> true
            androidx.compose.ui.input.key.Key.DirectionCenter, androidx.compose.ui.input.key.Key.Enter,
            androidx.compose.ui.input.key.Key.NumPadEnter, androidx.compose.ui.input.key.Key.Back -> {
                if (!down) state.finishMove(); true
            }
            else -> false
        }
    }

/** Behind an open menu: content fades back (alpha only, which this GPU handles easily). */
private fun Modifier.recede(amount: androidx.compose.runtime.State<Float>): Modifier =
    this.graphicsLayer {
        alpha = 1f - 0.85f * amount.value
        // Fade each element directly instead of through an offscreen copy of the whole page
        // (that copy was redrawn every frame of the fade and halved the frame rate).
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }

/** "45 min", "1 h 5 min" */
internal fun durationText(minutes: Int): String =
    if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"

/** The clock time [minutes] from [now], in the TV's 12/24-hour format. */
@Composable
private fun doneByText(minutes: Int, now: Long): String {
    val context = LocalContext.current
    return remember(minutes, now / 60_000) {
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(now + minutes * 60_000L))
    }
}

/** Lets Home return focus to this item later, and records it as the last one used (and which row it's in). */
private fun Modifier.remembered(state: LauncherState, key: String, focusKey: (String) -> FocusRequester): Modifier =
    this.focusRequester(focusKey(key)).onFocusChanged {
        if (it.isFocused) {
            state.lastFocusKey = key
            state.focusArea = key.substringBefore(':')
        } else if (state.focusArea == "cw" && state.lastFocusKey == key) {
            // Top-bar controls do not record a Home focus key, so clear the show's active area on blur.
            state.focusArea = ""
        }
    }

/**
 * Ravine's editorial caption for the current wallpaper: the collection as a small eyebrow, the photo's
 * title large in the serif face, and the photographer in italics. Crossfades with each new photo.
 */
@Composable
private fun WallpaperCaption(wallpaper: dev.veil.launcher.data.Wallpaper, modifier: Modifier) {
    val rise = with(LocalDensity.current) { 10.dp.roundToPx() }
    AnimatedContent(
        targetState = wallpaper,
        contentKey = { it.url },
        transitionSpec = {
            (fadeIn(tween(700, delayMillis = 200)) +
                slideInVertically(tween(800, delayMillis = 200, easing = FastOutSlowInEasing)) { rise }) togetherWith
                fadeOut(tween(250)) using SizeTransform(clip = false)
        },
        contentAlignment = Alignment.BottomEnd,
        modifier = modifier,
        label = "wallpaper-caption",
    ) { w ->
        Column(Modifier.widthIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.End) {
            if (w.collection.isNotBlank()) {
                Text(
                    w.collection, style = Type.Label, fontSize = 8.sp, color = Veil.Accent.copy(alpha = 0.85f),
                )
            }
            Text(
                // Owner: no bigger than the "Continue watching" label (Manrope 12 bold). Was 52, then 26 sp.
                w.title.ifBlank { "Ravine" }, style = Type.Title, fontSize = 11.sp, lineHeight = 14.sp,
                color = Veil.Text.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            w.author?.let {
                Text(
                    "Photograph by $it", style = Type.Body,
                    fontSize = 9.sp, color = Veil.Text.copy(alpha = 0.55f),
                )
            }
        }
    }
}
