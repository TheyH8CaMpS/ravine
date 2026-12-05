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
import android.os.Looper
import android.util.Xml
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.veil.launcher.LauncherState
import dev.veil.launcher.data.AppEntry
import dev.veil.launcher.data.AppFilter
import dev.veil.launcher.data.AppIcons
import dev.veil.launcher.data.DockMarkStyle
import dev.veil.launcher.data.Http
import dev.veil.launcher.data.IconPacks
import dev.veil.launcher.data.PackArtwork
import dev.veil.launcher.ui.DrawerScreen
import dev.veil.launcher.ui.AppMark
import dev.veil.launcher.ui.Veil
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

    @Test fun dockFitsTransparentPackArtAndKeepsTheUnmappedMark() {
        val ink = 0xff138fd2.toInt()
        val bitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 10f, 80f, 30f, Paint().apply { color = ink })
        var loads = 0
        val pack = PackArtwork(mapping()) { name ->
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
        assertEquals(2 * image.height, image.width)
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
            assertEquals("$tag reaches the left edge", if (tag == "Bone") Veil.Text.toArgb() else ink,
                result.getPixel(1, result.height / 2))
        }
        val before = mark("fallback")
        assertNotEquals(ground.toArgb(), before.getPixel(before.width / 2, before.height / 2))
        compose.runOnIdle { fallback.value = uncovered }
        compose.runOnIdle { view.draw(Canvas(frame)) }
        assertTrue("unmapped app matches stock", before.sameAs(mark("fallback")))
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
        restored.cycleIconPack()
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
