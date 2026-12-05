package dev.veil.launcher.state

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.veil.launcher.data.PhotoVote
import dev.veil.launcher.data.Wallpaper
import dev.veil.launcher.data.PhotoVotes
import dev.veil.launcher.data.WallpaperRotation
import dev.veil.launcher.data.Wallpapers
import dev.veil.launcher.ui.PictureDepth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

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
    var votes by mutableStateOf(PhotoVotes.load(context))
        private set
    private var dailyOrder = applied.order(library.all, votes)
    var order by mutableStateOf(restorePass())
        private set

    // A vote can reorder the unvisited suffix. Preserve that partial pass alongside the saved step on restart.
    private fun restorePass(): List<Wallpaper> {
        val saved = prefs.getString("wallpaper_vote_pass", null) ?: return dailyOrder
        return runCatching {
            val pass = JSONObject(saved)
            if (pass.getLong("day") != applied.day.toEpochDay() ||
                pass.getString("ranking") != rankingKey()) return dailyOrder
            val indices = pass.getJSONArray("order")
            val restored = (0 until indices.length()).map { dailyOrder[indices.getInt(it)] }
            restored.takeIf { it.size == dailyOrder.size && it.toSet() == dailyOrder.toSet() } ?: dailyOrder
        }.getOrDefault(dailyOrder)
    }

    private fun rankingKey() = JSONArray(dailyOrder.map { it.id }).toString()

    private fun savePass() {
        if (order == dailyOrder) {
            if (prefs.contains("wallpaper_vote_pass")) prefs.edit().remove("wallpaper_vote_pass").apply()
        } else {
            val pass = JSONObject().put("day", applied.day.toEpochDay()).put("ranking", rankingKey())
                .put("order", JSONArray(order.map { dailyOrder.indexOf(it) }))
            prefs.edit().putString("wallpaper_vote_pass", pass.toString()).apply()
        }
    }

    private fun at(step: Int) = if (order.isEmpty()) null else order[Math.floorMod(step, order.size)]

    /** The photo behind Home while no Continue Watching card has focus. */
    var current by mutableStateOf(at(library.step))
        private set

    private var lastFeed = 0L
    private var lastRotate = System.currentTimeMillis()
    private var failures = 0

    private fun updateOrder(rotation: WallpaperRotation) {
        val ranked = rotation.order(library.all, votes)
        val changed = rotation != applied || ranked != dailyOrder
        applied = rotation
        dailyOrder = ranked
        if (changed) {
            order = ranked
            savePass()
        }
    }

    fun vote(value: PhotoVote) {
        val id = current?.id ?: return
        if (votes[id] != value) changeVotes { it + (id to value) }
    }

    fun clearVotes() = changeVotes { emptyMap() }

    private fun changeVotes(change: (Map<String, PhotoVote>) -> Map<String, PhotoVote>) {
        val saved = runCatching { PhotoVotes.update(context, change) }.getOrElse {
            Toast.makeText(context, "Couldn’t save photo votes", Toast.LENGTH_SHORT).show()
            return
        }
        val shown = if (order.isEmpty()) emptyList() else order.take(Math.floorMod(library.step, order.size) + 1)
        votes = saved
        val now = System.currentTimeMillis()
        updateOrder(rotationAt(now))
        val seen = shown.filter { it in dailyOrder }
        // Keep the already-viewed prefix, then finish this pass in the new order. The next pass uses the full ranking.
        val keepCurrent = current != null && current == seen.lastOrNull()
        val restart = !keepCurrent && seen.size == dailyOrder.size
        order = if (restart) dailyOrder else seen + (dailyOrder - seen.toSet())
        library.step = when {
            restart -> 0
            keepCurrent -> seen.lastIndex
            else -> seen.size
        }
        savePass()
        current = at(library.step)
        lastRotate = now
    }

    /** Next photo now (the menu's "Next photo"), and warm the cache for the one after. */
    fun next() {
        val now = System.currentTimeMillis()
        val rotation = rotationAt(now)
        if (rotation != applied) updateOrder(rotation)
        val nextStep = library.step + 1
        if (order != dailyOrder && order.isNotEmpty() && Math.floorMod(nextStep, order.size) == 0) {
            order = dailyOrder
            savePass()
        }
        library.step = nextStep
        current = at(nextStep)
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
