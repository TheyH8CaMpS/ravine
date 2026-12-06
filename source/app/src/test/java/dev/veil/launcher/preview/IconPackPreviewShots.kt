package dev.veil.launcher.preview

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Looper
import android.util.Xml
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import dev.veil.launcher.AppSheet
import dev.veil.launcher.LauncherState
import dev.veil.launcher.Screen
import dev.veil.launcher.data.AppEntry
import dev.veil.launcher.data.AppFilter
import dev.veil.launcher.data.AppIcons
import dev.veil.launcher.data.DockMarkStyle
import dev.veil.launcher.data.Http
import dev.veil.launcher.data.IconPacks
import dev.veil.launcher.data.PackArtwork
import dev.veil.launcher.data.PackIconChoices
import dev.veil.launcher.data.drawableCatalog
import dev.veil.launcher.data.trimPackIcon
import dev.veil.launcher.ui.AppMark
import dev.veil.launcher.ui.AppPill
import dev.veil.launcher.ui.DrawerScreen
import dev.veil.launcher.ui.PackIconChooser
import dev.veil.launcher.ui.Veil
import dev.veil.launcher.ui.VeilApp
import dev.veil.launcher.ui.VeilTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconPackPreviewShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context get() = compose.activity

    @Before fun offline() { Http.offline = true }

    private fun mapping() = requireNotNull(javaClass.getResourceAsStream("/iconpack/appfilter.xml")).use {
        AppFilter.parse(Xml.newPullParser().apply { setInput(it, null) })
    }

    private fun syntheticPack(
        names: List<String> = mapping().drawables,
        catalog: () -> List<String> = { emptyList() },
        filter: AppFilter = mapping(),
        load: (String) -> Drawable?,
    ): PackArtwork {
        val ids = names.mapIndexed { index, name -> name to index + 1 }.toMap()
        return PackArtwork(filter, catalog, { ids[it] ?: 0 }) { id -> load(names[id - 1]) }
    }

    @Test fun exactComponentWinsOverPackageFallbackAndMalformedItemsAreSkipped() {
        val map = mapping()
        assertEquals("wide_mark", map.lookup("fixture.player", ".TV"))
        assertEquals("wide_mark", map.lookup("fixture.player", "fixture.player.TV"))
        assertEquals("phone_mark", map.lookup("fixture.player", "fixture.player.Phone"))
        assertEquals("phone_mark", map.lookup("fixture.player", "fixture.player.Other"))
        assertEquals("phone_mark", map.lookup("fixture.player", null))
        assertEquals("_2player", map.lookup("fixture.numeric", ".TV"))
        for (pkg in listOf("blank", "broken", "empty", "extra", "invalid", "calendar", "absent")) {
            assertNull(pkg, map.lookup("fixture.$pkg", ".TV"))
        }
    }

    @Test fun trimsPackCanvasBeforeSizingAndCaching() {
        val source = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        Canvas(source).drawRect(100f, 75f, 220f, 105f, Paint().apply { color = 0xff138fd2.toInt() })
        val pack = syntheticPack { BitmapDrawable(context.resources, source) }
        val entry = AppEntry("fixture.player", "Player", null, null, Intent())
        val trimmed = requireNotNull(pack.applyTo(entry).packIcon)
        assertTrue("trimmed width was ${trimmed.width}", trimmed.width in 120..124)
        assertTrue("trimmed height was ${trimmed.height}", trimmed.height in 30..34)
        assertSame(trimmed, pack.applyTo(entry).packIcon)
        val unmapped = entry.copy(pkg = "fixture.unmapped")
        val manual = pack.applyTo(unmapped, "phone_mark")
        assertSame(trimmed, manual.widePackLogo)
        assertSame(trimmed, pack.icon("phone_mark"))
    }

    @Test fun faintEdgePixelsSurviveAndEmptyArtFallsBackToStock() {
        val bitmap = Bitmap.createBitmap(19, 7, Bitmap.Config.ARGB_8888)
        assertNull(trimPackIcon(BitmapDrawable(context.resources, bitmap)))
        bitmap.setPixel(18, 6, 0x01000000)
        val trimmed = requireNotNull(trimPackIcon(BitmapDrawable(context.resources, bitmap))).asAndroidBitmap()
        assertEquals(2, trimmed.width)
        assertEquals(2, trimmed.height)
        assertEquals(1, trimmed.getPixel(1, 1) ushr 24)
    }

    @Test fun dockFitsTransparentPackArtAndKeepsTheUnmappedMark() {
        val ink = 0xff138fd2.toInt()
        val bitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 10f, 80f, 30f, Paint().apply { color = ink })
        var loads = 0
        val pack = syntheticPack { name ->
            loads++
            if (name == "wide_mark") BitmapDrawable(context.resources, bitmap) else null
        }
        fun app(pkg: String, activity: String) = AppEntry(pkg, pkg, null,
            AppIcons.load(ColorDrawable(0xff784154.toInt())), Intent().setComponent(ComponentName(pkg, activity)))
        val stock = app("fixture.player", "fixture.player.TV")
        val mapped = pack.applyTo(stock)
        val uncovered = app("fixture.other", "fixture.other.TV")
        val missingDrawable = app("fixture.player", "fixture.player.Phone")
        assertSame(mapped.packIcon, pack.applyTo(stock).packIcon)
        assertSame(uncovered, pack.applyTo(uncovered))
        assertSame(missingDrawable, pack.applyTo(missingDrawable))
        assertSame(missingDrawable, pack.applyTo(missingDrawable))
        assertEquals(2, loads)
        val image = requireNotNull(mapped.packIcon).asAndroidBitmap()
        assertEquals(80, image.width)
        assertEquals(22, image.height)
        assertEquals(0, image.getPixel(0, 0))

        val ground = Color(0xff231923)
        val fallback = mutableStateOf(pack.applyTo(uncovered))
        compose.setContent {
            Row(Modifier.background(ground)) {
                for (style in DockMarkStyle.entries) {
                    AppMark(mapped, style, false, Modifier.size(42.dp).testTag(style.name), mutePlate = true)
                }
                AppMark(mapped, DockMarkStyle.Bone, true, Modifier.size(42.dp).testTag("focused"), mutePlate = true)
                AppMark(fallback.value, DockMarkStyle.Plates, false, Modifier.size(42.dp).testTag("fallback"), mutePlate = true)
            }
        }
        compose.waitForIdle()
        val view = context.findViewById<android.view.View>(android.R.id.content)
        val frame = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(frame)) }
        fun mark(tag: String): Bitmap {
            val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            return Bitmap.createBitmap(frame, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt())
        }
        for (tag in listOf("Plates", "Cutout", "Bone", "focused")) {
            val result = mark(tag)
            assertEquals("$tag above mark", ground.toArgb(), result.getPixel(result.width / 2, result.height / 3))
            assertEquals("$tag keeps small artwork at native size", ground.toArgb(), result.getPixel(0, result.height / 2))
            assertEquals("$tag retains ink", if (tag == "Bone") Veil.Text.toArgb() else ink,
                result.getPixel(3, result.height / 2))
        }
        val before = mark("fallback")
        assertNotEquals(ground.toArgb(), before.getPixel(before.width / 2, before.height / 2))
        compose.runOnIdle { fallback.value = uncovered }
        compose.runOnIdle { view.draw(Canvas(frame)) }
        assertTrue("unmapped app matches stock", before.sameAs(mark("fallback")))
    }

    @Test fun dockSlotTracksLogoWidthUpToTheCapAndNativePixelSize() {
        fun entry(label: String, width: Int, height: Int): AppEntry {
            val mark = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
            return AppEntry(label, label, null, null, Intent(), mark)
        }
        val entries = listOf(entry("square", 160, 160), entry("wide", 500, 100), entry("small", 100, 40))
        compose.setContent {
            Row {
                entries.forEach {
                    AppPill(it, DockMarkStyle.Plates, {}, null, Modifier.testTag(it.label))
                }
            }
        }
        fun slot(label: String) = compose.onNodeWithTag(label).fetchSemanticsNode().size.width
        val density = context.resources.displayMetrics.density
        val sidePadding = slot("square") - 33 * density
        assertEquals(sidePadding + 33 * 2.6f * density, slot("wide").toFloat(), 1f)
        assertEquals(sidePadding + 100, slot("small").toFloat(), 1f)
    }

    @Test fun drawerReplacesOnlyMappedBanners() {
        val stock = AppIcons.load(ColorDrawable(0xff953a42.toInt()))
        val image = requireNotNull(stock.image(DockMarkStyle.Plates, false))
        val mapped = AppEntry("fixture.player", "Player", image, stock, Intent(), packIcon = image)
        val other = mapped.copy(pkg = "fixture.other", label = "Other", packIcon = null)
        val state = LauncherState(context, CoroutineScope(SupervisorJob() + Dispatchers.Main))
        state.apps = listOf(mapped, other)
        compose.setContent { DrawerScreen(state) }
        compose.onNodeWithText("Player").assertExists()
        compose.onNodeWithContentDescription("Player").assertDoesNotExist()
        compose.onNodeWithContentDescription("Other").assertExists()
        compose.runOnIdle { state.apps = listOf(mapped.copy(packIcon = null), other) }
        compose.onNodeWithContentDescription("Player").assertExists()
    }

    @Test fun manualChoiceSurvivesRestartAndFallsBackWhenMissingOrCleared() {
        val app = AppEntry("fixture.player", "Player", null, null, Intent())
        val prefs = context.getSharedPreferences("veil", Context.MODE_PRIVATE)
        val pack = "fixture.icons"
        fun artwork(manualExists: Boolean) = syntheticPack(listOf("phone_mark", "chosen")) { name ->
            when {
                name == "phone_mark" -> ColorDrawable(android.graphics.Color.BLUE)
                name == "chosen" && manualExists -> ColorDrawable(android.graphics.Color.GREEN)
                else -> null
            }
        }
        PackIconChoices(prefs).set(pack, app.pkg, "chosen")
        val restored = PackIconChoices(prefs)
        val saved = restored.get(pack, app.pkg)
        assertEquals("chosen", saved)
        assertNull(restored.get("fixture.otherpack", app.pkg))
        assertNull(restored.get(pack, "fixture.otherapp"))
        val original = artwork(true)
        val chosen = requireNotNull(original.icon("chosen"))
        assertSame(chosen, original.applyTo(app, saved).packIcon)
        assertSame(chosen, original.applyTo(app.copy(pkg = "fixture.unmapped"), saved).packIcon)
        val updated = artwork(false)
        assertSame(updated.icon("phone_mark"), updated.applyTo(app, saved).packIcon)
        val unmapped = app.copy(pkg = "fixture.unmapped")
        assertSame(unmapped, updated.applyTo(unmapped, saved))
        restored.set(pack, app.pkg, null)
        assertSame(original.icon("phone_mark"), original.applyTo(app, PackIconChoices(prefs).get(pack, app.pkg)).packIcon)
    }

    @Test fun catalogsKeepPackOrderAndSkipDuplicatesAndInvalidNames() {
        val xml = """<resources><category title="Marks"/><item drawable="moon"/><item drawable="star"/>
            <item drawable="moon"/><item drawable="../invalid"/><item/></resources>"""
        assertEquals(listOf("moon", "star"), drawableCatalog(Xml.newPullParser().apply { setInput(xml.reader()) }))
        assertEquals(listOf("phone_mark", "wide_mark", "_2player", "bad"), mapping().drawables)
    }

    private val nuvio = AppEntry("com.nuvio.tv", "Nuvio TV", null, null, Intent())
    private val realNames = listOf("phone_mark", "wide_mark", "nuvio_tv", "nuvio", "catalog_only", "nuvio_alternate")

    private fun templatePack(): PackArtwork {
        val xml = """<resources><item drawable="an_icon"/><item drawable="another_icon"/>
            <item drawable="catalog_only"/><item drawable="wide_mark"/><item drawable="nuvio_alternate"/></resources>"""
        return syntheticPack(realNames, { drawableCatalog(Xml.newPullParser().apply { setInput(xml.reader()) }) }) {
            ColorDrawable(android.graphics.Color.BLUE)
        }
    }

    @Test fun unmappedAppsUseResolvedLabelOrPackageGuessesAutomatically() {
        val pack = templatePack()
        val guessed = requireNotNull(pack.icon("nuvio_tv"))
        assertSame(guessed, pack.applyTo(nuvio.copy(pkg = "example.unlisted")).packIcon)
        assertSame(guessed, pack.applyTo(nuvio.copy(label = "Unlisted")).packIcon)
        assertSame(pack.icon("phone_mark"), pack.applyTo(nuvio.copy(pkg = "fixture.player")).packIcon)
        val choices = PackIconChoices(context.getSharedPreferences("veil", Context.MODE_PRIVATE))
        choices.set("fixture.icons", nuvio.pkg, "wide_mark")
        assertSame(pack.icon("wide_mark"), pack.applyTo(nuvio, choices.get("fixture.icons", nuvio.pkg)).packIcon)
        choices.set("fixture.icons", nuvio.pkg, null)
        assertSame(guessed, pack.applyTo(nuvio, choices.get("fixture.icons", nuvio.pkg)).packIcon)
    }

    @Test fun chooserOmitsUnresolvedTemplateAndAppfilterNames() {
        val names = templatePack().namesFor(nuvio)
        assertTrue("keeps valid catalog entries", "catalog_only" in names)
        assertTrue("every displayed name resolves", names.all { it in realNames })
    }

    @Test fun chooserCombinesAppfilterCatalogAndUnlistedGuessesInOrder() {
        val names = templatePack().namesFor(nuvio)
        assertEquals(listOf("nuvio_tv", "nuvio", "nuvio_alternate", "phone_mark", "wide_mark", "catalog_only"), names)
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun chooserLoadsVisibleIconsAndAcceptsTheRemote() {
        val app = AppEntry("fixture.player", "Nuvio TV", null, null, Intent())
        val names = listOf("orbit", "beacon", "meadow", "nuvio", "nuvio_tv", "sunrise", "prism", "mint",
            "ember", "cobalt", "dune", "tide", "pulse", "glow", "harbor", "coral", "ripple", "mist") +
            (1..810).map { "mark_$it" }
        val resources = context.resources
        val loads = AtomicInteger()
        // Like a Blueprint pack: only appfilter lists the bulk of the artwork. The app's
        // two matching resources are present in the pack but absent from both indexes.
        val mapped = names - setOf("nuvio", "nuvio_tv")
        val xml = mapped.joinToString("", "<resources>", "</resources>") { name ->
            """<item component="ComponentInfo{fixture.$name/.Main}" drawable="$name"/>"""
        }
        val filter = AppFilter.parse(Xml.newPullParser().apply { setInput(xml.reader()) })
        val art = syntheticPack(names, { listOf("an_icon", "another_icon") }, filter) { name ->
            loads.incrementAndGet()
            // Generate distinct geometric thumbnails for the preview.
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val hash = name.hashCode().ushr(1)
            paint.color = android.graphics.Color.HSVToColor(floatArrayOf((hash % 360).toFloat(), 0.55f, 0.78f))
            canvas.drawRoundRect(4f, 4f, 60f, 60f, 14f, 14f, paint)
            paint.color = android.graphics.Color.WHITE
            when (hash % 3) {
                0 -> canvas.drawCircle(32f, 32f, 12f, paint)
                1 -> {
                    canvas.rotate(45f, 32f, 32f)
                    canvas.drawRoundRect(22f, 22f, 42f, 42f, 3f, 3f, paint)
                }
                else -> {
                    canvas.drawRoundRect(20f, 22f, 28f, 42f, 4f, 4f, paint)
                    canvas.drawRoundRect(36f, 22f, 44f, 42f, 4f, 4f, paint)
                }
            }
            BitmapDrawable(resources, bitmap)
        }
        assertEquals(listOf("nuvio_tv", "nuvio") + mapped, art.namesFor(app))
        assertEquals("catalog resolution does not decode artwork", 0, loads.get())
        var picked: String? = null
        compose.setContent { VeilTheme { PackIconChooser(app, art, { picked = it }, {}) } }
        compose.waitUntil(5000) { loads.get() >= 24 }
        compose.waitForIdle()
        assertNotNull("first thumbnail decoded", art.icon("nuvio_tv"))
        val first = compose.onNodeWithText("nuvio tv").assertIsFocused()
        val dialog = WindowInspector.getGlobalWindowViews().last()
        val frame = Bitmap.createBitmap(dialog.width, dialog.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { dialog.draw(Canvas(frame)) }
        val output = File(System.getProperty("ravine.previewDir"), "pack-icon-chooser.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }

        first.performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("nuvio").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals("nuvio", picked)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(names.lastIndex)
        compose.onNodeWithText("mark 810").assertExists()
        assertTrue("only visible pages decoded", loads.get() < names.size / 4)
    }

    private fun waitForRefresh(condition: () -> Boolean) = compose.waitUntil(5000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    @Test fun discoversPacksOnceAndResetsSavedChoiceOnRemoval() {
        val pkg = "fixture.icons"
        val label = "Fixture icons"
        val info = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
        val activity = ActivityInfo().apply { packageName = pkg; name = "$pkg.Theme"; applicationInfo = info }
        val pm = context.packageManager
        val packages = shadowOf(pm)
        packages.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = info; activities = arrayOf(activity) })
        val actions = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME").map { Intent(it) }
        for (action in actions) packages.addResolveInfoForIntent(action, ResolveInfo().apply { activityInfo = activity })
        assertEquals(listOf(pkg to label), IconPacks().installed(pm).map { it.pkg to it.label })
        val prefs = context.getSharedPreferences("veil", Context.MODE_PRIVATE)
        fun state() = LauncherState(context, CoroutineScope(SupervisorJob() + Dispatchers.Main))
        val first = state()
        assertEquals("None", first.iconPackLabel)
        // Seed the saved choice, then restore it exactly as a new Home activity would.
        prefs.edit().putString("icon_pack", pkg).apply()
        val restored = state()
        restored.refreshApps()
        waitForRefresh { restored.iconPackLabel == label }
        restored.screen = Screen.DRAWER
        val app = AppEntry("fixture.player", "Player", null, AppIcons.load(ColorDrawable()), Intent())
        restored.sheet = AppSheet(app, fromHome = false)
        compose.setContent { VeilApp(restored) }
        compose.onNodeWithText("Choose icon").assertExists().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(pkg, restored.sheet?.choosingPack) }
        compose.onNodeWithText("Choose icon for Player").assertExists()
        compose.runOnIdle {
            restored.setIconChoice(requireNotNull(restored.selectedPack), app, "chosen")
            restored.sheet = AppSheet(app, fromHome = true)
        }
        compose.onNodeWithText("Choose icon").assertExists()
        compose.onNodeWithText("Use default icon").performSemanticsAction(SemanticsActions.OnClick)
        assertNull(restored.iconChoice(requireNotNull(restored.selectedPack), app))
        compose.runOnIdle {
            restored.sheet = AppSheet(app, fromHome = false)
            restored.cycleIconPack()
        }
        compose.onNodeWithText("Choose icon").assertDoesNotExist()
        assertEquals("None", restored.iconPackLabel)
        restored.cycleIconPack()
        assertEquals(pkg, prefs.getString("icon_pack", null))
        for (action in actions) packages.setResolveInfosForIntent(action, emptyList())
        packages.deletePackage(pkg)
        restored.refreshApps()
        waitForRefresh { !prefs.contains("icon_pack") }
        assertEquals("None", restored.iconPackLabel)
    }
}
