package com.ai.playtv.model.bean.domain.source

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceFoldersTest {
    private fun item(id: String, folder: List<String>?) = ImportedSource(id, id, "https://example.org/$id.mp4", SourceKind.MEDIA, folder = folder)

    @Test fun cleanDropsControlCharactersEmptySegmentsAndFoldsDeepPaths() {
        assertEquals(listOf("a b", "c"), SourceFolders.clean(listOf(" a\u001F b ", "", "  ", "c\n")))
        val deep = (1..10).map { "d$it" }
        val cleaned = SourceFolders.clean(deep)
        assertEquals(SourceFolders.MAX_DEPTH, cleaned.size)
        assertEquals("d8 / d9 / d10", cleaned.last())
        assertEquals(SourceFolders.MAX_SEGMENT, SourceFolders.clean(listOf("x".repeat(200))).single().length)
    }

    @Test fun encodeAndDecodeRoundTripRootAndNestedFolders() {
        assertEquals(emptyList<String>(), SourceFolders.decode(SourceFolders.encode(emptyList())))
        assertEquals(listOf("live", "cctv.m3u", "央视"), SourceFolders.decode(SourceFolders.encode(listOf("live", "cctv.m3u", "央视"))))
    }

    @Test fun listingPutsFoldersFirstCountsDirectEntriesAndTreatsUnknownAsRoot() {
        val items = listOf(item("root", emptyList()), item("old", null), item("a1", listOf("live", "a.m3u")),
            item("a2", listOf("live", "a.m3u", "News")), item("a3", listOf("live", "a.m3u", "News")), item("v", listOf("movies")))
        val root = SourceFolders.listing(items, emptyList())
        assertEquals(listOf("live", "movies"), root.folders.map { it.name })
        assertEquals(listOf(1, 1), root.folders.map { it.count })
        assertEquals(listOf("root", "old"), root.files.map { it.id })
        val list = SourceFolders.listing(items, listOf("live", "a.m3u"))
        assertEquals(listOf(SourceFolders.Folder("News", listOf("live", "a.m3u", "News"), 2)), list.folders)
        assertEquals(listOf("a1"), list.files.map { it.id })
    }

    @Test fun nearestExistingFallsBackToTheClosestAncestorWithContent() {
        val items = listOf(item("a", listOf("live", "a.m3u")))
        assertEquals(listOf("live", "a.m3u"), SourceFolders.nearestExisting(items, listOf("live", "a.m3u")))
        assertEquals(listOf("live"), SourceFolders.nearestExisting(items, listOf("live", "gone.m3u", "News")))
        assertEquals(emptyList<String>(), SourceFolders.nearestExisting(items, listOf("movies")))
    }

    @Test fun underPrefixesTheRelativeFolder() {
        assertEquals(listOf("README.md", "o/r", "x"), item("a", listOf("x")).under(listOf("README.md", "o/r")).folder)
        assertEquals(listOf("list.m3u"), item("a", null).under(listOf("list.m3u")).folder)
    }
}
