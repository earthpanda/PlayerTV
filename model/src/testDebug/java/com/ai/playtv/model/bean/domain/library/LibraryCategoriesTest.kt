package com.ai.playtv.model.bean.domain.library

import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCategoriesTest {
    private fun item(name: String, url: String = "https://example.com/v/$name", kind: SourceKind = SourceKind.MEDIA,
        channelId: String? = null) = ImportedSource("id-$name", name, url, kind, channelId)

    @Test fun episodeMarkersMeanSeries() {
        listOf("Show.S01E02.mp4", "Show s2 e10", "Drama EP03", "Drama E12.mkv", "庆余年 第3集", "长安 第十二话",
            "综艺 第2期", "剧名 第二季", "Season 2", "Episode 7").forEach {
            assertEquals(it, LibraryCategory.SERIES, LibraryCategories.classify(item(it)))
        }
    }

    @Test fun episodeMarkerInFileNameCountsEvenWhenTitleHasNone() {
        val candidate = item("Drama", url = "https://example.com/drama/Drama.S01E01.mp4")
        assertEquals(LibraryCategory.SERIES, LibraryCategories.classify(candidate))
    }

    @Test fun channelIdOrHlsMeansLive() {
        assertEquals(LibraryCategory.LIVE, LibraryCategories.classify(item("News", kind = SourceKind.HLS)))
        assertEquals(LibraryCategory.LIVE, LibraryCategories.classify(item("CCTV", channelId = "cctv1")))
    }

    @Test fun flvRequiresBothChannelTitleAndStreamingPathForLive() {
        val channel = item("闻喜综合频道", "https://example.org/channelTv/WXTV_1.flv", SourceKind.UNKNOWN)
        assertEquals(LibraryCategory.LIVE, LibraryCategories.classify(channel))
        assertEquals(LibraryCategory.LIVE, LibraryCategories.classify(
            channel.copy(url = "https://example.org/Live/feed.FLV?profile=1", kind = SourceKind.MEDIA)))
        assertEquals(LibraryCategory.MOVIE, LibraryCategories.classify(
            channel.copy(url = "https://example.org/archives/WXTV_1.flv")))
        assertEquals(LibraryCategory.MOVIE, LibraryCategories.classify(channel.copy(name = "演唱会录像")))
        assertEquals(LibraryCategory.SERIES, LibraryCategories.classify(channel.copy(name = "闻喜综合频道 第2集")))
    }

    @Test fun ordinaryMediaIsMovieAndTheRestIsOther() {
        assertEquals(LibraryCategory.MOVIE, LibraryCategories.classify(item("big_buck_bunny.mp4")))
        assertEquals(LibraryCategory.MOVIE, LibraryCategories.classify(item("Inception 2010")))
        assertEquals(LibraryCategory.OTHER, LibraryCategories.classify(item("manifest", kind = SourceKind.DASH)))
        assertEquals(LibraryCategory.OTHER, LibraryCategories.classify(item("unknown", kind = SourceKind.UNKNOWN)))
    }

    @Test fun unknownKindIsDecidedByTheAddressSuffix() {
        fun unknown(name: String, url: String) = LibraryCategories.classify(item(name, url = url, kind = SourceKind.UNKNOWN))
        assertEquals(LibraryCategory.MOVIE, unknown("Nosferatu (1922)", "https://archive.org/download/x/Nosferatu.MP4"))
        assertEquals(LibraryCategory.MOVIE, unknown("Spring", "https://video.example.org/spring.mkv?token=1"))
        assertEquals(LibraryCategory.LIVE, unknown("Big Buck Bunny", "https://test.example.com/x/index.m3u8"))
        assertEquals(LibraryCategory.OTHER, unknown("Clear DASH", "https://cdn.example.com/a/manifest.mpd"))
        assertEquals(LibraryCategory.OTHER, unknown("Page", "https://example.com/watch"))
        // An explicit kind from discovery still wins over the suffix.
        assertEquals(LibraryCategory.OTHER, LibraryCategories.classify(item("odd", url = "https://e.com/a.mp4", kind = SourceKind.DASH)))
        assertEquals(SourceKind.UNKNOWN, LibraryCategories.kindFromPath("/dir.mp4/"))
    }

    @Test fun numbersThatAreNotEpisodesStayMovies() {
        listOf("Blade Runner 2049", "1917", "4K Demo 60fps", "Deep sea 3D").forEach {
            assertFalse(it, LibraryCategories.isEpisode(it))
        }
        assertTrue(LibraryCategories.isEpisode("ep1"))
    }
}
