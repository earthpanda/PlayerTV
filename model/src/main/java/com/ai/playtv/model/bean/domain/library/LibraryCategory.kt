package com.ai.playtv.model.bean.domain.library

import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceKind

/** Library shelves after the "by source" row, in display order. */
enum class LibraryCategory { MOVIE, SERIES, LIVE, OTHER }

/**
 * Local, offline classification of a discovered candidate into a library shelf.
 *
 * Heuristic only: it uses the candidate's name, address and kind, never an external metadata
 * service, so a title can be misfiled. Rules apply in order (see docs/feature/source-library.md):
 * an episode marker means SERIES; a channel id, an HLS stream or a channel's FLV stream means LIVE; other ordinary media
 * files are MOVIE; DASH and unknown entries are OTHER. When discovery left the kind UNKNOWN, the
 * address's file suffix decides it first ([kindFromPath]), so a plain `.mp4` link still lands in MOVIE.
 */
object LibraryCategories {
    private val episodePatterns = listOf(
        Regex("(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b"),
        Regex("(?i)(?:^|[^a-z])EP?\\s?\\d{1,3}(?:[^0-9a-z]|$)"),
        Regex("第\\s*[0-9一二三四五六七八九十百零两]+\\s*[集话話期]"),
        Regex("第\\s*[0-9一二三四五六七八九十]+\\s*季"),
        Regex("(?i)\\bseason\\s*\\d{1,2}\\b"),
        Regex("(?i)\\bepisode\\s*\\d{1,3}\\b"),
    )

    fun classify(item: ImportedSource): LibraryCategory {
        val name = item.name
        val path = runCatching { java.net.URI(item.url).path }.getOrNull().orEmpty()
        if (isEpisode(name) || isEpisode(path.substringAfterLast('/'))) return LibraryCategory.SERIES
        val kind = if (item.kind == SourceKind.UNKNOWN) kindFromPath(path) else item.kind
        if (!item.channelId.isNullOrBlank() || kind == SourceKind.HLS ||
            (kind == SourceKind.MEDIA && isFlvChannel(name, path))) return LibraryCategory.LIVE
        return when (kind) {
            SourceKind.MEDIA -> LibraryCategory.MOVIE
            SourceKind.DASH, SourceKind.UNKNOWN -> LibraryCategory.OTHER
            SourceKind.HLS -> LibraryCategory.LIVE
        }
    }

    private fun isFlvChannel(name: String, path: String): Boolean =
        name.trimEnd().endsWith("频道") &&
            path.endsWith(".flv", ignoreCase = true) &&
            path.substringBeforeLast('/').split('/').any {
                it.equals("channelTv", ignoreCase = true) || it.equals("live", ignoreCase = true)
            }

    /** Kind implied by the last path segment's suffix; UNKNOWN when there is none or it is unfamiliar. */
    internal fun kindFromPath(path: String): SourceKind {
        val suffix = path.substringAfterLast('/').substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        return when (suffix) {
            "m3u8" -> SourceKind.HLS
            "mpd" -> SourceKind.DASH
            in MEDIA_SUFFIXES -> SourceKind.MEDIA
            else -> SourceKind.UNKNOWN
        }
    }

    private val MEDIA_SUFFIXES = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "flv", "ts", "m2ts", "ogv", "ogg",
        "wmv", "mpg", "mpeg", "3gp", "mp3", "m4a", "aac", "flac", "wav", "opus")

    internal fun isEpisode(text: String): Boolean = text.isNotBlank() && episodePatterns.any { it.containsMatchIn(text) }
}
