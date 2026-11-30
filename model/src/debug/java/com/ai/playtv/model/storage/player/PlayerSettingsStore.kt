package com.ai.playtv.model.storage.player

import android.util.Log
import com.ai.playtv.model.bean.domain.player.DecoderPreference
import com.ai.playtv.model.bean.domain.player.EndAction
import com.ai.playtv.model.bean.domain.player.PictureMode
import com.ai.playtv.model.bean.domain.player.PlayerPreferences
import com.ai.playtv.model.bean.domain.player.SubtitleSize
import com.google.gson.Gson
import com.google.gson.JsonParseException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Player preferences kept between player pages, as one small JSON file in the app's private
 * directory (docs/feature/player-settings.md, 存储). Values are stored by enum name; a value this
 * version does not know falls back to its default while the others are kept. Writes go to a
 * temporary file that replaces the old one.
 */
class PlayerSettingsStore(private val directory: suspend () -> File) {
    private val mutex = Mutex()
    private val gson = Gson()
    private var cached: PlayerPreferences? = null

    suspend fun load(): PlayerPreferences = mutex.withLock { cached ?: read().also { cached = it } }

    suspend fun save(preferences: PlayerPreferences) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val target = File(directory(), FILE)
            target.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Settings directory unavailable") }
            val temp = File(target.parentFile, "$FILE.tmp")
            temp.writeText(encode(preferences, gson))
            if (!temp.renameTo(target)) { temp.delete(); throw IOException("Could not store player settings") }
        }
        cached = preferences
    }

    private suspend fun read(): PlayerPreferences = withContext(Dispatchers.IO) {
        val file = File(directory(), FILE)
        if (!file.isFile) return@withContext PlayerPreferences()
        try { decode(file.readText(), gson) ?: PlayerPreferences().also { Log.w(TAG, "settings damaged; using defaults") } }
        catch (error: IOException) { Log.w(TAG, "settings unreadable: ${error.javaClass.simpleName}"); PlayerPreferences() }
    }

    companion object {
        private const val TAG = "PlayerSettings"
        private const val FILE = "settings.json"

        /** Stored form; every field optional so older or damaged files still read. */
        private class Stored(val picture: String? = null, val subtitleSize: String? = null,
            val endAction: String? = null, val decoder: String? = null)

        internal fun encode(preferences: PlayerPreferences, gson: Gson = Gson()): String = gson.toJson(Stored(
            preferences.picture.name, preferences.subtitleSize.name, preferences.endAction.name, preferences.decoder.name))

        /** Unknown or missing values take their defaults; null when the text is not a settings object at all. */
        internal fun decode(text: String, gson: Gson = Gson()): PlayerPreferences? {
            val stored = try { gson.fromJson(text, Stored::class.java) } catch (_: JsonParseException) { null } ?: return null
            val defaults = PlayerPreferences()
            return PlayerPreferences(
                picture = enumOrNull<PictureMode>(stored.picture) ?: defaults.picture,
                subtitleSize = enumOrNull<SubtitleSize>(stored.subtitleSize) ?: defaults.subtitleSize,
                endAction = enumOrNull<EndAction>(stored.endAction) ?: defaults.endAction,
                decoder = enumOrNull<DecoderPreference>(stored.decoder) ?: defaults.decoder,
            )
        }

        private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
            enumValues<T>().firstOrNull { it.name == name }
    }
}
