package com.ai.playtv.model.storage.playback

import android.util.Log
import com.ai.playtv.model.bean.domain.playback.PlaybackProgress
import com.google.gson.Gson
import com.google.gson.JsonParseException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The most recently watched library items, newest first, kept as one small JSON file in the app's
 * private, non-backed-up directory (docs/feature/gentv-desktop-display.md, 观看记录). Holds at most
 * [LIMIT] items; the oldest drop off. Only source and item ids and positions are stored, never
 * addresses or names. Writes go to a temporary file that replaces the old one.
 */
class PlaybackProgressStore(private val directory: suspend () -> File) {
    private val mutex = Mutex()
    private val gson = Gson()
    private var cached: List<PlaybackProgress>? = null

    /** Newest first. An unreadable file reads as empty. */
    suspend fun recent(): List<PlaybackProgress> = mutex.withLock { load() }

    suspend fun find(historyId: String, itemId: String): PlaybackProgress? =
        recent().firstOrNull { it.historyId == historyId && it.itemId == itemId }

    /** Moves the item to the front with its new position. */
    suspend fun record(progress: PlaybackProgress) = mutex.withLock {
        val updated = (listOf(progress) + load().filterNot { it.historyId == progress.historyId && it.itemId == progress.itemId })
            .take(LIMIT)
        withContext(Dispatchers.IO) {
            val target = File(directory(), FILE)
            target.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Progress directory unavailable") }
            val temp = File(target.parentFile, "$FILE.tmp")
            temp.writeText(encode(updated, gson))
            if (!temp.renameTo(target)) { temp.delete(); throw IOException("Could not store playback progress") }
        }
        cached = updated
    }

    private suspend fun load(): List<PlaybackProgress> = cached ?: withContext(Dispatchers.IO) {
        val file = File(directory(), FILE)
        if (!file.isFile) return@withContext emptyList<PlaybackProgress>()
        try { decode(file.readText(), gson) ?: emptyList<PlaybackProgress>().also { Log.w(TAG, "progress damaged; starting empty") } }
        catch (error: IOException) { Log.w(TAG, "progress unreadable: ${error.javaClass.simpleName}"); emptyList<PlaybackProgress>() }
    }.also { cached = it }

    companion object {
        private const val TAG = "PlaybackProgress"
        private const val FILE = "progress.json"
        const val LIMIT = 50

        /** Stored form; every field optional so damaged entries are skipped instead of failing the file. */
        private class Stored(val items: List<StoredItem>? = null)
        private class StoredItem(val historyId: String? = null, val itemId: String? = null, val positionMs: Long? = null,
            val durationMs: Long? = null, val watchedAtMs: Long? = null)

        internal fun encode(items: List<PlaybackProgress>, gson: Gson = Gson()): String = gson.toJson(Stored(items.map {
            StoredItem(it.historyId, it.itemId, it.positionMs, it.durationMs, it.watchedAtMs)
        }))

        /** Null when the text is not a progress file at all; entries missing an id or time are dropped. */
        internal fun decode(text: String, gson: Gson = Gson()): List<PlaybackProgress>? {
            val stored = try { gson.fromJson(text, Stored::class.java) } catch (_: JsonParseException) { null } ?: return null
            return stored.items.orEmpty().mapNotNull { item ->
                val historyId = item.historyId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val itemId = item.itemId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val watchedAt = item.watchedAtMs ?: return@mapNotNull null
                PlaybackProgress(historyId, itemId, (item.positionMs ?: 0L).coerceAtLeast(0L),
                    item.durationMs?.takeIf { it > 0 }, watchedAt)
            }.sortedByDescending { it.watchedAtMs }.take(LIMIT)
        }
    }
}
