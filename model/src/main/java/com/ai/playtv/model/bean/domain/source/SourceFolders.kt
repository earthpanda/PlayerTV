package com.ai.playtv.model.bean.domain.source

/**
 * Folder paths of a source browsed like a disk: every item names the folder it was found in,
 * outermost segment first (see docs/feature/source-library.md, 来源磁盘浏览). Segments are display
 * names only and are never joined into file system paths.
 */
object SourceFolders {
    const val MAX_DEPTH = 8
    const val MAX_SEGMENT = 80
    private const val SEPARATOR = '\u001F'

    /** Drops control characters and empty segments, trims each to [MAX_SEGMENT] and folds deep paths into the last allowed level. */
    fun clean(segments: List<String>): List<String> {
        val names = segments.map { segment -> segment.filterNot { it.isISOControl() }.trim() }.filter { it.isNotEmpty() }
        val kept = if (names.size <= MAX_DEPTH) names
            else names.take(MAX_DEPTH - 1) + names.drop(MAX_DEPTH - 1).joinToString(" / ")
        return kept.map { it.take(MAX_SEGMENT).trim() }
    }

    fun encode(folder: List<String>): String = folder.joinToString(SEPARATOR.toString())
    fun decode(value: String): List<String> = if (value.isEmpty()) emptyList() else clean(value.split(SEPARATOR))

    /** One level of a source: its sub-folders, then its files, each in the order they were found. */
    data class Listing(val folders: List<Folder>, val files: List<ImportedSource>)
    /** A sub-folder and how many entries (folders and files) it holds directly. */
    data class Folder(val name: String, val path: List<String>, val count: Int)

    fun listing(items: List<ImportedSource>, path: List<String>): Listing {
        val children = linkedMapOf<String, MutableSet<String>>()
        val fileCounts = mutableMapOf<String, Int>()
        val files = mutableListOf<ImportedSource>()
        for (item in items) {
            val folder = item.folder.orEmpty()
            if (folder == path) { files += item; continue }
            if (folder.size <= path.size || folder.subList(0, path.size) != path) continue
            val name = folder[path.size]
            val grandchildren = children.getOrPut(name) { mutableSetOf() }
            if (folder.size == path.size + 1) fileCounts[name] = (fileCounts[name] ?: 0) + 1
            else grandchildren += folder[path.size + 1]
        }
        val folders = children.map { (name, grandchildren) -> Folder(name, path + name, grandchildren.size + (fileCounts[name] ?: 0)) }
        return Listing(folders, files)
    }

    /** [path] itself when it still holds anything, otherwise its closest ancestor that does (the root at worst). */
    fun nearestExisting(items: List<ImportedSource>, path: List<String>): List<String> {
        for (depth in path.size downTo 1) {
            val candidate = path.subList(0, depth)
            if (items.any { item -> item.folder.orEmpty().let { it.size >= depth && it.subList(0, depth) == candidate } }) return candidate.toList()
        }
        return emptyList()
    }
}

/** This item placed under [prefix], keeping its own relative folder (an unknown folder counts as the prefix itself). */
fun ImportedSource.under(prefix: List<String>): ImportedSource = copy(folder = SourceFolders.clean(prefix + folder.orEmpty()))
