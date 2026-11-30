package com.ai.playtv.ui.test.sourceentry

import org.junit.Assert.assertEquals
import org.junit.Test

class CardLabelTest {
    private fun media(name: String) = MediaTitle.parse(name).let { listOf(it.title, it.year, it.episode) }
    private fun source(title: String) = SourceCardLabel.parse(title).let { listOf(it.name, it.site) }

    @Test fun fileNamesBecomeReadableTitles() {
        assertEquals(listOf("Big Buck Bunny", null, null), media("big_buck_bunny.mp4"))
        assertEquals(listOf("Trailer", null, null), media("trailer.mp4"))
        assertEquals("Big Buck Bunny", MediaTitle.label("big_buck_bunny.mp4"))
        assertEquals("Night of the Living Dead (1968)", MediaTitle.label("Night of the Living Dead (1968)"))
    }

    @Test fun yearsEpisodesAndNotesAreSplitOff() {
        assertEquals(listOf("Night of the Living Dead", "1968", null), media("Night of the Living Dead (1968)"))
        assertEquals(listOf("谎言2026", null, "第01集"), media("谎言2026 第01集"))
        assertEquals(listOf("音乐缘计划3", null, "第20261030期"), media("音乐缘计划3 第20261030期"))
        assertEquals(listOf("Clear DASH / HD", null, null), media("Clear DASH / HD (MP4, H264)"))
        assertEquals(listOf("Show", null, "S01E02"), media("Show S01E02"))
    }

    @Test fun sourceLinksAreNamedByRepositoryOrMeaningfulSegment() {
        assertEquals(listOf("iptv-vod", "GitHub · taizi123789"), source("github.com/taizi123789/iptv-vod"))
        assertEquals(listOf("trailer", "media.w3.org"), source("media.w3.org/2010/05/sintel/trailer.mp4"))
        assertEquals(listOf("test_001", "test-streams.mux.dev"), source("test-streams.mux.dev/test_001/stream.m3u8"))
        assertEquals(listOf("x36xhzz", "test-streams.mux.dev"), source("test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"))
        assertEquals(listOf("example.com", "example.com"), source("www.example.com"))
    }
}
