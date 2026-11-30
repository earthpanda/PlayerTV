package com.ai.playtv.model.database.playback

import android.database.sqlite.SQLiteDatabase
import android.content.ContentValues
import com.ai.playtv.model.bean.domain.playback.PlaybackProgress
import java.io.File

/** Installation-scoped playback positions; the owning store serializes all calls on IO. */
internal class PlaybackProgressDatabase(directory: File) : AutoCloseable {
    private val db: SQLiteDatabase

    init {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Progress directory unavailable" }
        val opened = SQLiteDatabase.openOrCreateDatabase(File(directory, "progress.db"), null)
        try {
            when (opened.version) {
                0 -> {
                    opened.beginTransaction()
                    try {
                        opened.execSQL("CREATE TABLE progress (source_id TEXT NOT NULL, item_id TEXT NOT NULL, position_ms INTEGER NOT NULL, duration_ms INTEGER, watched_at INTEGER NOT NULL, PRIMARY KEY(source_id, item_id))")
                        opened.execSQL("CREATE INDEX progress_recent ON progress(watched_at DESC)")
                        opened.version = VERSION
                        opened.setTransactionSuccessful()
                    } finally { opened.endTransaction() }
                }
                VERSION -> Unit
                else -> error("Unsupported playback progress database version")
            }
            db = opened
        } catch (failure: Throwable) {
            opened.close()
            throw failure
        }
    }

    /** A late write from a previous player cannot replace a newer observation. */
    fun record(item: PlaybackProgress): Boolean {
        require(item.historyId.isNotBlank() && item.itemId.isNotBlank()) { "Progress identity missing" }
        val values = ContentValues().apply {
            put("source_id", item.historyId); put("item_id", item.itemId)
            put("position_ms", item.positionMs.coerceAtLeast(0L))
            if (item.durationMs != null && item.durationMs > 0) put("duration_ms", item.durationMs) else putNull("duration_ms")
            put("watched_at", item.watchedAtMs)
        }
        db.beginTransaction()
        try {
            val updated = db.update("progress", values, "source_id = ? AND item_id = ? AND watched_at <= ?",
                arrayOf(item.historyId, item.itemId, item.watchedAtMs.toString())) > 0
            val inserted = !updated && db.insertWithOnConflict("progress", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
            db.setTransactionSuccessful()
            return updated || inserted
        } finally { db.endTransaction() }
    }

    fun recent(limit: Int): List<PlaybackProgress> = db.rawQuery(
        "SELECT source_id, item_id, position_ms, duration_ms, watched_at FROM progress WHERE source_id NOT LIKE 'emby:%' ORDER BY watched_at DESC, rowid DESC LIMIT ?",
        arrayOf(limit.toString()),
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.readProgress()) } }

    fun find(sourceId: String, itemId: String): PlaybackProgress? = db.rawQuery(
        "SELECT source_id, item_id, position_ms, duration_ms, watched_at FROM progress WHERE source_id = ? AND item_id = ?",
        arrayOf(sourceId, itemId),
    ).use { if (it.moveToFirst()) it.readProgress() else null }

    fun findForSource(sourceId: String, itemIds: Collection<String>): Map<String, PlaybackProgress> {
        val found = mutableMapOf<String, PlaybackProgress>()
        itemIds.distinct().chunked(QUERY_BATCH).forEach { ids ->
            val placeholders = ids.joinToString(",") { "?" }
            db.rawQuery("SELECT source_id, item_id, position_ms, duration_ms, watched_at FROM progress WHERE source_id = ? AND item_id IN ($placeholders)",
                (listOf(sourceId) + ids).toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) cursor.readProgress().let { found[it.itemId] = it }
            }
        }
        return found
    }

    override fun close() = db.close()

    private companion object {
        const val VERSION = 1
        const val QUERY_BATCH = 400
        fun android.database.Cursor.readProgress() = PlaybackProgress(getString(0), getString(1), getLong(2),
            if (isNull(3)) null else getLong(3), getLong(4))
    }
}
