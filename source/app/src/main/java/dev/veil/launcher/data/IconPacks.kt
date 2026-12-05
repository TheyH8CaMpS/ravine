package dev.veil.launcher.data

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.Xml
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.roundToInt
import org.xmlpull.v1.XmlPullParser

internal class AppFilter private constructor() {
    private val components = mutableMapOf<String, String>()
    private val packages = mutableMapOf<String, String>()

    fun lookup(pkg: String, activity: String?): String? =
        activity?.let { components[key(pkg, it)] } ?: packages[pkg]

    companion object {
        private val component = Regex("""ComponentInfo\{([^/{}\s]+)/([^/{}\s]+)\}""")
        private val drawableName = Regex("[a-z0-9_]+")
        private fun key(pkg: String, activity: String) =
            pkg + "/" + (if (activity.startsWith('.')) pkg + activity else activity)

        fun parse(xml: XmlPullParser): AppFilter {
            val filter = AppFilter()
            while (xml.eventType != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name == "item") {
                    val match = component.matchEntire(xml.getAttributeValue(null, "component").orEmpty())
                    val name = xml.getAttributeValue(null, "drawable").orEmpty()
                    if (match != null && drawableName.matches(name)) {
                        val (pkg, activity) = match.destructured
                        filter.components.putIfAbsent(key(pkg, activity), name)
                        filter.packages.putIfAbsent(pkg, name)
                    }
                }
                xml.next()
            }
            return filter
        }
    }
}

/** One installed pack version. Only its resources are opened, never its code. */
internal class PackArtwork(private val filter: AppFilter, private val drawable: (String) -> Drawable?) {
    private val icons = mutableMapOf<String, ImageBitmap?>()

    fun applyTo(app: AppEntry): AppEntry {
        val component = app.launch.component
        val name = filter.lookup(component?.packageName ?: app.pkg, component?.className) ?: return app
        if (name !in icons) {
            icons[name] = runCatching {
                drawable(name)?.let { art ->
                    val width = art.intrinsicWidth.takeIf { it > 0 } ?: AppIcons.SIZE
                    val height = art.intrinsicHeight.takeIf { it > 0 } ?: AppIcons.SIZE
                    val scale = AppIcons.SIZE.toDouble() / maxOf(width, height)
                    art.toBitmap(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1),
                    ).asImageBitmap()
                }
            }.getOrNull()
        }
        return icons[name]?.let { app.copy(packIcon = it) } ?: app
    }
}

internal data class IconPack(val pkg: String, val label: String, val updated: Long)

internal class IconPacks {
    private val actions = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")

    fun installed(pm: PackageManager): List<IconPack> {
        val queries = actions.map { Intent(it) } + Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME")
        return queries.flatMap { pm.queryIntentActivities(it, 0) }.map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }.mapNotNull { app ->
                try {
                    IconPack(app.packageName, app.loadLabel(pm).toString(), pm.getPackageInfo(app.packageName, 0).lastUpdateTime)
                } catch (_: PackageManager.NameNotFoundException) {
                    null // Uninstalled between discovery and reading its label/version.
                }
            }.sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
    }

    private var cachedPack: IconPack? = null
    private var cachedConfiguration: Configuration? = null
    private var artwork: PackArtwork? = null

    @Synchronized
    fun apply(pm: PackageManager, pack: IconPack?, apps: List<AppEntry>): List<AppEntry> {
        if (pack == null) {
            cachedPack = null
            artwork = null
            return apps
        }
        val res = try {
            pm.getResourcesForApplication(pack.pkg)
        } catch (_: PackageManager.NameNotFoundException) {
            return apps
        }
        if (pack != cachedPack || res.configuration != cachedConfiguration) {
            artwork = runCatching { open(res, pack.pkg) }.getOrNull()
            cachedPack = pack
            cachedConfiguration = Configuration(res.configuration)
        }
        return artwork?.let { apps.map(it::applyTo) } ?: apps
    }

    private fun open(res: Resources, pkg: String): PackArtwork {
        val id = res.getIdentifier("appfilter", "xml", pkg)
        val filter = if (id != 0) res.getXml(id).use { AppFilter.parse(it) }
        else res.assets.open("appfilter.xml").use { input ->
            AppFilter.parse(Xml.newPullParser().apply { setInput(input, null) })
        }
        return PackArtwork(filter) { name ->
            res.getIdentifier(name, "drawable", pkg).takeIf { it != 0 }?.let { res.getDrawable(it, null) }
        }
    }
}
