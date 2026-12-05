package dev.veil.launcher.data

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.TypedValue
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
            icons[name] = runCatching { drawable(name)?.let(::trimPackIcon) }.getOrNull()
        }
        return icons[name]?.let { app.copy(packIcon = it) } ?: app
    }
}

// A 1080p drawer tile uses around 200 px for a wide logo. Keep headroom for focus and larger tiles.
private const val MAX_PACK_EDGE = 512

internal fun trimPackIcon(drawable: Drawable): ImageBitmap? {
    val source = if (drawable is BitmapDrawable) {
        val bitmap = drawable.bitmap
        if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        else bitmap
    } else {
        // Rasterize scalable artwork with room for the pack's margins before measuring its ink.
        val w = drawable.intrinsicWidth.coerceAtLeast(1)
        val h = drawable.intrinsicHeight.coerceAtLeast(1)
        val scale = (MAX_PACK_EDGE * 2).toDouble() / maxOf(w, h)
        drawable.toBitmap((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
    }

    var trimmed = source
    if (source.hasAlpha()) {
        var left = source.width
        var top = source.height
        var right = -1
        var bottom = -1
        val row = IntArray(source.width)
        for (y in 0 until source.height) {
            source.getPixels(row, 0, row.size, 0, y, row.size, 1)
            val first = row.indexOfFirst { it ushr 24 != 0 }
            if (first < 0) continue
            left = minOf(left, first)
            right = maxOf(right, row.indexOfLast { it ushr 24 != 0 })
            top = minOf(top, y)
            bottom = y
        }
        if (right < 0) return null
        // Retain one transparent pixel where available, including for artwork touching an edge.
        val x = (left - 1).coerceAtLeast(0)
        val y = (top - 1).coerceAtLeast(0)
        trimmed = Bitmap.createBitmap(source, x, y, minOf(right + 2, source.width) - x, minOf(bottom + 2, source.height) - y)
    }

    val scale = MAX_PACK_EDGE.toDouble() / maxOf(trimmed.width, trimmed.height)
    if (scale >= 1.0) return trimmed.asImageBitmap()
    return Bitmap.createScaledBitmap(trimmed, (trimmed.width * scale).roundToInt().coerceAtLeast(1),
        (trimmed.height * scale).roundToInt().coerceAtLeast(1), true).asImageBitmap()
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
            res.getIdentifier(name, "drawable", pkg).takeIf { it != 0 }?.let { id ->
                val value = TypedValue()
                res.getValue(id, value, true)
                if (value.string?.endsWith(".xml") == false) {
                    // Preserve source pixels even when the pack and the TV have different densities.
                    val bitmap = BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false })
                    bitmap?.let { BitmapDrawable(res, it) }
                } else res.getDrawable(id, null)
            }
        }
    }
}
