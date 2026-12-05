package dev.veil.launcher.state

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.veil.launcher.data.WallpaperRotation
import dev.veil.launcher.data.Wallpapers
import dev.veil.launcher.ui.PictureDepth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Home's photo (PROJECT.md D5, D6, D15, D18): library, rotation, game-day collections, depth and grain. */
class WallpaperState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences,
    private val rotationAt: (Long) -> WallpaperRotation,
    /** Rotate only while Home is what's on screen and no show artwork is up. */
    private val idleOnHome: () -> Boolean,
) {
    val library = Wallpapers(context)
    private var applied = rotationAt(System.currentTimeMillis())
    var order by mutableStateOf(applied.order(library.all))
        private set

    private fun at(step: Int) = if (order.isEmpty()) null else order[Math.floorMod(step, order.size)]

    /** The photo behind Home while no Continue Watching card has focus. */
    var current by mutableStateOf(at(library.step))
        private set

    private var lastFeed = 0L
    private var lastRotate = System.currentTimeMillis()
    private var failures = 0

    private fun updateOrder(rotation: WallpaperRotation) {
        applied = rotation
        order = rotation.order(library.all)
    }

    /** Next photo now (the menu's "Next photo"), and warm the cache for the one after. */
    fun next() {
        val now = System.currentTimeMillis()
        val rotation = rotationAt(now)
        if (rotation != applied) updateOrder(rotation)
        library.step = library.step + 1
        current = at(library.step)
        lastRotate = now
        prefetch()
    }

    /** Skip a failed photo at most once around the eligible rotation. */
    fun onResult(ok: Boolean) {
        if (ok) { failures = 0; return }
        if (++failures >= order.size.coerceAtLeast(1)) return // offline: stop trying
        next()
    }

    private fun prefetch() {
        val n = at(library.step + 1) ?: return
        runCatching {
            coil.Coil.imageLoader(context).enqueue(
                coil.request.ImageRequest.Builder(context).data(n.url).size(1920, 1080).build(),
            )
        }
    }

    /** Feed every 6 h; game-day switch at once; rotation on the configured interval. */
    fun tick(now: Long) {
        if (now - lastFeed > 6 * 60 * 60_000L) {
            lastFeed = now
            scope.launch {
                val ok = withContext(Dispatchers.IO) { library.refresh() }
                if (ok) {
                    updateOrder(rotationAt(System.currentTimeMillis()))
                    val next = at(library.step)
                    if (next != current) { current = next; prefetch() }
                }
            }
        }
        refreshRotation(now)
        if (idleOnHome() && now - lastRotate >= library.rotateMinutes * 60_000L) next()
    }

    fun refreshRotation(now: Long) {
        val rotation = rotationAt(now)
        if (rotation == applied) return
        updateOrder(rotation)
        current = at(library.step)
        lastRotate = now
        prefetch()
    }

    var rotateMinutes by mutableStateOf(library.rotateMinutes)
        private set

    fun cycleRotateMinutes() {
        val opts = listOf(5, 10, 20, 30, 60)
        rotateMinutes = opts[(opts.indexOf(rotateMinutes) + 1).mod(opts.size)]
        library.rotateMinutes = rotateMinutes
    }

    /** How deep the picture is drawn (PictureDepth); Deep suits a UI shown in HDR mode. */
    var pictureDepth by mutableStateOf(prefs.getInt("picture_depth", PictureDepth.DEEP))
        private set

    fun cyclePictureDepth() {
        pictureDepth = (pictureDepth + 1) % 3
        prefs.edit().putInt("picture_depth", pictureDepth).apply()
    }

    /** Film grain level (FilmGrain.OFF…CLASSIC); Light by default (D44). */
    var grainLevel by mutableStateOf(dev.veil.launcher.ui.FilmGrain.saved(context))
        private set

    fun cycleGrain() {
        grainLevel = (grainLevel + 1) % 4
        prefs.edit().putInt("grain_level", grainLevel).apply()
    }
}
