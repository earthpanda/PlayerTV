package com.ai.playtv.ui.test.sourceentry

import java.util.Locale

/**
 * How an on-demand item's name reads on its card: the [title] itself, an optional [year] and an
 * [episode] note ("第01集", "S01E02"). Names that are bare file names ("big_buck_bunny.mp4") lose the
 * extension and separators and, when written all in lower case, get capitalised words, so the card
 * says "Big Buck Bunny". Pure text heuristics; a name that fits no rule is kept as written.
 */
data class MediaTitle(val title: String, val year: String?, val episode: String?) {
    companion object {
        private val extension = Regex("\\.(mp4|m4v|mkv|mov|webm|avi|ts|flv|wmv|m3u8?|mpd|mp3|aac|flac|m4a)$", RegexOption.IGNORE_CASE)
        private val bracketYear = Regex("[(（\\[【]\\s*((?:19|20)\\d{2})\\s*[)）\\]】]")
        private val brackets = Regex("[\\[【(（][^\\]】)）]*[\\]】)）]")
        private val episode = Regex("(?:^|\\s)(第\\s*\\d+\\s*[集期话話季]|[Ss]\\d{1,2}\\s*[Ee]\\d{1,3}|[Ee][Pp]?\\s?\\d{1,3})\\s*$")
        private val spaces = Regex("\\s+")

        fun parse(name: String): MediaTitle {
            var text = name.trim()
            val fileName = extension.containsMatchIn(text)
            if (fileName) text = text.replace(extension, "").replace('_', ' ').replace('.', ' ')
            val year = bracketYear.find(text)?.groupValues?.get(1)
            text = brackets.replace(bracketYear.replace(text, " "), " ")
            var episodeNote: String? = null
            episode.find(text)?.let { match ->
                episodeNote = match.groupValues[1].replace(" ", "")
                text = text.removeRange(match.range)
            }
            text = spaces.replace(text, " ").trim(' ', '-', '_', '·', '|', '/')
            if (fileName && text.none { it.isUpperCase() } && text.all { it.code < 0x2E80 }) {
                text = text.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } }
            }
            if (text.isEmpty()) return MediaTitle(name.trim(), year, episodeNote)
            return MediaTitle(text, year, episodeNote)
        }

        /** Card label: file names read as their cleaned title; any other name is shown unchanged. */
        fun label(name: String): String =
            if (extension.containsMatchIn(name.trim())) parse(name).let { listOfNotNull(it.title, it.episode).joinToString(" ") }
            else name
    }
}
