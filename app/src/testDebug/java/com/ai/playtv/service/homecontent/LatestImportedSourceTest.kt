package com.ai.playtv.service.homecontent

import com.ai.playtv.model.bean.domain.source.SourceHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class LatestImportedSourceTest {
    @Test fun newestImportWinsEvenWhenAnotherSourceWasUsedMoreRecently() {
        val old = SourceHistoryEntry("old", "https://example.org/old", 500, emptyList(), false, 100)
        val recent = SourceHistoryEntry("new", "https://example.org/new", 200, emptyList(), false, 200)
        assertEquals(recent, latestImportedSource(listOf(old, recent)))
    }

    @Test fun historicalSourcesFallBackToMostRecentlyUsed() {
        val legacy = SourceHistoryEntry("old", "https://example.org/old", 500, emptyList(), false)
        val older = SourceHistoryEntry("older", "https://example.org/older", 100, emptyList(), false)
        assertEquals(legacy, latestImportedSource(listOf(legacy, older)))
    }
}
