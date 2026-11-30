package com.ai.playtv.model.repository.emby

import java.net.URI
import java.util.Locale

/**
 * Which Emby server addresses PlayTV may talk to. HTTPS is accepted for any host; plain HTTP only
 * when the user typed `http://` explicitly, the host is on the local network ([isLocalHost]) and the
 * user confirmed the unencrypted connection. See docs/feature/source-library.md (Emby 地址规则).
 *
 * The debug build permits cleartext at the platform level because Android's network security
 * configuration cannot express private address ranges; this policy is the app-level gate, and every
 * Emby request and stream URL is rebuilt from a base address that passed it ([isAllowedBase]).
 */
object EmbyEndpointPolicy {
    /** Normalized base (`scheme://host[:port][/path]`, no trailing slash) or the reason it is refused. */
    fun normalize(address: String, confirmedLocalHttp: Boolean): Result<String> {
        val trimmed = address.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return failure(EmbyConnectError.INVALID_ADDRESS)
        val explicit = schemeOf(trimmed)
        if (explicit == null && "://" in trimmed) return failure(EmbyConnectError.INVALID_ADDRESS)
        if (explicit != null && explicit != "http" && explicit != "https") return failure(EmbyConnectError.INVALID_ADDRESS)
        val uri = runCatching { URI(if (explicit == null) "https://$trimmed" else trimmed) }.getOrNull()
            ?: return failure(EmbyConnectError.INVALID_ADDRESS)
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return failure(EmbyConnectError.INVALID_ADDRESS)
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return failure(EmbyConnectError.INVALID_ADDRESS)
        if (uri.port != -1 && uri.port !in 1..65_535) return failure(EmbyConnectError.INVALID_ADDRESS)
        val path = basePath(uri.rawPath.orEmpty()) ?: return failure(EmbyConnectError.INVALID_ADDRESS)
        val scheme = uri.scheme.lowercase(Locale.ROOT)
        if (scheme == "http") {
            if (!isLocalHost(host)) return failure(EmbyConnectError.HTTP_PUBLIC)
            if (!confirmedLocalHttp) return failure(EmbyConnectError.HTTP_CONFIRM)
        }
        val authority = (if (host.contains(':') && !host.startsWith('[')) "[$host]" else host).lowercase(Locale.ROOT) +
            (if (uri.port == -1) "" else ":${uri.port}")
        return Result.success("$scheme://$authority$path")
    }

    /** True when [address] is an explicit `http://` address on the local network (needs confirmation). */
    fun needsLocalHttpConfirmation(address: String): Boolean =
        normalize(address, confirmedLocalHttp = false).exceptionOrNull().let { it is EmbyConnectException && it.reason == EmbyConnectError.HTTP_CONFIRM }

    /** Re-checks a stored base before use, so an edited or stale record cannot reach a public HTTP host. */
    fun isAllowedBase(base: String): Boolean = normalize(base, confirmedLocalHttp = true).getOrNull() == base

    /** True for a URL with the same scheme, host and effective port as [base]. */
    fun sameOrigin(base: String, url: String): Boolean {
        val a = runCatching { URI(base) }.getOrNull() ?: return false
        val b = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = a.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != b.scheme?.lowercase(Locale.ROOT) || scheme !in setOf("http", "https")) return false
        if (!a.host.equals(b.host, ignoreCase = true) || b.rawUserInfo != null || b.rawFragment != null) return false
        fun port(uri: URI) = if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80
        return port(a) == port(b)
    }

    /**
     * Local network hosts: `localhost`, `*.local`, IPv4 loopback, link-local and RFC 1918 ranges,
     * and IPv6 loopback, link-local and unique-local addresses. Names that merely resolve to a
     * private address are not accepted; only the literal address or an mDNS name is.
     */
    fun isLocalHost(rawHost: String): Boolean {
        val host = rawHost.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT).removeSuffix(".")
        if (host.isEmpty() || '%' in host) return false
        if (host == "localhost") return true
        if (host.length > ".local".length && host.endsWith(".local")) return true
        ipv4(host)?.let { (a, b) ->
            return a == 10 || a == 127 || (a == 169 && b == 254) || (a == 172 && b in 16..31) || (a == 192 && b == 168)
        }
        return isLocalIpv6(host)
    }

    private fun failure(reason: EmbyConnectError): Result<String> = Result.failure(EmbyConnectException(reason))

    private fun schemeOf(value: String): String? {
        val end = value.indexOf("://").takeIf { it > 0 } ?: return null
        val prefix = value.substring(0, end)
        if (!prefix[0].isLetter() || !prefix.all { it.isLetterOrDigit() || it in "+-." }) return null
        return prefix.lowercase(Locale.ROOT)
    }

    /** Drops a trailing slash and an Emby web-app suffix (`/web`, `/web/index.html`); refuses dot segments. */
    private fun basePath(rawPath: String): String? {
        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == "." || it == ".." || it.contains("%2e", ignoreCase = true) }) return null
        val webAt = segments.indexOfFirst { it.equals("web", ignoreCase = true) }
        val kept = if (webAt >= 0) segments.take(webAt) else segments
        return if (kept.isEmpty()) "" else kept.joinToString("/", prefix = "/")
    }

    /** First two octets of a canonical dotted IPv4 literal (no leading zeros), else null. */
    private fun ipv4(host: String): Pair<Int, Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all(Char::isDigit) || (part.length > 1 && part[0] == '0')) return null
            part.toInt().takeIf { it <= 255 } ?: return null
        }
        return octets[0] to octets[1]
    }

    private fun isLocalIpv6(host: String): Boolean {
        if (':' !in host || '.' in host || !host.all { it.isDigit() || it in 'a'..'f' || it == ':' }) return false
        val halves = host.split("::")
        if (halves.size > 2) return false
        fun groups(text: String) = if (text.isEmpty()) emptyList() else text.split(':')
        val head = groups(halves[0])
        val tail = if (halves.size == 2) groups(halves[1]) else emptyList()
        if ((head + tail).any { it.isEmpty() || it.length > 4 }) return false
        val missing = 8 - head.size - tail.size
        if (if (halves.size == 2) missing < 1 else missing != 0) return false
        val words = (head + List(missing) { "0" } + tail).map { it.toInt(16) }
        val loopback = words.dropLast(1).all { it == 0 } && words.last() == 1
        val linkLocal = words[0] and 0xffc0 == 0xfe80
        val uniqueLocal = words[0] and 0xfe00 == 0xfc00
        return loopback || linkLocal || uniqueLocal
    }
}
