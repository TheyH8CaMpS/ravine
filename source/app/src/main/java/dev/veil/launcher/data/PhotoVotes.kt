package dev.veil.launcher.data

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.readText
import androidx.core.util.writeText
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

enum class PhotoVote(val value: String, val weight: Int) {
    MORE("more", 1), HIDE("hide", -1)
}

/** The app-specific file is both the local vote store and the copy available to adb pull. */
object PhotoVotes {
    private fun file(context: Context): AtomicFile {
        val dir = context.getExternalFilesDir(null) ?: throw IOException("Photo vote storage unavailable")
        return AtomicFile(File(dir, "photo-votes.json"))
    }

    private fun read(file: AtomicFile): Map<String, PhotoVote> {
        val json = try { JSONObject(file.readText()) } catch (_: FileNotFoundException) { return emptyMap() }
        return buildMap {
            for (id in json.keys()) {
                PhotoVote.entries.find { it.value == json.optString(id) }?.let { put(id, it) }
            }
        }
    }

    @Synchronized fun load(context: Context) = runCatching { read(file(context)) }.getOrDefault(emptyMap())

    @Synchronized fun update(context: Context, change: (Map<String, PhotoVote>) -> Map<String, PhotoVote>): Map<String, PhotoVote> {
        val file = file(context)
        val votes = change(read(file))
        file.writeText(JSONObject(votes.mapValues { it.value.value }).toString())
        return votes
    }
}
