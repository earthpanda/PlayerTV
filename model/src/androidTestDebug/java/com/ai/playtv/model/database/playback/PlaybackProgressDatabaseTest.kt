package com.ai.playtv.model.database.playback

import android.test.AndroidTestCase
import com.ai.playtv.model.bean.domain.playback.PlaybackProgress
import java.io.File
import java.util.UUID

/** Uses the real Android SQLite implementation without touching application playback records. */
class PlaybackProgressDatabaseTest : AndroidTestCase() {
    private lateinit var directory: File
    override fun setUp() { super.setUp(); directory = File(context.cacheDir, "progress-db-test-${UUID.randomUUID()}") }
    override fun tearDown() { directory.deleteRecursively(); super.tearDown() }

    fun testReopenKeepsMoreThanFiftyAndIgnoresLateWrites() {
        val old = (1..75).map { PlaybackProgress("source", "item-$it", it.toLong(), 1000, it.toLong()) }
        val db = PlaybackProgressDatabase(directory)
        try {
            old.forEach { db.record(it) }
            assertEquals(75, db.findForSource("source", old.map { it.itemId }).size)
            assertEquals(50, db.recent(50).size)
            assertTrue(db.record(old.first().copy(positionMs = 500, watchedAtMs = 100)))
            assertFalse(db.record(old.first().copy(positionMs = 20, watchedAtMs = 2)))
            assertEquals(500L, db.find("source", "item-1")?.positionMs)
        } finally { db.close() }
        val reopened = PlaybackProgressDatabase(directory)
        try {
            assertEquals(500L, reopened.find("source", "item-1")?.positionMs)
            assertEquals(75, reopened.findForSource("source", old.map { it.itemId }).size)
        } finally { reopened.close() }
    }

}
