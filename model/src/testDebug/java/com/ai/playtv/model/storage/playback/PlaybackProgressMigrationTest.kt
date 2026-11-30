package com.ai.playtv.model.storage.playback

import com.ai.playtv.model.bean.domain.playback.PlaybackProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackProgressTest {
    @Test fun displayShareRequiresDurationAndStaysWithinBounds() {
        fun progress(position: Long, duration: Long?) = PlaybackProgress("source", "item", position, duration, 1)
        assertNull(progress(42, null).permille)
        assertNull(progress(42, 0).permille)
        assertEquals(0, progress(-1, 100).permille)
        assertEquals(250, progress(25, 100).permille)
        assertEquals(1000, progress(101, 100).permille)
    }
}
