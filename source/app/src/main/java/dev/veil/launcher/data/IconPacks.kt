package dev.veil.launcher.data

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.util.TypedValue
import android.util.Xml
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.roundToInt
import org.xmlpull.v1.XmlPullParser

private val drawableName = Regex("[a-z0-9_]+")

private fun readDrawableItems(xml: XmlPullParser, onItem: (String) -> Unit) {
    while (xml.eventType != XmlPullParser.END_DOCUMENT) {
        if (xml.eventType == XmlPullParser.START_TAG && xml.name == "item") {
            xml.getAttributeValue(null, "drawable")?.takeIf(drawableName::matches)?.let(onItem)
        }
        xml.next()
    }
}

internal fun drawableCatalog(xml: XmlPullParser): List<String> =
    buildSet { readDrawableItems(xml) { add(it) } }.toList()

internal class AppFilter {
    private val components = mutableMapOf<String, String>()
    private val packages = mutableMapOf<String, String>()

    private val names = linkedSetOf<String>()
    val drawables: List<String> get() = names.toList()

    fun lookup(pkg: String, activity: String?): String? =
        activity?.let { components[key(pkg, it)] } ?: packages[pkg]

    companion object {
        private val component = Regex("""ComponentInfo\{([^/{}\s]+)/([^/{}\s]+)\}""")
        private fun key(pkg: String, activity: String) =
            pkg + "/" + (if (activity.startsWith('.')) pkg + activity else activity)

        fun parse(xml: XmlPullParser): AppFilter {
            val filter = AppFilter()
            readDrawableItems(xml) { name ->
                filter.names.add(name)
                component.matchEntire(xml.getAttributeValue(null, "component").orEmpty())?.let { match ->
                    val (pkg, activity) = match.destructured
                    filter.components.putIfAbsent(key(pkg, activity), name)
                    filter.packages.putIfAbsent(pkg, name)
                }
            }
            return filter
        }
    }
}

private val slugSeparators = Regex("[^a-z0-9]+")
private val packageNamespaces = setOf("com", "org", "net", "io", "dev", "android", "app", "apps")
private val appSuffixes = setOf("tv", "android", "app", "beta")

internal fun iconGuesses(label: String, pkg: String): List<String> = buildSet {
    fun words(value: String) = value.lowercase().split(slugSeparators).filter { it.isNotEmpty() }
    fun addSlugs(parts: List<String>) {
        if (parts.isEmpty()) return
        add(parts.joinToString("_"))
        val base = parts.dropLastWhile { it in appSuffixes }
        if (base.isNotEmpty()) add(base.joinToString("_"))
    }
    addSlugs(words(label))
    val packageParts = words(pkg).dropWhile { it in packageNamespaces }
    addSlugs(packageParts)
    // A publisher may precede the app name, as in com.publisher.nuvio.tv.
    val appPart = packageParts.indexOfLast { it !in appSuffixes }
    if (appPart > 0) addSlugs(packageParts.drop(appPart))
}.toList()

internal fun rankIcons(names: List<String>, label: String, pkg: String): List<String> {
    val separators = Regex("[^\\p{L}\\p{N}]+")
    val packageWords = pkg.lowercase().split(separators) - packageNamespaces
    val words = (label.lowercase().split(separators) + packageWords).filter { it.isNotBlank() }.distinct()
    val (matches, rest) = names.partition { name -> words.any(name::contains) }
    return matches + rest
}

internal class PackIconChoices(private val prefs: SharedPreferences) {
    fun get(pack: String, app: String): String? = prefs.getString("pack_icon:$pack:$app", null)

    fun set(pack: String, app: String, name: String?) {
        prefs.edit().putString("pack_icon:$pack:$app", name).apply()
    }
}

/** One installed pack version. Only its resources are opened, never its code. */
internal class PackArtwork(
    private val filter: AppFilter,
    catalog: () -> List<String>,
    private val drawableId: (String) -> Int,
    private val drawable: (Int) -> Drawable?,
) {
    // Resolve names once per pack version without decoding hundreds of chooser thumbnails.
    private val listedNames by lazy { (filter.drawables + catalog()).distinct().filter { drawableId(it) != 0 } }

    fun namesFor(app: AppEntry): List<String> {
        val guesses = iconGuesses(app.label, app.pkg).filter { drawableId(it) != 0 }
        return (guesses + rankIcons(listedNames, app.label, app.pkg)).distinct()
    }

    // Budget 64 thumbnail slots. Larger trimmed images use their actual pixel cost.
    private val icons = object : LruCache<String, CachedIcon>(64 * 100 * 1024) {
        override fun sizeOf(key: String, value: CachedIcon) =
            maxOf(100 * 1024, value.image?.let { it.width * it.height * 4 } ?: 0)
    }
    private class CachedIcon(val image: ImageBitmap?)

    fun applyTo(app: AppEntry, manual: String? = null): AppEntry {
        manual?.let(::icon)?.let { return app.copy(packIcon = it) }
        val component = app.launch.component
        val mapped = filter.lookup(component?.packageName ?: app.pkg, component?.className)
        val image = if (mapped != null) icon(mapped) else iconGuesses(app.label, app.pkg).firstNotNullOfOrNull(::icon)
        return image?.let { app.copy(packIcon = it) } ?: app
    }

    @Synchronized
    fun icon(name: String): ImageBitmap? {
        icons.get(name)?.let { return it.image }
        val image = runCatching {
            val id = drawableId(name)
            if (id == 0) null else drawable(id)?.let(::trimPackIcon)
        }.getOrNull()
        icons.put(name, CachedIcon(image))
        return image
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
    fun artwork(pm: PackageManager, pack: IconPack?): PackArtwork? {
        if (pack == null) {
            cachedPack = null
            artwork = null
            return null
        }
        val res = try {
            pm.getResourcesForApplication(pack.pkg)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        if (pack != cachedPack || res.configuration != cachedConfiguration) {
            artwork = runCatching { open(res, pack.pkg) }.getOrNull()
            cachedPack = pack
            cachedConfiguration = Configuration(res.configuration)
        }
        return artwork
    }

    private fun open(res: Resources, pkg: String): PackArtwork {
        val filter = readXml(res, pkg, "appfilter", AppFilter::parse) ?: AppFilter()
        return PackArtwork(
            filter,
            catalog = { readXml(res, pkg, "drawable") { drawableCatalog(it).ifEmpty { null } }.orEmpty() },
            drawableId = { name -> res.getIdentifier(name, "drawable", pkg) },
        ) { id ->
            val value = TypedValue()
            res.getValue(id, value, true)
            if (value.string?.endsWith(".xml") == false) {
                // Preserve source pixels even when the pack and the TV have different densities.
                val bitmap = BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false })
                bitmap?.let { BitmapDrawable(res, it) }
            } else res.getDrawable(id, null)
        }
    }

    private fun <T> readXml(res: Resources, pkg: String, name: String, parse: (XmlPullParser) -> T?): T? {
        val resource = runCatching {
            val id = res.getIdentifier(name, "xml", pkg)
            if (id != 0) res.getXml(id).use(parse) else null
        }.getOrNull()
        if (resource != null) return resource
        return runCatching {
            res.assets.open("$name.xml").use { input -> parse(Xml.newPullParser().apply { setInput(input, null) }) }
        }.getOrNull()
    }
}
