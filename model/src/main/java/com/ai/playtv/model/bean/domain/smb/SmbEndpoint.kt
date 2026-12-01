package com.ai.playtv.model.bean.domain.smb

import java.net.URI
import java.util.Locale

/** Canonical server address used for both the saved source and its device-level credentials. */
object SmbEndpoint {
    fun parse(input: String): String? {
        val raw = input.trim()
        if (raw.isEmpty()) return null
        val address = if (raw.startsWith("smb://", ignoreCase = true)) raw else "smb://$raw"
        val uri = runCatching { URI(address) }.getOrNull() ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
            uri.rawPath.orEmpty() !in listOf("", "/") || uri.port !in -1..65535 || uri.port == 0) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        return if (uri.port == -1 || uri.port == 445) host else "$host:${uri.port}"
    }
}
