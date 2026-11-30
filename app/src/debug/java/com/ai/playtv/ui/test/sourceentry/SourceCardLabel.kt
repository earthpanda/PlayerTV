package com.ai.playtv.ui.test.sourceentry

import java.net.URLDecoder

/**
 * A saved repository link ("host/path") as a source card reads it: a short [name] and the [site] it
 * came from. GitHub links are named by repository and attributed to the owner; other links by their
 * last meaningful path segment (the file name without extension, or its folder when the file name is
 * a generic "index" / "master" / "stream" style name).
 */
data class SourceCardLabel(val name: String, val site: String) {
    companion object {
        private val generic = setOf("index", "master", "main", "playlist", "manifest", "stream", "video", "live",
            "default", "media", "list", "channels", "tv")
        private val extension = Regex("\\.[A-Za-z0-9]{1,5}$")

        fun parse(title: String): SourceCardLabel {
            val trimmed = title.trim().trimEnd('/')
            val host = trimmed.substringBefore('/').removePrefix("www.")
            val segments = trimmed.substringAfter('/', "").split('/').filter { it.isNotEmpty() }.map(::decode)
            if (host.equals("github.com", true) || host.equals("raw.githubusercontent.com", true)) {
                if (segments.size >= 2) return SourceCardLabel(segments[1].removeSuffix(".git"), "GitHub · ${segments[0]}")
            }
            val candidates = segments.reversed().map { it.replace(extension, "") }.filter { it.isNotBlank() }
            val name = candidates.firstOrNull { it.lowercase() !in generic } ?: candidates.firstOrNull() ?: host
            return SourceCardLabel(name, host)
        }

        private fun decode(segment: String): String = runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
    }
}
