package com.ai.playtv.model.repository.artwork

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistTest {
    private val base = URI("https://cdn.example.com/show/index.m3u8")

    @Test fun masterPicksTheLargestVariantUnderTheCap() {
        val master = HlsPlaylists.parse("""
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360/index.m3u8
            #EXT-X-STREAM-INF:RESOLUTION=1920x1080,BANDWIDTH=5000000
            1080/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS="avc1.4d401f,mp4a.40.2"
            https://other.example.com/720.m3u8
        """.trimIndent(), base) as HlsPlaylist.Master
        assertEquals(3, master.variants.size)
        assertEquals(URI("https://other.example.com/720.m3u8"), HlsPlaylists.pickVariant(master.variants)?.uri)
        assertEquals(URI("https://cdn.example.com/show/360/index.m3u8"),
            HlsPlaylists.pickVariant(master.variants, maxBandwidth = 900_000)?.uri)
        assertEquals("only higher than the cap → lowest", URI("https://cdn.example.com/show/360/index.m3u8"),
            HlsPlaylists.pickVariant(master.variants, maxBandwidth = 100)?.uri)
    }

    @Test fun onDemandMediaPlaylistIsUsableAndSkipsTheOpening() {
        val segments = (0 until 30).joinToString("\n") { "#EXTINF:6.000,\nseg$it.ts" }
        val media = HlsPlaylists.parse("#EXTM3U\n#EXT-X-TARGETDURATION:6\n$segments\n#EXT-X-ENDLIST", base) as HlsPlaylist.Media
        assertTrue(media.usable)
        assertEquals(6000L, media.segments.first().durationMs)
        assertEquals(URI("https://cdn.example.com/show/seg3.ts"), HlsPlaylists.pickSegment(media.segments)?.uri)
        val two = HlsPlaylists.parse("#EXTM3U\n#EXTINF:4,\na.ts\n#EXTINF:4,\nb.ts\n#EXT-X-ENDLIST", base) as HlsPlaylist.Media
        assertEquals("b.ts", HlsPlaylists.pickSegment(two.segments)?.uri?.path?.substringAfterLast('/'))
        val one = HlsPlaylists.parse("#EXTM3U\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST", base) as HlsPlaylist.Media
        assertEquals("a.ts", HlsPlaylists.pickSegment(one.segments)?.uri?.path?.substringAfterLast('/'))
    }

    @Test fun liveEncryptedAndFragmentedPlaylistsAreNotUsed() {
        assertFalse((HlsPlaylists.parse("#EXTM3U\n#EXTINF:6,\na.ts", base) as HlsPlaylist.Media).usable)
        assertTrue((HlsPlaylists.parse("#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:6,\na.ts", base) as HlsPlaylist.Media).usable)
        assertFalse((HlsPlaylists.parse("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST", base)
            as HlsPlaylist.Media).usable)
        assertTrue((HlsPlaylists.parse("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST", base)
            as HlsPlaylist.Media).usable)
        assertFalse((HlsPlaylists.parse("#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:6,\na.m4s\n#EXT-X-ENDLIST", base)
            as HlsPlaylist.Media).usable)
    }

    @Test fun coverUsesTheMiddleOfTheLongestContinuousSectionByDuration() {
        val playlist = buildString {
            appendLine("#EXTM3U")
            repeat(8) { appendLine("#EXTINF:4,\nopening$it.ts") }
            appendLine("#EXT-X-DISCONTINUITY")
            repeat(10) { appendLine("#EXTINF:1,\nad$it.ts") }
            appendLine("#EXT-X-DISCONTINUITY")
            repeat(5) { appendLine("#EXTINF:12,\nepisode$it.ts") }
            appendLine("#EXT-X-ENDLIST")
        }
        val media = HlsPlaylists.parse(playlist, base) as HlsPlaylist.Media
        assertEquals("episode2.ts", HlsPlaylists.pickSegment(media.segments)?.uri?.path?.substringAfterLast('/'))
    }

    @Test fun adCuesAndGapsAreNeverCoverCandidates() {
        val media = HlsPlaylists.parse("""
            #EXTM3U
            #EXT-X-CUE-OUT:12
            #EXTINF:6,
            ad.ts
            #EXT-X-CUE-OUT-CONT:6/12
            #EXTINF:6,
            ad2.ts
            #EXT-X-CUE-IN
            #EXTINF:6,
            episode.ts
            #EXT-X-GAP
            #EXTINF:6,
            missing.ts
            #EXT-X-ENDLIST
        """.trimIndent(), base) as HlsPlaylist.Media
        val segment = HlsPlaylists.pickSegment(media.segments)
        assertEquals("episode.ts", segment?.uri?.path?.substringAfterLast('/'))
        assertNull(HlsPlaylists.pickSegment(media.segments - requireNotNull(segment)))
        assertNull(HlsPlaylists.pickSegment(emptyList()))
    }

    @Test fun nonPlaylistTextIsRejected() {
        assertNull(HlsPlaylists.parse("<html></html>", base))
        assertTrue(HlsPlaylists.parse("﻿#EXTM3U\n#EXT-X-ENDLIST", base) is HlsPlaylist.Media)
    }
}
