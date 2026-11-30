package com.ai.playtv.model.manager.source

import com.ai.playtv.model.repository.source.SourceRules
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Receives source addresses from a phone browser on the local network while the TV's
 * "Add source" page is visible. One instance per visible page; the owner calls [close] when the
 * page leaves or is destroyed. See docs/feature/source-library.md (局域网提交).
 *
 * The served page embeds a per-instance session token that every submission must return; the
 * random port is only for a short address. Requests must name the displayed host, which keeps
 * other sites in the phone's browser from posting here. One client is handled at a time, with a
 * bounded body and read time. Submitted addresses are checked by [SourceRules.checkedUrl] before
 * [onReceived] is called on the worker thread; the receiver keeps waiting for further submissions.
 *
 * Typical use: `LanSourceReceiver.open(pageTemplate) { url -> ... }?.also { it.start() }`.
 */
class LanSourceReceiver private constructor(
    private val server: ServerSocket,
    address: String,
    pageTemplate: String,
    private val onReceived: (String) -> Unit,
) : Closeable {
    private val token = UUID.randomUUID().toString()
    private val page = pageTemplate.replace(TOKEN_PLACEHOLDER, token).toByteArray(Charsets.UTF_8)
    /** `ip:port` as shown on screen and expected in the Host header. */
    val host: String = "$address:${server.localPort}"
    val url: String get() = "http://$host"
    @Volatile private var closed = false
    @Volatile private var client: Socket? = null

    fun start() {
        Thread(::serve, "playtv-lan-source-receiver").apply { isDaemon = true }.start()
    }

    private fun serve() {
        while (!closed) {
            try {
                server.accept().use { socket ->
                    client = socket
                    if (!closed) handle(socket)?.let(onReceived)
                }
            } catch (_: IOException) {
                // A dropped or malformed client does not stop the page from waiting.
            } finally {
                client = null
            }
        }
    }

    private fun handle(socket: Socket): String? {
        val input = boundedInput(socket)
        val output = socket.getOutputStream()
        val request = line(input).split(" ")
        if (request.size != 3 || !request[2].startsWith("HTTP/1.")) return reply(output, 400, "request")
        val headers = headers(input)
        val origin = headers["origin"]
        if (!host.equals(headers["host"], ignoreCase = true) || (origin != null && !url.equals(origin, ignoreCase = true))) {
            return reply(output, 403, "session")
        }
        if (request[0] == "GET" && request[1] == "/") {
            reply(output, 200, page, "text/html; charset=UTF-8")
            return null
        }
        if (request[0] != "POST" || request[1] != "/submit") return reply(output, 404, "request")
        val form = try { form(input, headers) } catch (_: IllegalArgumentException) { return reply(output, 400, "request") }
        if (form["token"] != token) return reply(output, 403, "session")
        val checked = runCatching { SourceRules.checkedUrl(form["url"].orEmpty().trim()).toString() }.getOrNull()
            ?: return reply(output, 400, "url")
        if (closed) return null
        // The TV acts on the address even if the browser disconnects before reading the reply.
        runCatching { reply(output, 200, "ok") }
        return checked
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        client?.let { runCatching { it.close() } }
    }

    companion object {
        const val TOKEN_PLACEHOLDER = "__SESSION_TOKEN__"
        private const val MAX_BODY = 16 * 1024
        private const val MAX_LINE = 2048
        private const val MAX_HEADERS = 8192
        private const val READ_TIMEOUT_MS = 5_000L
        private const val REQUEST_TIMEOUT_MS = 10_000L
        private const val FIRST_PORT = 2000
        private const val LAST_PORT = 9999

        /** Null when the TV has no private IPv4 address or no port could be bound. */
        fun open(pageTemplate: String, onReceived: (String) -> Unit): LanSourceReceiver? {
            val address = localAddress() ?: return null
            val server = bindShortPort() ?: return null
            return LanSourceReceiver(server, address, pageTemplate, onReceived)
        }

        /** Prefers Wi-Fi/Ethernet private IPv4; skips loopback, VPN and cellular interfaces. */
        fun localAddress(): String? = try {
            var fallback: String? = null
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { network ->
                val name = network.name.lowercase(Locale.ROOT)
                if (!network.isUp || network.isLoopback || name.startsWith("tun") || name.startsWith("ppp") ||
                    name.startsWith("rmnet")) return@forEach
                network.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.forEach {
                    if (name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en")) return it.hostAddress
                    if (fallback == null) fallback = it.hostAddress
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }

        /** A port in 2000–9999 keeps the typed address short; any free port otherwise. */
        private fun bindShortPort(): ServerSocket? {
            repeat(32) {
                runCatching { return ServerSocket(Random.nextInt(FIRST_PORT, LAST_PORT + 1), 4, null as InetAddress?) }
            }
            return runCatching { ServerSocket(0, 4) }.getOrNull()
        }

        private fun boundedInput(socket: Socket): InputStream {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REQUEST_TIMEOUT_MS)
            return BufferedInputStream(object : FilterInputStream(socket.getInputStream()) {
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) throw SocketTimeoutException("Request timed out")
                    socket.soTimeout = minOf(READ_TIMEOUT_MS, TimeUnit.NANOSECONDS.toMillis(remaining) + 1).toInt()
                    return super.read(bytes, offset, length)
                }
            })
        }

        private fun headers(input: InputStream): Map<String, String> {
            val headers = HashMap<String, String>()
            var budget = MAX_HEADERS
            while (budget > 0) {
                val header = line(input)
                budget -= header.length + 2
                if (header.isEmpty()) return headers
                val colon = header.indexOf(':')
                if (colon <= 0 || headers.put(header.substring(0, colon).lowercase(Locale.ROOT),
                        header.substring(colon + 1).trim()) != null) break
            }
            throw IOException("Invalid HTTP headers")
        }

        private fun form(input: InputStream, headers: Map<String, String>): Map<String, String> {
            val type = headers["content-type"]?.substringBefore(';')?.trim()
            require(type.equals("application/x-www-form-urlencoded", ignoreCase = true) && "transfer-encoding" !in headers)
            val size = headers["content-length"]?.toIntOrNull() ?: throw IllegalArgumentException()
            require(size in 1..MAX_BODY)
            val body = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val count = input.read(body, offset, size - offset)
                if (count < 0) throw IOException("Incomplete form")
                offset += count
            }
            val fields = HashMap<String, String>()
            String(body, Charsets.UTF_8).split('&').forEach { field ->
                val equals = field.indexOf('=')
                require(equals > 0)
                val key = URLDecoder.decode(field.substring(0, equals), "UTF-8")
                require(fields.put(key, URLDecoder.decode(field.substring(equals + 1), "UTF-8")) == null)
            }
            return fields
        }

        private fun line(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            while (bytes.size() < MAX_LINE) {
                val next = input.read()
                if (next < 0 || next > 127 || next == 0) break
                if (next == '\n'.code) return bytes.toString("US-ASCII").removeSuffix("\r")
                bytes.write(next)
            }
            throw IOException("Invalid HTTP line")
        }

        private fun reply(output: OutputStream, status: Int, body: String): String? {
            reply(output, status, body.toByteArray(Charsets.UTF_8), "text/plain; charset=UTF-8")
            return null
        }

        private fun reply(output: OutputStream, status: Int, body: ByteArray, type: String) {
            val headers = "HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: $type" +
                "\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff" +
                "\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; " +
                "connect-src 'self'; form-action 'self'; frame-ancestors 'none'\r\nConnection: close\r\n\r\n"
            output.write(headers.toByteArray(Charsets.UTF_8))
            output.write(body)
            output.flush()
        }
    }
}
