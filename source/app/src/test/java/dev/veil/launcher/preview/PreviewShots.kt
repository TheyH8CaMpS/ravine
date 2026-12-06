package dev.veil.launcher.preview

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.View
import android.view.WindowManager.LayoutParams
import android.media.AudioManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.tv.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Size
import dev.veil.launcher.fullScoresSlate
import dev.veil.launcher.LauncherState
import dev.veil.launcher.HomeButtonService
import dev.veil.launcher.ui.ScoresOverlay
import dev.veil.launcher.Screen
import dev.veil.launcher.data.AppEntry
import dev.veil.launcher.data.trimPackIcon
import dev.veil.launcher.data.AppIcons
import dev.veil.launcher.data.DockIconFixture
import dev.veil.launcher.data.DockMarkStyle
import dev.veil.launcher.data.CourtsideScores
import dev.veil.launcher.data.Game
import dev.veil.launcher.data.GameDay
import dev.veil.launcher.data.GameSource
import dev.veil.launcher.data.NetflixButton
import dev.veil.launcher.data.MyTeams
import dev.veil.launcher.data.Team
import dev.veil.launcher.data.Updates
import dev.veil.launcher.data.WatchItem
import dev.veil.launcher.data.WallpaperRotation
import dev.veil.launcher.data.YouTubeShows
import dev.veil.launcher.state.ScoresState
import dev.veil.launcher.ui.Themes
import dev.veil.launcher.ui.VeilApp
import dev.veil.launcher.ui.VeilTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Renders Ravine's screens to PNGs at the Shield's UI size (1920x1080, density 2), so changes can be
 * reviewed without the TV. Run:  ./gradlew testDebugUnitTest --tests dev.veil.launcher.preview.PreviewShots -Ppreviews
 * Output: PNG files in source/previews. Photos come from src/test/resources/preview; app icons are placeholders.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi", application = Application::class)
class PreviewShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val outDir = File(System.getProperty("ravine.previewDir") ?: "previews")
    private val logoRequests = ConcurrentHashMap<String, ImageRequest>()
    private val logoFiles = ConcurrentHashMap<String, File>()
    @Volatile private var homeBackdropRequest: String? = null

    @Before fun setUp() {
        assumeTrue("previews only with -Ppreviews", System.getProperty("ravine.previews") == "true")
        // Previews never touch live services (ESPN, YouTube, GitHub, TMDB, weather): deterministic screens.
        dev.veil.launcher.data.Http.offline = true
        dev.veil.launcher.data.GameDay.reset()
        dev.veil.launcher.data.GameDay.source = object : dev.veil.launcher.data.GameSource {
            override fun schedule(team: dev.veil.launcher.data.Team) = emptyList<dev.veil.launcher.data.Game>()
            override fun refresh(game: dev.veil.launcher.data.Game): dev.veil.launcher.data.Game? = null
        }
        val wall = photo("wall.jpg"); val la = photo("la.jpg"); val lakers = photo("lakers.jpg")
        Coil.setImageLoader(
            ImageLoader.Builder(context).components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val data = chain.request.data.toString()
                        // Observe the displayed backdrop, excluding wallpaper prefetches with no target.
                        if (chain.size == Size(1920, 1080) && chain.request.target != null) homeBackdropRequest = data
                        if ("/logo/" in data) {
                            logoRequests[data] = chain.request
                            val file = logoFiles.computeIfAbsent(data) { logoFixture(it) }
                            // The preview window is captured on a software canvas.
                            return chain.proceed(chain.request.newBuilder().data(file).allowHardware(false).build())
                        }
                        val bmp = when {
                            "/vi/fixture0001/" in data || "lakers" in data -> lakers
                            "/vi/fixture0002/" in data || "la.jpg" in data -> la
                            else -> wall
                        }
                        return SuccessResult(BitmapDrawable(context.resources, bmp), chain.request, DataSource.MEMORY)
                    }
                })
            }.build(),
        )
        File(context.filesDir, "wallpapers.json").writeText(
            """[{"location":"Moody green","title":"Fog in the green valley","author":"V2osk","url_img":"https://preview/wall.jpg"},
               {"team":"lakers","moment":"any","location":"Lakers","title":"Purple and gold night","author":"Elmar78","url_img":"https://preview/lakers.jpg"}]""",
        )
        // No network in previews: the wallpaper feed "fails", so the test feed above stays in place.
        context.getSharedPreferences("ravine_wallpapers", Context.MODE_PRIVATE).edit().putString("feed", "http://127.0.0.1:9/none").commit()
        context.getSharedPreferences("veil", Context.MODE_PRIVATE).edit()
            .putString("pins", APPS.joinToString("|") { it.first }).commit()
    }

    /** Use the same high-resolution source for every decode size, without fetching team artwork. */
    private fun logoFixture(data: String): File {
        val (abbr, hex) = data.substringAfterLast('/').substringBefore('.').split('-')
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(8f, 8f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = android.graphics.Color.parseColor("#$hex")
        canvas.drawCircle(32f, 32f, 30f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 22f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText(abbr, 32f, 40f, paint)
        return File.createTempFile("preview-logo-", ".png", context.cacheDir).also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun photo(name: String): Bitmap =
        javaClass.getResourceAsStream("/preview/$name")!!.use { BitmapFactory.decodeStream(it) }

    private fun newState(): LauncherState {
        val state = LauncherState(context, CoroutineScope(SupervisorJob() + Dispatchers.Main))
        state.apps = APPS.map { (pkg, label, color) -> AppEntry(pkg, label, null, plateIcon(label, color), Intent()) }
        state.refreshExtras() // applies game day (team wallpapers) like the minute tick does
        state.items = listOf(
            WatchItem(
                isMovie = true, title = "The Killing of a Sacred Deer", traktId = null, imdb = "tt5715874", tmdb = 399057,
                progress = 0.02f, runtime = 121, backdrop = "https://preview/la.jpg", thumb = "https://preview/la.jpg",
            ),
        )
        return state
    }

    /**
     * Stand-in adaptive icon (dark background layer, the app's initial in its colour as the foreground), run
     * through the same icon loader as on the TV, so the preview shows a mark on a transparent background.
     */
    private fun plateIcon(label: String, color: Int) = AppIcons.load(
        AdaptiveIconDrawable(
            ColorDrawable(0xFF101010.toInt()),
            android.graphics.drawable.BitmapDrawable(context.resources, Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
                c.drawRoundRect(android.graphics.RectF(66f, 66f, 150f, 150f), 22f, 22f, p)
                c.drawText(label.take(1), 108f, 126f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = android.graphics.Color.WHITE; textSize = 52f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
                })
            }),
        ),
    )

    /** Placeholder app icon: a coloured disc with the app's initial. */
    private fun icon(label: String, color: Int) = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.drawCircle(48f, 48f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        c.drawText(label.take(1), 48f, 64f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = 0xFFFFFFFF.toInt(); textSize = 46f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        })
    }.asImageBitmap()

    private fun shoot(name: String, state: LauncherState, settle: Int = 40, after: (LauncherState) -> Unit = {}) {
        // Ravine never goes idle (wallpaper drift, clock), so the test clock is driven by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent { VeilTheme { Box(Modifier) { VeilApp(state) } } }
        repeat(settle) {
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(40)
            // Also moves Android's clock, which Coil's crossfade and other animators run on.
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        after(state)
        repeat(10) {
            compose.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        capture(name)
    }

    private fun capture(name: String, overlay: View? = null) {
        outDir.mkdirs()
        // Draw the window's view hierarchy straight into a bitmap (software, Robolectric native graphics).
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        // Coil's crossfade starts timing at the first draw: draw once, let 1.5 s pass, then capture.
        compose.runOnUiThread { view.draw(Canvas(bmp)) }
        repeat(15) {
            Thread.sleep(15)
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
        }
        compose.runOnUiThread {
            bmp.eraseColor(0)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            overlay?.draw(canvas)
        }
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun dockCutoutClearsLegacyPlateCornersAndKeepsInk() {
        val blue = 0xff268bdd.toInt()
        val navy = 0xff172133.toInt()
        for ((background, ink) in listOf(-1 to blue, navy to -1)) {
            val tile = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(tile)
            canvas.drawColor(background)
            canvas.drawCircle(48f, 48f, 20f, Paint().apply { color = ink })
            val drawable = BitmapDrawable(context.resources, tile)
            val cutout = AppIcons.load(drawable).image(DockMarkStyle.Cutout, false)!!.asAndroidBitmap()
            assertEquals("tile corner", 0, cutout.getPixel(0, 0))
            assertEquals("mark centre", ink, cutout.getPixel(cutout.width / 2, cutout.height / 2))
        }
    }

    @Test fun home() = shoot("home", newState())

    private fun packPreviewState(): LauncherState {
        fun fixture(wide: Boolean): BitmapDrawable {
            val bitmap = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            if (wide) {
                paint.color = 0xfff3d996.toInt()
                paint.textSize = 116f
                paint.isFakeBoldText = true
                canvas.drawText("Arc", 100f, 160f, paint)
            } else {
                paint.color = 0xff64ddcc.toInt()
                canvas.drawRoundRect(190f, 70f, 290f, 170f, 24f, 24f, paint)
                paint.color = 0xff143537.toInt()
                canvas.drawCircle(240f, 120f, 25f, paint)
            }
            return BitmapDrawable(context.resources, bitmap)
        }
        val wide = trimPackIcon(fixture(true))
        val square = trimPackIcon(fixture(false))
        val stock = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stock)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffaf98ef.toInt() }
        canvas.drawCircle(48f, 48f, 47f, paint)
        paint.color = 0xff322749.toInt()
        canvas.drawRect(28f, 44f, 68f, 52f, paint)
        val native = AppIcons.load(BitmapDrawable(context.resources, stock))
        return newState().also { state ->
            state.apps = listOf(
                AppEntry("fixture.arc", "Arc", null, native, Intent(), wide),
                AppEntry("fixture.orbit", "Orbit", null, native, Intent(), square),
                AppEntry("fixture.signal", "Signal", null, native, Intent()),
            )
            state.apps.forEach(state::pin)
        }
    }

    private fun wordmarkDock(count: Int): LauncherState {
        File(context.filesDir, "wallpapers.json").writeText(
            """[{"location":"Highlands","title":"Morning mist","author":"Preview studio","url_img":"https://preview/wall.jpg"}]""",
        )
        val names = listOf("Orbit", "Arc", "Vista", "Wave", "Atlas", "Echo", "Mint", "Nova", "Field", "Kite", "Peak", "Luma", "Port", "Lime")
        return newState().also { state ->
            state.apps = List(count) { i ->
                val name = names[i]
                val bitmap = Bitmap.createBitmap(260, 100, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfff3d996.toInt() }
                canvas.drawCircle(34f, 50f, 28f, paint)
                paint.color = android.graphics.Color.WHITE
                paint.textSize = 68f
                paint.isFakeBoldText = true
                canvas.drawText(name, 72f, 72f, paint)
                AppEntry("fixture.wordmark$i", name, null, null, Intent(), bitmap.asImageBitmap())
            }
            state.apps.forEach(state::pin)
        }
    }

    private fun dockButton(label: String) = compose.onNode(hasContentDescription(label) and hasClickAction())
    private fun dockMark(label: String): Rect =
        compose.onNode(hasContentDescription(label), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun allAppsButton() = compose.onNode(hasText("All apps") and hasClickAction())

    private fun captionCentre(): Float {
        val top = compose.onNodeWithText("Highlands").fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNodeWithText("Photograph by Preview studio").fetchSemanticsNode().boundsInRoot.bottom
        return (top + bottom) / 2
    }

    @OptIn(ExperimentalTestApi::class)
    private fun verifyFittingDock(count: Int, logoHeightPx: Float) {
        val state = wordmarkDock(count)
        val pins = state.pinnedApps
        shoot("home-dock-$count", state) {
            val caption = captionCentre()
            val allApps = allAppsButton().fetchSemanticsNode().boundsInRoot
            assertEquals("All apps centre", 960f, allApps.center.x, 8f)
            val anchor = dockMark(pins.last().label)
            dockButton(pins.first().label).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(400)
            val first = dockMark(pins.first().label)
            // The later logo's position is independent of focus elsewhere in the row.
            if (count > 2) assertEquals(anchor.center.x, dockMark(pins.last().label).center.x, 0.5f)
            for (i in 1 until pins.lastIndex) {
                dockButton(pins[i].label).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                compose.mainClock.advanceTimeBy(400)
                assertEquals("first mark shifted at item $i", first.center.x, dockMark(pins.first().label).center.x, 0.5f)
            }
            dockButton(pins.last().label).assertIsFocused()
            assertEquals("All apps shifted", allApps, allAppsButton().fetchSemanticsNode().boundsInRoot)
            assertEquals("resting logo height", logoHeightPx, first.height, 1f)
            assertEquals("caption stayed put", caption, captionCentre(), 0f)
            assertEquals("caption aligns with resting marks", first.center.y, caption, 6f)
            val marks = pins.map { dockMark(it.label) }
            assertTrue("first mark fully visible", first.left >= 0 && first.width >= logoHeightPx * 2.6f - 2)
            assertTrue("pins stay left of centre", marks.all { it.left >= 0 && it.right < 960 })
            assertTrue("pin marks do not overlap", marks.zipWithNext().all { (l, r) -> l.right <= r.left })
        }
        // Sample the gold dot in the first logo after focus has reached the last pin.
        val first = dockMark(pins.first().label)
        val frame = BitmapFactory.decodeFile(File(outDir, "home-dock-$count.png").path)
        val dot = frame.getPixel((first.left + first.width * 34 / 260).toInt(), first.center.y.toInt())
        assertTrue("first logo faded", android.graphics.Color.red(dot) > 195)
        assertMarkAligned(frame, first, first.center.y)
    }

    private fun assertMarkAligned(frame: Bitmap, bounds: Rect, y: Float) {
        val heading = compose.onNodeWithText("Continue watching").fetchSemanticsNode().boundsInRoot
        val inkLeft = (bounds.left.toInt() until bounds.right.toInt()).first { x ->
            val color = frame.getPixel(x, y.toInt())
            maxOf(android.graphics.Color.red(color), android.graphics.Color.blue(color)) > 148
        }
        assertEquals("first visible mark edge lines up with heading", heading.left, inkLeft.toFloat(), 4f)
    }

    @Test fun twoPinnedLogosEndAtScreenCentre() = verifyFittingDock(2, 39.6f)
    @Test fun fivePinnedLogosStayStillAcrossFocusMoves() = verifyFittingDock(5, 39.6f)
    @Test fun tenPinnedLogosShrinkToFit() = verifyFittingDock(10, 29.7f)

    @OptIn(ExperimentalTestApi::class)
    @Test fun smallSquarePackMarkLinesUpWithHeading() {
        val state = wordmarkDock(2)
        val square = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
        val first = state.pinnedApps.first().copy(packIcon = square.asImageBitmap())
        state.apps = listOf(first, state.pinnedApps.last())
        val button = compose.onNode(hasText(first.label) and hasClickAction())
        shoot("home-dock-square", state) {
            button.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        }
        val frame = BitmapFactory.decodeFile(File(outDir, "home-dock-square.png").path)
        assertMarkAligned(frame, button.fetchSemanticsNode().boundsInRoot, captionCentre())
        assertEquals(960f, allAppsButton().fetchSemanticsNode().boundsInRoot.center.x, 1f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun stockDockKeepsItsSpacingAndEmptyDockKeepsAllAppsCentred() {
        val state = newState()
        fun slot(app: AppEntry) = compose.onNode(hasText(app.label) and hasClickAction())
        val first = slot(state.pinnedApps.first())
        shoot("home-dock-stock", state) {
            first.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        }
        val bounds = first.fetchSemanticsNode().boundsInRoot
        val frame = BitmapFactory.decodeFile(File(outDir, "home-dock-stock.png").path)
        // At density 2 the resting mark is centered 45 px below its slot's top.
        assertMarkAligned(frame, bounds, bounds.top + 45)
        for ((i, app) in state.pinnedApps.withIndex()) {
            assertEquals(bounds.center.x + i * 148f, slot(app).fetchSemanticsNode().boundsInRoot.center.x, 1f)
        }
        assertEquals(960f, allAppsButton().fetchSemanticsNode().boundsInRoot.center.x, 1f)
        compose.runOnIdle { state.apps = emptyList() }
        compose.mainClock.advanceTimeBy(400)
        assertEquals(960f, allAppsButton().fetchSemanticsNode().boundsInRoot.center.x, 1f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun overflowingDockScrollsToAllAppsAndBack() {
        val state = wordmarkDock(14)
        val pins = state.pinnedApps
        shoot("home-dock-overflow", state) {
            for (app in pins) {
                dockButton(app.label).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                compose.mainClock.advanceTimeBy(400)
            }
            allAppsButton().assertIsFocused()
            assertEquals(960f, allAppsButton().fetchSemanticsNode().boundsInRoot.center.x, 8f)
            allAppsButton().performKeyInput { pressKey(Key.DirectionLeft) }
            for (i in pins.lastIndex downTo 1) {
                compose.mainClock.advanceTimeBy(400)
                dockButton(pins[i].label).assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            }
            dockButton(pins.first().label).assertIsFocused()
            compose.runOnIdle { state.startMove(pins.first()) }
            compose.mainClock.advanceTimeBy(400)
            dockButton(pins.first().label).performKeyInput { pressKey(Key.DirectionUp) }
            dockButton(pins.first().label).assertIsFocused()
        }
    }

    @Test fun mixedPackDock() {
        val state = packPreviewState()
        val logo = compose.onNode(hasContentDescription("Arc") and hasClickAction())
        shoot("pack-dock", state) { logo.performSemanticsAction(SemanticsActions.RequestFocus) }
        logo.assertIsFocused()
        compose.onNodeWithText("Arc").assertDoesNotExist()
        compose.onNodeWithText("Orbit").assertExists()
    }

    @Test fun mixedPackDrawer() {
        val state = packPreviewState().also { it.screen = Screen.DRAWER }
        shoot("pack-drawer", state)
        compose.onNode(hasContentDescription("Arc")).assertIsDisplayed()
        compose.onNodeWithText("Arc").assertDoesNotExist()
        compose.onNodeWithText("Orbit").assertIsDisplayed()
        compose.onNodeWithText("Signal").assertIsDisplayed()
    }

    private fun dockMarksShot(style: DockMarkStyle) {
        val state = newState()
        val backgrounds = listOf(0xfffafafa, 0xff15213a, 0xffcf263b)
        val inks = listOf(0xff1672b9, 0xffc5dcff, 0xffffffff)
        state.apps = state.apps.mapIndexed { index, app ->
            if (index >= backgrounds.size) return@mapIndexed app
            val tile = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(tile)
            canvas.drawColor(backgrounds[index].toInt())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = inks[index].toInt() }
            when (index) {
                0 -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 6f
                    canvas.drawRoundRect(17f, 25f, 79f, 66f, 4f, 4f, paint)
                    canvas.drawLine(33f, 74f, 63f, 74f, paint)
                }
                1 -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 9f
                    canvas.drawPath(android.graphics.Path().apply {
                        moveTo(28f, 70f); lineTo(28f, 28f); lineTo(68f, 68f); lineTo(68f, 26f)
                    }, paint)
                }
                else -> canvas.drawPath(android.graphics.Path().apply {
                    moveTo(32f, 22f); lineTo(72f, 48f); lineTo(32f, 74f); close()
                }, paint)
            }
            app.copy(icon = AppIcons.load(BitmapDrawable(context.resources, tile)))
        }
        repeat(style.ordinal) { state.cycleDockMarks() }
        assertEquals(style, state.dockMarks)
        assertEquals(style, LauncherState(context, CoroutineScope(SupervisorJob() + Dispatchers.Main)).dockMarks)
        shoot("dock-" + style.name.lowercase(), state)
    }

    @Test fun dockBoneUsesAdaptiveMonochromeUntilFocused() {
        val blue = 0xff268bdd.toInt()
        fun disc(x: Float, color: Int) = BitmapDrawable(context.resources,
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { bitmap ->
                Canvas(bitmap).drawCircle(x, 48f, 10f, Paint().apply { this.color = color })
            },
        )
        val icon = AppIcons.load(AdaptiveIconDrawable(ColorDrawable(-1), disc(36f, blue), disc(60f, -1)))
        val mono = icon.image(DockMarkStyle.Bone, false)!!.asAndroidBitmap()
        val focused = icon.image(DockMarkStyle.Bone, true)!!.asAndroidBitmap()
        assertEquals(0, mono.getPixel(50, 80))
        assertEquals(-1, mono.getPixel(110, 80))
        assertEquals(blue, focused.getPixel(50, 80))
        assertEquals(0, focused.getPixel(110, 80))
    }

    /** A small outlined screen on its own layer. Plates keeps the backing because the glyph covers so little. */
    private fun adaptiveTv(ink: Int, background: Drawable): AdaptiveIconDrawable {
        val foreground = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(foreground)
        val paint = Paint().apply { color = ink }
        canvas.drawRect(40f, 43f, 56f, 53f, paint)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        canvas.drawRect(42f, 45f, 54f, 51f, paint)
        paint.xfermode = null
        canvas.drawRect(44f, 54f, 52f, 56f, paint)
        return AdaptiveIconDrawable(background, BitmapDrawable(context.resources, foreground))
    }

    @Test fun dockDropsSolidAdaptiveTvBackgroundAndLiftsDarkInk() {
        val blue = 0xff268bdd.toInt()
        val bone = 0xffede7da.toInt()
        val solidBitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(blue) }
        for (background in listOf(ColorDrawable(blue), BitmapDrawable(context.resources, solidBitmap))) {
            for (ink in listOf(-1, 0xff191919.toInt())) {
                val icon = AppIcons.load(adaptiveTv(ink, background))
                fun image(style: DockMarkStyle) = requireNotNull(icon.image(style, false)).asAndroidBitmap()
                val plate = image(DockMarkStyle.Plates)
                assertEquals("backing beside TV", blue, plate.getPixel(20, 80))
                assertEquals("foreground stroke", ink, plate.getPixel(80, 70))
                for (style in listOf(DockMarkStyle.Cutout, DockMarkStyle.Bone)) {
                    val result = image(style)
                    assertEquals("$style outside TV", 0, result.getPixel(20, 80))
                    assertEquals("$style inside TV", 0, result.getPixel(80, 80))
                    assertEquals("$style TV stroke for ${ink.toUInt().toString(16)} on ${background.javaClass.simpleName}",
                        if (style == DockMarkStyle.Cutout && ink == -1) ink else bone,
                        result.getPixel(80, 70))
                }
                val focused = requireNotNull(icon.image(DockMarkStyle.Bone, true)).asAndroidBitmap()
                assertEquals("focused backing", 0, focused.getPixel(20, 80))
                assertEquals("focused TV stroke", if (ink == -1) ink else bone, focused.getPixel(80, 70))
            }
        }
    }

    @Test fun dockKeepsAnIllustratedAdaptiveBackground() {
        val artwork = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(artwork)
        canvas.drawColor(0xff268bdd.toInt())
        canvas.drawCircle(34f, 48f, 4f, Paint().apply { color = -1 })
        val icon = AppIcons.load(adaptiveTv(-1, BitmapDrawable(context.resources, artwork)))
        val plate = requireNotNull(icon.image(DockMarkStyle.Plates, false)).asAndroidBitmap()
        assertTrue(plate.sameAs(requireNotNull(icon.image(DockMarkStyle.Cutout, false)).asAndroidBitmap()))
    }

    @Test fun dockKeepsAllFourFloatingAdaptiveMarksIdenticalToPlates() {
        for (fixture in DockIconFixture.entries) {
            val bitmap = Bitmap.createBitmap(fixture.pixels(), DockIconFixture.SIZE, DockIconFixture.SIZE,
                Bitmap.Config.ARGB_8888)
            val foreground = android.graphics.drawable.InsetDrawable(BitmapDrawable(context.resources, bitmap), 0.25f)
            val icon = AppIcons.load(AdaptiveIconDrawable(ColorDrawable(0xff268bdd.toInt()), foreground))
            val plate = requireNotNull(icon.image(DockMarkStyle.Plates, false))
            assertEquals(fixture.name, 0, plate.asAndroidBitmap().getPixel(2, 80))
            // The dock mutes an unfocused plate, so Cutout must reuse the same image as well as its pixels.
            assertTrue(fixture.name, plate === icon.image(DockMarkStyle.Cutout, false))
        }
    }

    @Test fun dockTestsTheRawCanvasOfABackgroundOnlyAdaptiveIcon() {
        val tile = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(tile)
        canvas.drawColor(0xff268bdd.toInt())
        canvas.drawCircle(48f, 48f, 8f, Paint().apply { color = -1 })
        val icon = AppIcons.load(AdaptiveIconDrawable(BitmapDrawable(context.resources, tile), null))
        val cutout = requireNotNull(icon.image(DockMarkStyle.Cutout, false)).asAndroidBitmap()
        assertEquals("backing", 0, cutout.getPixel(20, 80))
        assertEquals("glyph", -1, cutout.getPixel(80, 80))
    }

    @Test fun dockPlates() = dockMarksShot(DockMarkStyle.Plates)
    @Test fun dockCutout() = dockMarksShot(DockMarkStyle.Cutout)
    @Test fun dockBone() = dockMarksShot(DockMarkStyle.Bone)

    private fun dockDetailShot(style: DockMarkStyle) {
        val state = newState()
        // Leave focus on the first app so the fixtures show their unfocused treatment.
        state.apps = state.apps.mapIndexed { i, app ->
            val fixture = DockIconFixture.entries.getOrNull(i - 1) ?: return@mapIndexed app
            val bitmap = Bitmap.createBitmap(fixture.pixels(), DockIconFixture.SIZE, DockIconFixture.SIZE,
                Bitmap.Config.ARGB_8888)
            val icon = AppIcons.load(BitmapDrawable(context.resources, bitmap))
            val plate = requireNotNull(icon.image(DockMarkStyle.Plates, false)).asAndroidBitmap()
            val cutout = requireNotNull(icon.image(DockMarkStyle.Cutout, false)).asAndroidBitmap()
            assertTrue(fixture.name, plate.sameAs(cutout))
            app.copy(label = fixture.name, icon = icon)
        }
        val tv = AppEntry("fixture.tv", "TV", null, AppIcons.load(adaptiveTv(-1, ColorDrawable(0xff268bdd.toInt()))), Intent())
        state.apps += tv
        state.pin(tv)
        repeat(style.ordinal) { state.cycleDockMarks() }
        shoot("dock-details-" + style.name.lowercase(), state)
    }

    @Test fun dockDetailsPlates() = dockDetailShot(DockMarkStyle.Plates)
    @Test fun dockDetailsCutout() = dockDetailShot(DockMarkStyle.Cutout)
    @Test fun dockDetailsBone() = dockDetailShot(DockMarkStyle.Bone)

    @OptIn(ExperimentalTestApi::class)
    @Test fun homeBackdropFollowsContinueWatchingFocus() {
        val state = newState()
        val wallpaper = requireNotNull(state.walls.current).url
        val watch = state.items.single()
        val dockLabels = state.pinnedApps.map { hasText(it.label) }.reduce { left, right -> left or right }
        shoot("home-backdrop-focus", state)

        val dock = compose.onNode(dockLabels and hasClickAction() and isFocused())
        val card = compose.onNode(hasText(watch.title) and hasClickAction())
        val topBar = compose.onNode(hasContentDescription("Menu") and hasClickAction())
        fun move(from: SemanticsNodeInteraction, direction: Key, to: SemanticsNodeInteraction, backdrop: String) {
            from.assertIsFocused().performKeyInput { pressKey(direction) }
            compose.mainClock.advanceTimeBy(800)
            to.assertIsFocused()
            compose.waitUntil(conditionDescription = "Home requests the expected backdrop after $direction", timeoutMillis = 2_000) {
                homeBackdropRequest == backdrop
            }
        }

        val label = compose.onNodeWithText("Continue watching")
        val show = requireNotNull(watch.backdrop)
        move(dock, Key.DirectionUp, label, wallpaper)
        capture("continue-label-focused")
        move(label, Key.DirectionUp, topBar, wallpaper)
        move(topBar, Key.DirectionDown, label, wallpaper)
        move(label, Key.DirectionDown, dock, wallpaper)
        move(dock, Key.DirectionUp, label, wallpaper)
        move(label, Key.DirectionRight, card, show)
        move(card, Key.DirectionLeft, label, wallpaper)
        move(label, Key.DirectionCenter, card, show)
        move(card, Key.DirectionDown, dock, wallpaper)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun headingCanEnterCardsAfterTheFirstHasScrolledAway() {
        val state = newState()
        val movie = state.items.single()
        state.items = (1..8).map { movie.copy(title = "Preview film $it", imdb = null) }
        shoot("continue-long-row", state)
        val label = compose.onNodeWithText("Continue watching")
        val focused = compose.onNode(isFocused() and hasClickAction())
        fun press(key: Key) {
            focused.performKeyInput { pressKey(key) }
            compose.mainClock.advanceTimeBy(500)
        }
        press(Key.DirectionUp)
        label.assertIsFocused()
        press(Key.DirectionRight)
        repeat(state.items.size - 1) { press(Key.DirectionRight) }
        compose.onNode(hasText(state.items.last().title) and hasClickAction()).assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionUp)
        label.assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNode(hasText(state.items.first().title) and hasClickAction()).assertIsFocused()
    }

    /** Nothing in progress: no Continue Watching row (owner, minimalist). */
    @Test fun homeEmpty() = shoot("home-empty", newState()) { it.items = emptyList() }

    @OptIn(ExperimentalTestApi::class)
    @Test fun scoresOpensFromTheDockInThreePresses() {
        val state = scoresState()
        shoot("scores-remote-focus", state)

        val dock = compose.onNode(hasText(state.pinnedApps.first().label) and hasClickAction())
        val label = compose.onNodeWithText("Continue watching")
        val scores = compose.onNode(hasText("Scores") and hasClickAction())
        dock.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        label.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        scores.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        assertTrue(state.scores.open)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun topBarRemembersItsLastFocusWithoutContinueWatching() {
        val state = scoresState().also { it.items = emptyList() }
        shoot("top-bar-remote-focus", state)
        compose.onNodeWithText("Continue watching").assertDoesNotExist()

        val focused = compose.onNode(isFocused() and hasClickAction())
        val scores = compose.onNode(hasText("Scores") and hasClickAction())
        val settings = compose.onNode(hasContentDescription("Settings") and hasClickAction())
        focused.performKeyInput { pressKey(Key.DirectionUp) }
        scores.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        settings.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        settings.assertIsNotFocused()
        focused.performKeyInput { pressKey(Key.DirectionUp) }
        settings.assertIsFocused()
    }

    @Test fun allAppsHasNoTraktAction() {
        val state = newState().also { it.screen = Screen.DRAWER }
        shoot("all-apps-remote", state)
        compose.onNodeWithText("All apps").assertIsDisplayed()
        compose.onNodeWithText("Trakt", substring = true).assertDoesNotExist()
    }

    // The menu normally opens when its wordmark has focus; here it's opened directly once Home has settled.
    @Test fun menu() = shoot("menu", newState()) { it.veilMenuOpen = true }

    private fun photoMenuState(): LauncherState {
        File(context.filesDir, "wallpapers.json").writeText(
            """[{"id":"forest","title":"Fog in the valley","mood":"moody-green","url":"https://preview/wall.jpg"},
                {"id":"ridge","title":"Mountain ridge","mood":"landscape","url":"https://preview/la.jpg"}]""",
        )
        return newState()
    }

    @Test fun photoMenuHasChoicesByDayAndNightInEverySeason() {
        val photos = photoMenuState().walls.library.all
        for (month in listOf(1, 4, 7, 10)) {
            for (night in listOf(false, true)) {
                val rotation = WallpaperRotation(LocalDate.of(2026, month, 15), night, team = null, moment = null)
                val choices = rotation.order(photos)
                assertTrue("Expected two photos for $rotation", choices.distinctBy { it.url }.size >= 2)
                assertTrue("Expected two titles for $rotation", choices.distinctBy { it.title }.size >= 2)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun menuNextPhotoShowsTheCurrentPhoto() {
        val state = photoMenuState()
        shoot("menu-next-photo", state) { it.veilMenuOpen = true }
        val before = requireNotNull(state.walls.current)
        val nextPhoto = hasText("Next photo") and hasClickAction()
        compose.onNode(nextPhoto and hasText("Now: ${before.title}"))
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(150)

        val after = requireNotNull(state.walls.current)
        assertNotEquals(before.url, after.url)
        compose.onNode(nextPhoto and hasText("Now: ${after.title}")).assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun wallpaperVotesPersistAndClearFromTheRemote() {
        val state = photoMenuState()
        shoot("photo-votes-overview", state) { it.veilMenuOpen = true }
        fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
        fun key(label: String, key: Key) {
            button(label).assertIsFocused().performKeyInput { pressKey(key) }
            compose.mainClock.advanceTimeBy(150)
        }
        key("Next photo", Key.DirectionDown)
        key("Wallpaper", Key.DirectionCenter)
        val previous = requireNotNull(state.walls.current)
        key("Next photo", Key.DirectionCenter)
        val current = requireNotNull(state.walls.current)
        assertNotEquals(previous, current)
        button("More like this").assertIsDisplayed()
        key("Next photo", Key.DirectionDown)
        key("More like this", Key.DirectionCenter)
        assertEquals(current, state.walls.current)
        val restored = newState().walls
        assertEquals(state.walls.order, restored.order)
        assertEquals(current, restored.current)
        compose.onNode(hasText("Photo votes") and hasText("1")).assertIsDisplayed()
        capture("wallpaper-votes")

        key("More like this", Key.DirectionDown)
        key("Not this one", Key.DirectionCenter)
        assertNotEquals(current, state.walls.current)
        val export = File(context.getExternalFilesDir(null), "photo-votes.json")
        val saved = org.json.JSONObject(export.readText())
        assertEquals(setOf(current.id), saved.keys().asSequence().toSet())
        assertEquals("hide", saved.getString(current.id!!))
        assertFalse(current in newState().walls.order)

        key("Not this one", Key.DirectionCenter)
        assertNull(state.walls.current)
        assertTrue(newState().walls.order.isEmpty())
        compose.onNode(hasText("Photo votes") and hasText("2")).assertIsFocused()
        key("Photo votes", Key.DirectionCenter)
        compose.onNodeWithText("Press again to clear").assertIsDisplayed()
        assertFalse(current in state.walls.order)
        key("Photo votes", Key.DirectionCenter)
        compose.onNode(hasText("Photo votes") and hasText("0")).assertIsDisplayed()
        assertEquals(0, org.json.JSONObject(export.readText()).length())
        assertTrue(current in newState().walls.order)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun menuLooks() {
        val state = newState()
        state.setTheme(Themes.default)
        shoot("menu-look-ravine-quick", state) { it.veilMenuOpen = true }
        fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
        var row = "Next photo"
        for (target in listOf("Wallpaper", "Home", "Ambient", "Look", "Game day")) {
            button(row).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.mainClock.advanceTimeBy(150)
            row = target
        }
        button(row).assertIsFocused()
        for (theme in Themes.all) {
            compose.runOnUiThread { state.setTheme(theme) }
            compose.mainClock.advanceTimeBy(150)
            capture("menu-look-${theme.id}")
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun menuSections() {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        org.robolectric.Shadows.shadowOf(activityManager).setDeviceConfigurationInfo(
            android.content.pm.ConfigurationInfo().apply { reqGlEsVersion = 0x30000 },
        )
        org.robolectric.Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val state = newState()
        state.chooseMusicStyle("viz")
        shoot("menu-overview", state) { it.veilMenuOpen = true }
        fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
        for (label in listOf("Next photo", "Start Ambient now", "Score alerts")) {
            button(label).assertIsDisplayed()
        }
        button("Next photo").assertIsFocused()
        val settings = mapOf(
            "Wallpaper" to listOf("Next photo", "Photo votes", "Change photo every", "Picture depth", "Film grain", "While music plays"),
            "Home" to listOf("Continue watching cards"),
            "Ambient" to listOf("Starts after", "With music"),
            "Look" to listOf("Theme", "Dock marks", "Colours from the photo", "Netflix button", "Double press: Scores", "Interface sounds", "Seasonal touches", "Ad-blocking pill"),
            "Game day" to listOf("Dodgers", "Lakers", "Raiders", "Team wallpapers", "Team visualizer", "Watch games in", "Alert delay"),
            "Weather" to listOf("Weather"),
            "Visualizer" to listOf("Visualizer settings"),
            "Yak" to listOf("The Yak daily", "Yak rewind"),
            "Updates" to listOf("Update ready", "Check for updates", "Install updates"),
        )
        for (section in settings.keys) button(section).assertIsDisplayed()
        // Exercise the conditional settings with local fixture state.
        compose.runOnUiThread {
            state.updates.release = Updates.Release(Updates.Version(0, 1, 0, 20), "https://fixture.invalid/update")
        }
        var previous = "Next photo"
        for ((section, labels) in settings) {
            button(previous).performKeyInput { pressKey(Key.DirectionDown) }
            compose.mainClock.advanceTimeBy(150)
            button(section).assertIsFocused()
            button(section).performKeyInput { pressKey(Key.DirectionCenter) }
            compose.mainClock.advanceTimeBy(150)
            org.junit.Assert.assertTrue("Menu should stay open after entering $section", state.veilMenuOpen)
            button(labels.first()).assertIsFocused()
            for (label in labels) button(label).assertIsDisplayed()
            if (section == "Look") {
                assertTrue(state.remote.doubleScores(configured = true))
                val toggle = hasText("Double press: Scores") and hasClickAction()
                compose.onNode(toggle and hasText("Off")).performSemanticsAction(SemanticsActions.OnClick)
                compose.mainClock.advanceTimeBy(150)
                compose.onNode(toggle and hasText("On")).assertIsDisplayed()
                assertTrue(NetflixButton.doubleScoresOverride(NetflixButton.prefs(context)) == true)
            }
            if (section == "Home") {
                val cards = hasText("Continue watching cards") and hasClickAction()
                for ((from, to) in listOf("Full" to "Compact", "Compact" to "Full")) {
                    compose.onNode(cards and hasText(from)).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
                    compose.mainClock.advanceTimeBy(150)
                    compose.onNode(cards and hasText(to)).assertIsDisplayed()
                    assertEquals(to == "Compact", context.getSharedPreferences("veil", Context.MODE_PRIVATE)
                        .getBoolean("compact_continue_cards", false))
                }
            }
            if (section == "Wallpaper") capture("menu-wallpaper")
            button(labels.first()).performKeyInput { pressKey(Key.Back) }
            compose.mainClock.advanceTimeBy(150)
            button(section).assertIsFocused()
            previous = section
        }
    }

    @Test fun ambient() = shoot("ambient", newState()) { it.startAmbient() }

    @Test fun ambientPassesMediaAndVolumeKeysButDismissesOnBackAndOk() {
        val state = newState()
        state.startAmbient()
        for (key in listOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        )) {
            assertFalse("Ambient consumed key down for $key", state.onKey(key, down = true))
            assertFalse("Ambient consumed key up for $key", state.onKey(key, down = false))
            assertTrue("Ambient dismissed on $key", state.ambient)
        }
        for (key in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER)) {
            state.startAmbient()
            assertTrue(state.onKey(key, down = true))
            assertFalse(state.ambient)
            assertTrue(state.onKey(key, down = false))
        }
    }

    @Test fun vizSettings() = shoot("viz-settings", newState()) { it.vizSettingsOpen = true }

    // ---- Game day: a fake source, so previews don't depend on ESPN ----

    private fun gameDay(state: dev.veil.launcher.data.Game.State, ours: Int? = null, theirs: Int? = null, detail: String = "", channel: String? = null) {
        val now = System.currentTimeMillis()
        val start = when (state) {
            dev.veil.launcher.data.Game.State.PRE -> now + 2 * 60 * 60_000L
            dev.veil.launcher.data.Game.State.LIVE -> now - 70 * 60_000L
            dev.veil.launcher.data.Game.State.FINAL -> now - 150 * 60_000L
        }
        val game = dev.veil.launcher.data.Game(
            id = "401910100", team = dev.veil.launcher.data.MyTeams.LAKERS, opponent = "Jazz", opponentAbbr = "UTAH",
            home = true, startMs = start, state = state, detail = detail, ourScore = ours, theirScore = theirs,
            broadcast = "Spectrum Sports Net", channel = channel,
        )
        dev.veil.launcher.data.GameDay.reset()
        dev.veil.launcher.data.GameDay.decorateWithCourtside = false
        dev.veil.launcher.data.GameDay.source = object : dev.veil.launcher.data.GameSource {
            override fun schedule(team: dev.veil.launcher.data.Team) = if (team.key == "lakers") listOf(game) else emptyList()
            override fun refresh(game: dev.veil.launcher.data.Game) = game
        }
        dev.veil.launcher.data.GameDay.tick(context)
    }

    private fun yakItem() = dev.veil.launcher.data.YouTubeShows.toItem(
        dev.veil.launcher.data.YouTubeShows.Episode(
            dev.veil.launcher.data.YouTubeShows.THE_YAK, "ezKrO5NNDuE",
            "Brandon Is Sick And Tired Of Being Ignored In The Yak Group Chat", "11-18-26", System.currentTimeMillis(),
        ),
        isNew = true,
    )

    @Test fun continueCardsFull() = continueCardPreview(compact = false)

    @Test fun continueCardsCompact() = continueCardPreview(compact = true)

    @OptIn(ExperimentalTestApi::class)
    private fun continueCardPreview(compact: Boolean) {
        if (compact) {
            context.getSharedPreferences("veil", Context.MODE_PRIVATE).edit()
                .putBoolean("compact_continue_cards", true).commit()
        }
        val state = newState()
        val movie = state.items.single()
        val episode = movie.copy(
            isMovie = false, title = "Field Notes", season = 2, episode = 7, isNew = true,
            episodeTitle = "Across the high desert and into the canyon, following the old railway from the foothills to the coast before the last light fades",
            progress = 0f, runtime = null,
        )
        state.items = listOf(episode, movie)
        val style = if (compact) "compact" else "full"
        shoot("continue-$style-unfocused", state)
        val card = hasClickAction() and hasText(episode.title)
        val movieCard = hasClickAction() and hasText(movie.title)
        compose.onNode(card and hasText("New")).assertIsDisplayed()
        if (compact) {
            compose.onNode(card and hasText(episode.episodeLine)).assertDoesNotExist()
            compose.onNode(movieCard and hasText(movie.remainingLine)).assertDoesNotExist()
        } else {
            compose.onNode(card and hasText(episode.episodeLine)).assertIsDisplayed()
            compose.onNode(movieCard and hasText(movie.remainingLine)).assertIsDisplayed()
        }
        compose.onNode(isFocused() and hasClickAction()).performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Continue watching").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNode(card).assertIsFocused()
        val hero = compose.onNodeWithText(episode.heroLine, useUnmergedTree = true)
        hero.assertIsDisplayed()
        if (compact) {
            val layouts = mutableListOf<TextLayoutResult>()
            hero.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(2, layout.lineCount)
            assertFalse(layout.hasVisualOverflow)
        }
        capture("continue-$style-focused")
    }

    @Test fun yakCard() = shoot("yak-card", newState()) { s ->
        s.items = listOf(yakItem()) + s.items
        s.focused = s.items.first(); s.focusArea = "cw"
    }

    @Test fun menuUpdate() = shoot("menu-update", newState()) { s ->
        s.updates.release = Updates.Release(Updates.Version(0, 1, 0, 20), "https://example.invalid/ravine.apk")
        s.veilMenuOpen = true
    }

    @Test fun gameTonightCourtside() {
        gameDay(dev.veil.launcher.data.Game.State.PRE, channel = "512 · Spectrum SportsNet LA")
        shoot("game-tonight-courtside", newState())
    }

    // ---- Courtside scores (D49): sample data in Courtside's TV format ----

    private fun team(id: String, abbr: String, name: String, color: String, score: String, result: String? = null) =
        """{"id":"$id","abbr":"$abbr","name":"$name","logo":"https://preview/logo/$abbr-${color.removePrefix("#")}.png","color":"$color","score":"$score","record":"6-4"${result?.let { ",\"result\":\"$it\"" } ?: ""}}"""

    private val scoresJson = """{"games":[
      {"id":"NFL-1","eventId":"1","feed":"NFL","league":"NFL","date":"2026-11-22T21:25Z","state":"in","status":"4:12 - 3rd","favorite":true,"pick":"Close game · Division rivals","situation":"DEN ball, 2nd & 6 at LV 34",
       "channel":{"name":"US: CBS Los Angeles HD","number":"2"},"teams":[${team("13", "LV", "Raiders", "#a5acaf", "17")},${team("7", "DEN", "Broncos", "#fb4f14", "20")}]},
      {"id":"NFL-2","eventId":"2","feed":"NFL","league":"NFL","date":"2026-11-22T21:25Z","state":"in","status":"9:40 - 3rd","favorite":false,
       "channel":{"name":"US: FOX 11 Los Angeles","number":"11"},"teams":[${team("12", "KC", "Chiefs", "#e31837", "24")},${team("24", "LAC", "Chargers", "#0080c6", "10")}]},
      {"id":"NBA-3","eventId":"3","feed":"NBA","league":"NBA","date":"2026-11-23T02:30Z","state":"pre","status":"6:30 PM PST","favorite":true,"pick":"Two top-five records",
       "channel":{"name":"US: Spectrum SportsNet LA FHD","number":"512"},"teams":[${team("13", "LAL", "Lakers", "#fdb927", "")},${team("2", "BOS", "Celtics", "#007a33", "")}]},
      {"id":"NFL-4","eventId":"4","feed":"NFL","league":"NFL","date":"2026-11-23T01:20Z","state":"pre","status":"5:20 PM PST","favorite":false,
       "channel":{"name":"US: NBC 4 Los Angeles","number":"4"},"teams":[${team("17", "NE", "Patriots", "#c60c30", "")},${team("25", "SF", "49ers", "#b3995d", "")}]},
      {"id":"NFL-5","eventId":"5","feed":"NFL","league":"NFL","date":"2026-11-22T18:00Z","state":"post","status":"Final","favorite":false,
       "teams":[${team("3", "CHI", "Bears", "#c83803", "27", "win")},${team("9", "GB", "Packers", "#ffb612", "23", "loss")}]},
      {"id":"NBA-6","eventId":"6","feed":"NBA","league":"NBA","date":"2026-11-23T00:00Z","state":"in","status":"5:02 - 3rd","favorite":false,
       "channel":{"name":"US: NBA TV HD","number":"230"},"teams":[${team("9", "GS", "Warriors", "#3f6fd1", "71")},${team("21", "PHX", "Suns", "#e56020", "64")}]},
      {"id":"NBA-7","eventId":"7","feed":"NBA","league":"NBA","date":"2026-11-22T20:00Z","state":"post","status":"Final","favorite":false,
       "teams":[${team("14", "MIA", "Heat", "#d0304c", "104", "loss")},${team("7", "DEN", "Nuggets", "#fec524", "110", "win")}]}
    ]}"""

    private val gameJson = """{"teamIds":["13","7"],"headline":"",
      "compare":[{"label":"Total Yards","values":["288","311"],"bars":[93,100],"winner":"home"},
        {"label":"Passing","values":["201","174"],"bars":[100,87],"winner":"away"},
        {"label":"Rushing","values":["87","137"],"bars":[64,100],"winner":"home"},
        {"label":"Turnovers","values":["1","0"],"bars":[100,0],"winner":"home"},
        {"label":"Possession","values":["19:02","20:46"]},
        {"label":"1st Downs","values":["16","18"],"bars":[89,100],"winner":"home"}],
      "performers":[{"teamId":"13","label":"Passing Yards","athlete":"G. Smith","line":"17/24, 201 YDS, 1 TD"},
        {"teamId":"13","label":"Rushing Yards","athlete":"A. Jeanty","line":"12 CAR, 61 YDS"},
        {"teamId":"13","label":"Receiving Yards","athlete":"B. Bowers","line":"6 REC, 84 YDS, 1 TD"},
        {"teamId":"7","label":"Passing Yards","athlete":"B. Nix","line":"15/22, 174 YDS, 2 TD"},
        {"teamId":"7","label":"Rushing Yards","athlete":"J. Dobbins","line":"14 CAR, 79 YDS"},
        {"teamId":"7","label":"Receiving Yards","athlete":"C. Sutton","line":"5 REC, 71 YDS, 1 TD"}],
      "moments":[{"teamId":"7","kind":"score","period":"3","clock":"8:51","text":"Bo Nix pass to Courtland Sutton for 22 yds for a TD","score":"17–20"},
        {"teamId":"13","kind":"score","period":"2","clock":"0:04","text":"Daniel Carlson 48 yd field goal","score":"17–13"},
        {"teamId":"7","kind":"turnover","period":"2","clock":"6:10","text":"Geno Smith pass intercepted by Pat Surtain II","score":null},
        {"teamId":"7","kind":"score","period":"2","clock":"9:22","text":"J.K. Dobbins 3 yd run for a TD","score":"14–13"},
        {"teamId":"13","kind":"score","period":"1","clock":"3:30","text":"Geno Smith pass to Brock Bowers for 9 yds for a TD","score":"14–6"}]}"""

    private val standingsJson = """{"league":"NFL","standings":{"season":"2026","groups":[
      {"name":"AFC West","rows":[{"abbr":"DEN","name":"Broncos","record":"8-2","gamesBack":"-","streak":"W3"},{"abbr":"KC","name":"Chiefs","record":"7-3","gamesBack":"1","streak":"W1"},
        {"abbr":"LAC","name":"Chargers","record":"6-4","gamesBack":"2","streak":"L1"},{"abbr":"LV","name":"Raiders","record":"4-6","gamesBack":"4","streak":"L2"}]},
      {"name":"AFC East","rows":[{"abbr":"NE","name":"Patriots","record":"8-3","gamesBack":"-","streak":"W5"},{"abbr":"BUF","name":"Bills","record":"7-3","gamesBack":"0.5","streak":"W2"}]}]}}"""

    // Courtside's /api/tv/notable (ravine#22); the same shape as the unit-test fixture.
    private val notableJson = javaClass.getResourceAsStream("/courtside/tv-notable.json")!!.bufferedReader().readText()

    private fun standingsTeam(id: String, abbr: String, name: String, record: String, color: String, streak: String) =
        """{"teamId":"$id","abbr":"$abbr","name":"$name","record":"$record","color":"#$color","streak":"$streak","logo":"https://preview/logo/$abbr-$color.png"}"""

    private fun conferenceStandings(league: String, name: String, vararg rows: String, logo: String? = null): String {
        val headerLogo = logo?.let { ",\"logo\":\"$it\"" }.orEmpty()
        return """{"league":"$league","standings":{"season":"2026","groups":[{"name":"$name"$headerLogo,"rows":[${rows.joinToString(",")}]}]}}"""
    }

    private val afcLogo = "https://preview.invalid/logo/AFC-C13C44.png"
    private val nflConference = conferenceStandings(
        "NFL", "AFC",
        standingsTeam("2", "BUF", "Bills", "9-2", "498DDE", "W4"),
        standingsTeam("12", "KC", "Chiefs", "8-3", "EE6D76", "W2"),
        standingsTeam("7", "DEN", "Broncos", "8-3", "F18B5A", "W1"),
        standingsTeam("33", "BAL", "Ravens", "7-4", "9D85D9", "L1"),
        standingsTeam("34", "HOU", "Texans", "7-4", "E36782", "W2"),
        standingsTeam("24", "LAC", "Chargers", "6-5", "61AFDA", "L1"),
        standingsTeam("13", "LV", "Raiders", "6-5", "A5ACAF", "W2"),
        standingsTeam("23", "PIT", "Steelers", "5-6", "EAB24E", "L1"),
        standingsTeam("17", "NE", "Patriots", "5-6", "7E92B5", "W1"),
        logo = afcLogo,
    )

    private val nbaConference = conferenceStandings(
        "NBA", "Western Conference",
        standingsTeam("25", "OKC", "Thunder", "13-2", "55ADDD", "W6"),
        standingsTeam("7", "DEN", "Nuggets", "11-4", "F6C557", "W2"),
        standingsTeam("24", "SA", "Spurs", "10-5", "B6BBC4", "L1"),
        standingsTeam("13", "LAL", "Lakers", "10-5", "F4C346", "W3"),
        standingsTeam("10", "HOU", "Rockets", "9-6", "E36179", "W2"),
        standingsTeam("16", "MIN", "Timberwolves", "9-6", "76BA80", "L1"),
        standingsTeam("21", "PHX", "Suns", "8-7", "E98A55", "W1"),
        standingsTeam("9", "GS", "Warriors", "8-7", "5495DB", "W2"),
        standingsTeam("29", "MEM", "Grizzlies", "7-8", "7F9BC6", "L2"),
        standingsTeam("12", "LAC", "Clippers", "6-9", "F37C8B", "W1"),
        standingsTeam("6", "DAL", "Mavericks", "6-9", "76A8D8", "L1"),
        standingsTeam("22", "POR", "Trail Blazers", "5-10", "EA806B", "L3"),
    )

    private fun scoresState(
        detail: String = gameJson,
        board: String = scoresJson,
        standings: Map<String, String> = mapOf("NFL" to standingsJson),
    ): LauncherState = newState().also { s ->
        s.scores.forceAvailable = true
        s.scores.fetcher = { path ->
            when {
                path.startsWith("/api/tv/scores") -> board
                path.startsWith("/api/tv/game") -> detail
                path.startsWith("/api/tv/standings") -> standings[path.substringAfter("league=")]
                path.startsWith("/api/tv/notable") -> notableJson
                else -> null
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun scoresFullSlate() {
        val state = scoresState(board = fullScoresSlate())
        shoot("scores-full-slate", state) { it.scores.show() }
        val scores = state.scores
        val labels = scores.tabs
        assertEquals("Your teams", labels.first())
        assertEquals("Standings", labels.last())

        fun tabNode(tab: String) = compose.onNodeWithText(CourtsideScores.leagueLabel(tab), useUnmergedTree = true)
        val firstLabel = tabNode(labels.first()).fetchSemanticsNode()
        for (tab in labels) {
            val label = tabNode(tab).assertIsDisplayed().fetchSemanticsNode()
            assertEquals("Same tab row: $tab", firstLabel.boundsInRoot.top, label.boundsInRoot.top, 1f)
            assertEquals("Visible without scrolling: $tab", label.size.width.toFloat(), label.boundsInRoot.width, 1f)
        }
        val header = compose.onNodeWithText("Live now", useUnmergedTree = true).fetchSemanticsNode()
        val gap = header.boundsInRoot.top - firstLabel.boundsInRoot.bottom
        assertTrue("First section sits directly under the tabs", gap in 0f..(2f * firstLabel.size.height))

        fun checkTab(tab: String): SemanticsNodeInteraction {
            assertEquals(tab, scores.tab)
            val label = tabNode(tab).assertIsDisplayed().fetchSemanticsNode()
            assertEquals("Single-line label height: $tab", firstLabel.size.height, label.size.height)
            assertEquals("Whole selected label is visible: $tab", label.size.width.toFloat(), label.boundsInRoot.width, 1f)
            val rowText = when (tab) {
                "Standings" -> "Broncos"
                "Notable" -> scores.notable.first().name
                else -> "North City"
            }
            if (tab == "More") {
                for (league in listOf("NHL", "Premier League", "MLS")) {
                    compose.onNodeWithText(league, useUnmergedTree = true).assertIsDisplayed()
                }
            }
            val matches = compose.onAllNodes(hasClickAction() and hasAnyDescendant(hasText(rowText)), useUnmergedTree = true)
            val rows = matches.fetchSemanticsNodes()
            val top = rows.indices.minBy { rows[it].boundsInRoot.top }
            return matches[top].assertIsFocused()
        }

        var row = checkTab(labels.first())
        fun step(tab: String, key: Key) {
            row.performKeyInput { pressKey(key) }
            repeat(8) {
                compose.mainClock.advanceTimeBy(100)
                ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            row = checkTab(tab)
        }
        labels.drop(1).forEach { step(it, Key.DirectionRight) }
        labels.asReversed().drop(1).forEach { step(it, Key.DirectionLeft) }
    }

    // ravine#100: Yesterday's finals by league; OK on a row opens that game's page.
    @OptIn(ExperimentalTestApi::class)
    @Test fun scoresYesterday() {
        val state = scoresState()
        shoot("scores-yesterday", state) { it.scores.show(); it.scores.selectTab(ScoresState.YESTERDAY) }
        assertEquals(listOf("NFL", "NBA"), state.scores.yesterdayLeagues().map { it.first })
        compose.onNodeWithText("Bears", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Heat", useUnmergedTree = true).assertIsDisplayed()
        val row = compose.onAllNodes(hasClickAction() and hasAnyDescendant(hasText("Bears")), useUnmergedTree = true)[0]
        row.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(200)
        assertEquals("NFL-5", state.scores.game?.id)
    }

    @Test fun scoresShortcutClosesOnForegroundChangeScreenOffAndSecondDouble() {
        val controller = org.robolectric.Robolectric.buildService(HomeButtonService::class.java).create()
        val service = controller.get()
        val key = KeyEvent.KEYCODE_PROG_RED
        fun tap(code: Int): List<Boolean> = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { action ->
            service.onKeyEvent(KeyEvent(action, code))
        }
        fun doublePress() {
            repeat(2) { assertEquals(listOf(true, true), tap(key)) }
            ShadowLooper.idleMainLooper()
        }
        fun windowChanged(pkg: String, cls: String) {
            service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                packageName = pkg
                className = cls
            })
        }
        val prefs = NetflixButton.prefs(context)
        prefs.edit().putInt(NetflixButton.KEY, key).putBoolean(NetflixButton.DOUBLE_SCORES, true).apply()
        assertEquals(listOf(false, false), tap(key))
        prefs.edit().putString(NetflixButton.TARGET, "fixture.player").apply()
        windowChanged("fixture.player", "PlayerActivity")
        doublePress()
        val first = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        windowChanged(service.packageName, "android.app.Dialog")
        assertTrue(first.isShowing)
        assertEquals(listOf(false, false), tap(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(listOf(false, false), tap(KeyEvent.KEYCODE_VOLUME_UP))
        windowChanged("fixture.second", "PlayerActivity")
        assertFalse(first.isShowing)
        doublePress()
        val second = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(second.isShowing)
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        ShadowLooper.idleMainLooper()
        assertFalse(second.isShowing)
        doublePress()
        val third = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        doublePress()
        assertFalse(third.isShowing)
        controller.destroy()
    }

    @Test fun scoresOverPlayer() {
        compose.mainClock.autoAdvance = false
        val picture = photo("la.jpg").asImageBitmap()
        compose.setContent {
            VeilTheme {
                Box(Modifier.fillMaxSize()) {
                    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Text("Now playing   ·   Los Angeles", Modifier.align(Alignment.BottomStart).padding(28.dp),
                        color = androidx.compose.ui.graphics.Color.White)
                }
            }
        }
        val app = org.robolectric.Shadows.shadowOf(context as Application)
        val service = org.robolectric.Robolectric.buildService(HomeButtonService::class.java).create().get()
        val audio = listOf(service, context).map {
            org.robolectric.Shadows.shadowOf(it.getSystemService(AudioManager::class.java))
        }
        val panel = ScoresOverlay(service) {}
        panel.scores.fetcher = { path ->
            when {
                path.startsWith("/api/tv/scores") -> scoresJson
                path.startsWith("/api/tv/game") -> gameJson
                else -> null
            }
        }
        fun settle() {
            repeat(10) {
                compose.mainClock.advanceTimeBy(100)
                ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
        }
        fun press(code: Int) {
            compose.runOnUiThread {
                panel.key(KeyEvent(KeyEvent.ACTION_DOWN, code))
                panel.key(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            settle()
        }
        assertNull(app.peekNextStartedActivity())
        audio.forEach { assertNull(it.lastAudioFocusRequest) }
        compose.runOnUiThread { panel.show() }
        settle()
        val window = requireNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window)
        assertEquals(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, window.attributes.type)
        assertTrue(window.attributes.flags and LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(panel.scores.games.isNotEmpty())
        capture("scores-player-overlay", window.decorView)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertNotEquals(ScoresState.YOURS, panel.scores.tab)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(ScoresState.YOURS, panel.scores.tab)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(panel.scores.game != null)
        press(KeyEvent.KEYCODE_BACK)
        assertNull(panel.scores.game)
        assertTrue(panel.showing)
        press(KeyEvent.KEYCODE_BACK)
        assertFalse(panel.showing)
        assertNull(app.peekNextStartedActivity())
        audio.forEach { assertNull(it.lastAudioFocusRequest) }
    }

    @Test fun scoresGameDayCards() = gameDayCardsPreview(true)
    @Test fun scoresGameDayCardsWithoutNotable() = gameDayCardsPreview(false)

    @OptIn(ExperimentalTestApi::class)
    private fun gameDayCardsPreview(withNotable: Boolean) {
        val next = System.currentTimeMillis() + 3 * 86_400_000L
        GameDay.source = object : GameSource {
            override fun schedule(team: Team) = if (team == MyTeams.DODGERS) listOf(
                Game("future", team, "Padres", "SD", true, next, Game.State.PRE, "", null, null, null),
            ) else emptyList()
            override fun refresh(game: Game): Game? = null
        }
        GameDay.tick(context)
        val requests = ConcurrentLinkedQueue<String>()
        val state = scoresState()
        val original = state.scores.fetcher
        state.scores.fetcher = { path ->
            requests.add(path.substringBefore('?'))
            when {
                path.startsWith("/api/tv/notable") -> if (withNotable) notableJson else "[]"
                path.startsWith("/api/tv/standings") -> """{"standings":{"groups":[]}}"""
                else -> original(path)
            }
        }
        shoot(if (withNotable) "scores-game-day-cards" else "scores-game-day-no-notable", state) { it.scores.show() }
        compose.onNodeWithTag("game-day-card-NFL-1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("game-day-card-NBA-3", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("team-card-dodgers", useUnmergedTree = true).assertIsDisplayed()
        if (withNotable) {
            compose.onNodeWithText("Triple-double · Luka Doncic · 34 PTS · 12 REB · 11 AST", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(1, compose.onAllNodes(hasText("Luka Doncic", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        } else compose.onNodeWithText("Luka Doncic", substring = true, useUnmergedTree = true).assertDoesNotExist()
        val first = compose.onNodeWithTag("game-day-card-NFL-1", useUnmergedTree = true)
        first.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(500)
        assertEquals("NFL-1", state.scores.game?.id)
        repeat(10) {
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertTrue("/api/tv/game" in requests)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(500)
        assertNull(state.scores.game)
        repeat(8) {
            compose.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        compose.onNodeWithTag("game-day-card-NFL-1", useUnmergedTree = true).performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeBy(500)
        assertNotEquals(ScoresState.YOURS, state.scores.tab)
        // The new tab places focus on its first row after a short delay (ScoreList's LaunchedEffect); let pending
        // work run as it would on the TV, then press Left from the row the app focused: NFL's first live game.
        repeat(8) {
            compose.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        compose.onNode(isFocused() and hasAnyDescendant(hasText("Raiders")), useUnmergedTree = true)
            .performKeyInput { pressKey(Key.DirectionLeft) }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(ScoresState.YOURS, state.scores.tab)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(500)
        assertFalse(state.scores.open)
        assertEquals(1, requests.count { it == "/api/tv/game" })
        assertEquals(1, requests.count { it == "/api/tv/scores" })
        assertEquals(if (withNotable) 1 else 2, requests.count { it == "/api/tv/notable" })
        // ravine#98: opening the panel loads Courtside's daily note once.
        assertEquals(1, requests.count { it == "/api/tv/notes" })
        assertEquals(setOf("/api/tv/game", "/api/tv/notable", "/api/tv/notes", "/api/tv/scores", "/api/tv/standings"), requests.toSet())
    }

    /** ravine#105: a final card dims the loser; a pregame card names the opponent from our side, then the channel. */
    @Test fun scoresGameDayFinalAndPregame() {
        GameDay.source = object : GameSource {
            override fun schedule(team: Team) = emptyList<Game>()
            override fun refresh(game: Game): Game? = null
        }
        GameDay.tick(context)
        val board = """{"games":[
          {"id":"NBA-8","eventId":"8","feed":"NBA","league":"NBA","date":"2026-11-22T20:00Z","state":"post","status":"Final","favorite":true,
           "teams":[${team("13", "LAL", "Lakers", "#fdb927", "104", "loss")},${team("25", "OKC", "Thunder", "#007ac1", "112", "win")}]},
          {"id":"NFL-9","eventId":"9","feed":"NFL","league":"NFL","date":"2026-11-23T01:20Z","state":"pre","status":"5:20 PM PST","favorite":true,
           "channel":{"name":"US: ESPN 2 HD","number":"206"},"teams":[${team("13", "LV", "Raiders", "#a5acaf", "")},${team("7", "DEN", "Broncos", "#fb4f14", "")}]}
        ]}"""
        val state = scoresState(board = board)
        val original = state.scores.fetcher
        state.scores.fetcher = { path ->
            if (path.startsWith("/api/tv/notable")) "[]" else original(path)
        }
        shoot("scores-game-day-final-pregame", state) { it.scores.show() }
        compose.onNodeWithTag("game-day-card-NBA-8", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("at Broncos", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("at Broncos · 206 · ESPN 2", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun scoresButton() = shoot("scores-button", scoresState())
    @Test fun scoresList() {
        shoot("scores-list", scoresState()) { it.scores.show() }
        val requests = logoRequests.values.toList()
        assertTrue("Scores requests the fixture team logos", requests.isNotEmpty())
        for (request in requests) {
            assertLogoRequest(request, drawnPx = 44)
        }
    }
    @Test fun scoresMoreChannelLabels() {
        val matchup = "Maple Leafs @ Hurricanes"
        val station = "Monumental Sports Network Alternate"
        val board = """{"games":[
            {"id":"NHL-1","league":"NHL","state":"in","status":"2nd","channel":{"name":"$matchup"},
             "teams":[${team("1", "TOR", "Toronto Maple Leafs", "24529b", "1")},${team("2", "CAR", "Carolina Hurricanes", "bb2337", "2")}]},
            {"id":"MLS-2","league":"MLS","state":"in","status":"67'","channel":{"name":"$station","number":"642"},
             "teams":[${team("3", "CLB", "Columbus Crew", "f2cb39", "4")},${team("4", "NE", "New England Revolution", "c63349", "0")}]},
            {"id":"EPL-3","league":"EPL","state":"in","status":"71'","channel":{"name":"Spectrum SportsNet LA","number":"512"},
             "teams":[${team("5", "WOL", "Wolverhampton Wanderers", "e5b53a", "3")},${team("6", "BHA", "Brighton & Hove Albion", "4586cd", "5")}]}
        ]}"""
        val state = scoresState(board = board)
        state.scores.show()
        shoot("scores-more-channels", state) { s ->
            assertTrue("More tab loaded", "More" in s.scores.tabs)
            s.scores.selectTab("More")
        }
        compose.onNodeWithText(matchup, substring = true).assertDoesNotExist()
        for ((label, score) in listOf("642 · $station" to "4", "512 · Spectrum SportsNet LA" to "3")) {
            val channel = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            val rightOfScore = compose.onNodeWithText(score, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.right
            assertTrue("Station and score have a visible gutter", channel.fetchSemanticsNode().boundsInRoot.left - rightOfScore >= 8f)
            val layouts = mutableListOf<TextLayoutResult>()
            channel.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals("Only the long station needs an ellipsis", label == "642 · $station", layouts.single().isLineEllipsized(0))
        }
    }

    @Test fun scoresOffDay() = scoresOffDayPreview()
    @Test fun scoresSeasonOver() = scoresOffDayPreview(quietTeams = 1)
    @Test fun scoresAllOutOfSeason() = scoresOffDayPreview(quietTeams = 3)
    // ravine#98: two team cards with Courtside's Tonight note below them, above the out-of-season line.
    @Test fun scoresTonightNote() = scoresOffDayPreview(quietTeams = 1, notes = tonightNotes())

    // Sample text for the preview only (not a real report).
    private val tonightText = "The Lakers host the Kings at 7:30 after two road games. " +
        "Sacramento comes in on the second night of a back-to-back, so the bench minutes could decide it. " +
        "In the NFL, the Raiders have a short week before Thursday night in Denver."
    private fun tonightNotes() = org.json.JSONObject()
        .put("rundown", org.json.JSONObject().put("text", "Last night the Lakers lost 112–104 in Phoenix."))
        .put("tonight", org.json.JSONObject().put("text", tonightText).put("until", System.currentTimeMillis() + 6 * 3_600_000L))
        .toString()

    @OptIn(ExperimentalTestApi::class)
    private fun scoresOffDayPreview(quietTeams: Int = 0, notes: String? = null) {
        val scheduleRequests = ConcurrentLinkedQueue<String>()
        val scoreRequests = ConcurrentLinkedQueue<String>()
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        fun start(days: Long) = today.plusDays(days).atTime(19, 0).atZone(zone).toInstant().toEpochMilli()
        val opponents = mapOf("dodgers" to ("Padres" to "SD"), "lakers" to ("Kings" to "SAC"), "raiders" to ("Broncos" to "DEN"))
        GameDay.decorateWithCourtside = false
        GameDay.source = object : GameSource {
            override fun schedule(team: Team): List<Game> {
                scheduleRequests.add(team.key)
                val (name, abbr) = opponents.getValue(team.key)
                val next = Game("next", team, name, abbr, false, start(3), Game.State.PRE, "", null, null, null,
                    teamLogo = "fixture/logo/${team.name.take(2)}-888888.png".takeIf { quietTeams == 0 },
                    opponentLogo = "fixture/logo/$abbr-444444.png".takeIf { quietTeams == 0 })
                if (MyTeams.all.indexOf(team) < quietTeams) return if (team == MyTeams.DODGERS) listOf(next.copy(startMs = start(31))) else emptyList()
                val finals = (1..5).map { next.copy(id = "past-$it", startMs = start(-it.toLong()), state = Game.State.FINAL,
                    ourScore = if (it % 2 == 1) 24 else 20, theirScore = 21) }
                return finals + (0..3).map { next.copy(id = "future-$it", startMs = start(3L + it * 7)) }
            }
            override fun refresh(game: Game): Game? {
                scheduleRequests.add("refresh")
                return null
            }
        }
        GameDay.tick(context)
        val state = scoresState(board = """{"games":[]}""", standings = mapOf("NFL" to nflConference, "NBA" to nbaConference))

        val name = when {
            notes != null -> "scores-tonight-note"
            quietTeams == 0 -> "scores-off-day"
            quietTeams == 1 -> "scores-season-over"
            else -> "scores-all-out-of-season"
        }
        shoot(name, state) {
            it.scores.fetcher = { path ->
                scoreRequests.add(path)
                when {
                    path.startsWith("/api/tv/scores") -> """{"games":[]}"""
                    path.contains("league=NFL") -> nflConference
                    path.contains("league=NBA") -> nbaConference
                    path.contains("league=MLB") -> """{"standings":{"groups":[]}}"""
                    path.startsWith("/api/tv/notes") -> notes
                    else -> notableJson
                }
            }
            it.scores.show()
        }
        if (quietTeams == 0) {
            compose.onNodeWithText("6-5 · 7th in AFC", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("10-5 · 4th in West", useUnmergedTree = true).assertIsDisplayed()
        }
        for (team in MyTeams.all.take(quietTeams)) {
            val label = if (team == MyTeams.DODGERS) "Dodgers · Opening Day" else "${team.name} · Season over"
            compose.onNodeWithText(label, substring = true, useUnmergedTree = true).assertIsDisplayed()
        }
        val cards = MyTeams.all.drop(quietTeams)
        for ((index, team) in cards.withIndex()) {
            val card = compose.onNodeWithTag("team-card-${team.key}", useUnmergedTree = true)
            card.assertIsFocused()
            val (opponent, abbr) = opponents.getValue(team.key)
            compose.onNodeWithText("Next  ·  at $opponent", substring = true, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("W 24–21 at $opponent", substring = true, useUnmergedTree = true).assertIsDisplayed()
            if (quietTeams == 0) {
                val request = requireNotNull(logoRequests["fixture/logo/$abbr-444444.png"])
                assertTrue(request.networkCachePolicy.readEnabled)
            } else if (team == MyTeams.LAKERS) compose.onNodeWithText(abbr, useUnmergedTree = true).assertIsDisplayed()
            val following = listOf(10L, 17L, 24L).joinToString(" · ") {
                today.plusDays(it).format(java.time.format.DateTimeFormatter.ofPattern("MMM d")) + " at $abbr"
            }
            compose.onNodeWithText(following, useUnmergedTree = true).assertIsDisplayed()
            if (index < cards.lastIndex) {
                card.performKeyInput { pressKey(Key.DirectionDown) }
                compose.mainClock.advanceTimeBy(160)
            }
        }
        if (cards.size > 1) {
            compose.onNode(isFocused(), useUnmergedTree = true).performKeyInput { pressKey(Key.DirectionUp) }
            compose.mainClock.advanceTimeBy(160)
            compose.onNodeWithTag("team-card-${cards[cards.lastIndex - 1].key}", useUnmergedTree = true).assertIsFocused()
        }
        compose.onNodeWithText("Result unavailable", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("No games today.", useUnmergedTree = true).assertDoesNotExist()
        if (notes != null) {
            compose.onNodeWithText("Tonight", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("AI-generated", substring = true, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText(tonightText, useUnmergedTree = true).assertIsDisplayed()
        } else {
            compose.onNodeWithText("AI-generated", substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
        assertEquals(MyTeams.all.map { it.key }, scheduleRequests.toList())
        assertEquals(if (quietTeams == 3) emptySet<String>() else cards.map { it.league.label }.toSet(),
            scoreRequests.filter { it.startsWith("/api/tv/standings") }.map { it.substringAfter("league=") }.toSet())
        compose.onNode(isFocused(), useUnmergedTree = true).performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(state.scores.tabs[1], state.scores.tab)
        compose.mainClock.advanceTimeBy(400)
        compose.onNode(isFocused(), useUnmergedTree = true).performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals(ScoresState.YOURS, state.scores.tab)
        compose.mainClock.advanceTimeBy(400)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(150)
        assertFalse(state.scores.open)
    }

    @Test fun scoresNfl() = shoot("scores-nfl", scoresState()) { it.scores.show(); it.scores.selectTab("NFL") }
    @Test fun scoresNba() = shoot("scores-nba", scoresState()) { it.scores.show(); it.scores.selectTab("NBA") }
    @Test fun scoresNotable() = shoot("scores-notable", scoresState()) { it.scores.show(); it.scores.selectTab("Notable") }
    @Test fun scoresStandings() = shoot("scores-standings", scoresState()) { it.scores.show(); it.scores.selectTab("Standings") }
    @Test fun scoresStandingsNfl() {
        shoot("scores-standings-nfl", scoresState(standings = mapOf("NFL" to nflConference))) {
            it.scores.show(); it.scores.selectTab("Standings")
        }
        assertLogoRequest(logoRequests.getValue(afcLogo), drawnPx = 14)
        assertLogoRequest(logoRequests.getValue("https://preview/logo/BUF-498DDE.png"), drawnPx = 32)
    }

    @Test fun scoresStandingsApTop25() {
        val poll = javaClass.getResourceAsStream("/courtside/tv-ap-top-25.json")!!.bufferedReader().use { it.readText() }
        shoot("scores-standings-ap-top-25", scoresState(standings = mapOf("NCAAF" to poll))) {
            it.scores.show(); it.scores.selectTab("Standings")
        }
        for (label in listOf("College Football", "AP Top 25", "Ohio State")) {
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onAllNodes(hasText("▲"), useUnmergedTree = true)[0].assertIsDisplayed()
        compose.onAllNodes(hasText("▼"), useUnmergedTree = true)[0].assertIsDisplayed()
    }

    @Test fun scoresStandingsNba() {
        shoot("scores-standings-nba", scoresState(standings = mapOf("NBA" to nbaConference))) {
            it.scores.show(); it.scores.selectTab("Standings")
        }
        assertLogoRequest(logoRequests.getValue("https://preview/logo/OKC-55ADDD.png"), drawnPx = 32)
    }

    private fun assertLogoRequest(request: ImageRequest, drawnPx: Int) {
        assertEquals(Precision.EXACT, request.precision)
        assertEquals(Size(drawnPx * 2, drawnPx * 2), runBlocking { request.sizeResolver.size() })
        assertEquals(drawnPx.toString(), request.parameters.memoryCacheKey("score_logo_size"))
    }
    @Test fun scoresGame() {
        shoot("scores-game", scoresState()) { s ->
            s.scores.show()
            s.scores.openGame(dev.veil.launcher.data.CourtsideScores.parseScores(scoresJson).first())
        }
        // gameJson's headline is blank: nothing is drawn for it.
        compose.onNodeWithTag("game-headline", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun scoresGameHeadline() {
        val headline = "Caleb Williams leads a fourth-quarter comeback as the Bears beat the Packers on a field goal with " +
            "four seconds left, sealing the series and the division lead for the first time since the 2018 season"
        val detail = """{"teamIds":["3","9"],"headline":"$headline",
          "compare":[{"label":"Total Yards","values":["318","296"],"bars":[100,93],"winner":"away"}],
          "performers":[{"teamId":"3","label":"Passing","athlete":"C. Williams","line":"245 YDS, 2 TD"},
                        {"teamId":"9","label":"Passing","athlete":"J. Love","line":"225 YDS, 2 TD"}]}"""
        shoot("scores-game-headline", scoresState(detail)) { state ->
            state.scores.show()
            state.scores.openGame(dev.veil.launcher.data.CourtsideScores.parseScores(scoresJson).first { it.final })
        }
        val line = compose.onNodeWithTag("game-headline", useUnmergedTree = true).assertIsDisplayed()
        val header = compose.onAllNodesWithText("Packers", useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        val node = line.fetchSemanticsNode()
        val glance = compose.onNodeWithText("At a glance", useUnmergedTree = true).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        assertTrue(header.bottom <= node.boundsInRoot.top && node.boundsInRoot.bottom <= glance.top)
        // Two lines at most: the long fixture ends with an ellipsis instead of growing.
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(2, layouts.single().lineCount)
        assertTrue(layouts.single().hasVisualOverflow)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun scoresHighlights() {
        val detail = """{"teamIds":["3","9"],"highlights":[
          {"title":"Bears at Packers · full game recap","videoId":"fixture0001"},
          {"title":"Fourth-quarter comeback","videoId":"fixture0002"},
          {"title":"Game-winning drive","videoId":"fixture0003"}],
          "compare":[{"label":"Total Yards","values":["318","296"],"bars":[100,93],"winner":"away"}],
          "performers":[{"teamId":"3","label":"Passing","athlete":"C. Williams","line":"245 YDS, 2 TD"},
                        {"teamId":"9","label":"Passing","athlete":"J. Love","line":"225 YDS, 2 TD"}]}"""
        shoot("scores-highlights", scoresState(detail)) { state ->
            state.scores.show()
            state.scores.openGame(dev.veil.launcher.data.CourtsideScores.parseScores(scoresJson).first { it.final })
        }
        val sections = listOf("At a glance", "Top performers", "Highlights").map { title ->
            compose.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(sections.zipWithNext().all { (above, below) -> above < below })
        fun action(label: String) = compose.onNode(
            hasClickAction() and hasAnyDescendant(hasText(label, substring = true)),
            useUnmergedTree = true,
        )
        compose.onNodeWithText("Watch in", substring = true, useUnmergedTree = true).assertDoesNotExist()
        val stats = compose.onNodeWithTag("score-stats", useUnmergedTree = true)
        stats.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        action("Bears at Packers").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        action("Fourth-quarter comeback").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        action("Game-winning drive").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        stats.assertIsFocused()
    }

    @Test fun scoresHighlightsIntent() {
        val id = CourtsideScores.parseDetail(
            """{"highlights":[{"title":"Fixture recap","videoId":"fixture0001"}]}""",
        ).highlights.single().videoId
        val smartTube = "org.smarttube.stable"
        val packages = org.robolectric.Shadows.shadowOf(context.packageManager)
        packages.installPackage(PackageInfo().apply { packageName = smartTube })
        val attempts = mutableListOf<Intent>()
        var rejectSmartTube = false
        val recording = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                attempts.add(Intent(intent))
                if (rejectSmartTube && intent.`package` != null) throw ActivityNotFoundException()
            }
        }
        assertTrue(YouTubeShows.openVideo(recording, id))
        val preferred = attempts.single()
        assertEquals(Intent.ACTION_VIEW, preferred.action)
        assertEquals(smartTube, preferred.`package`)
        assertEquals("https", preferred.data?.scheme)
        assertEquals("www.youtube.com", preferred.data?.host)
        assertEquals("/watch", preferred.data?.path)
        assertEquals(id, preferred.data?.getQueryParameter("v"))
        assertTrue(preferred.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(!YouTubeShows.opened(recording, id))

        attempts.clear()
        rejectSmartTube = true
        assertTrue(YouTubeShows.openVideo(recording, id))
        assertEquals(listOf(smartTube, null), attempts.map { it.`package` })
        assertEquals(preferred.data, attempts.last().data)

        attempts.clear()
        packages.deletePackage(smartTube)
        assertTrue(YouTubeShows.openVideo(recording, id))
        assertNull(attempts.single().`package`)
    }

    // ---- Music on Home (D51) ----

    private fun musicState(kind: String?, style: String = "poster"): LauncherState {
        // Seed the artist-picture cache (previews are offline): wide fan art, a square photo, or nothing.
        val pick = when (kind) {
            "wide" -> """{"kind":"wide","urls":["https://preview/wall.jpg"],"at":${System.currentTimeMillis()}}"""
            "square" -> """{"kind":"square","url":"https://preview/lakers.jpg","at":${System.currentTimeMillis()}}"""
            else -> """{"kind":"none","at":${System.currentTimeMillis()}}"""
        }
        context.getSharedPreferences("ravine_artist_art", Context.MODE_PRIVATE).edit()
            .putString(dev.veil.launcher.data.ArtistArt.norm("The Lowland Choir"), pick).commit()
        context.getSharedPreferences("veil", Context.MODE_PRIVATE).edit().putString("music_wallpaper", style).commit()
        val s = newState()
        s.items = emptyList()
        val cover = Bitmap.createScaledBitmap(photo("la.jpg"), 640, 640, true).asImageBitmap()
        s.nowPlaying.track = dev.veil.launcher.data.NowPlaying.Track(
            pkg = "com.spotify.tv.android", title = "Cedar Hollow", artist = "The Lowland Choir", album = "Rivers Under Glass",
            art = cover, artLarge = cover, playing = false, durationMs = 243_000, positionMs = 92_000, positionAt = 0,
        )
        return s
    }

    @Test fun musicPosterWide() = shoot("music-poster-wide", musicState("wide"))
    @Test fun musicPosterSquare() = shoot("music-poster-square", musicState("square"))
    @Test fun musicPosterField() = shoot("music-poster-field", musicState(null))
    @Test fun musicSleeve() = shoot("music-sleeve", musicState(null, "sleeve"))

    /** Score alert chips (D52) drawn over a "video" frame, as they appear over TiviMate. */
    @Test fun alertChips() {
        val frame = photo("la.jpg").copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(frame)
        val alerts = listOf(
            dev.veil.launcher.alerts.ScoreAlerts.Alert("a", "1", true, "TOUCHDOWN · RAIDERS", "Raiders 24 · Broncos 20", 0xFFA5ACAF, "https://preview/logo/LV-a5acaf.png"),
            dev.veil.launcher.alerts.ScoreAlerts.Alert("b", "2", true, "FINAL · LAKERS WIN", "Lakers 118 · Celtics 112", 0xFFFDB927, "https://preview/logo/LAL-fdb927.png"),
            dev.veil.launcher.alerts.ScoreAlerts.Alert("c", "3", false, "UPSET · NFL", "Jets 20 · Bills 17", 0xFF125740, null),
        )
        var y = 52f
        alerts.forEach { a ->
            val v = dev.veil.launcher.alerts.AlertOverlay.chip(context, a)
            v.measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED)
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            canvas.save(); canvas.translate(frame.width - v.measuredWidth - 64f, y); v.draw(canvas); canvas.restore()
            y += v.measuredHeight + 40f
        }
        outDir.mkdirs()
        File(outDir, "alert-chips.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun gameTonight() { gameDay(dev.veil.launcher.data.Game.State.PRE); shoot("game-tonight", newState()) }

    @Test fun gameLive() {
        gameDay(dev.veil.launcher.data.Game.State.LIVE, 54, 50, "4:12 - 3rd")
        shoot("game-live", newState())
    }

    @Test fun gameLiveAmbient() {
        gameDay(dev.veil.launcher.data.Game.State.LIVE, 54, 50, "4:12 - 3rd")
        shoot("game-live-ambient", newState()) { it.startAmbient() }
    }

    @Test fun gameMenu() { gameDay(dev.veil.launcher.data.Game.State.PRE); shoot("game-menu", newState()) { it.veilMenuOpen = true } }

    private companion object {
        val APPS = listOf(
            Triple("ar.tvplayer.tv", "TiviMate", 0xFF1E88E5.toInt()),
            Triple("com.nuvio.tv", "Nuvio", 0xFF4B2FC9.toInt()),
            Triple("com.teamsmart.videomanager.tv", "SmartTube", 0xFFE53935.toInt()),
            Triple("au.com.shiftyjelly.pocketcasts", "Pocket Casts", 0xFFF43E37.toInt()),
            Triple("com.spotify.tv.android", "Spotify", 0xFF1DB954.toInt()),
        )
    }
}
