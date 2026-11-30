package com.ai.playtv.model.repository.emby

import com.ai.playtv.model.bean.domain.emby.EmbyItem
import com.ai.playtv.model.bean.domain.emby.EmbyItemType
import com.ai.playtv.model.bean.domain.emby.EmbyLibrary
import com.ai.playtv.model.bean.domain.emby.EmbyPage
import com.ai.playtv.model.bean.domain.emby.EmbyServer
import com.ai.playtv.model.bean.net.emby.EmbyDeviceProfileDto
import com.ai.playtv.model.bean.net.emby.EmbyDirectPlayProfileDto
import com.ai.playtv.model.bean.net.emby.EmbyItemDto
import com.ai.playtv.model.bean.net.emby.EmbyMediaSourceDto
import com.ai.playtv.model.bean.net.emby.EmbyPlaybackInfoDto
import com.ai.playtv.model.bean.net.emby.EmbyPlaybackInfoRequestDto
import com.ai.playtv.model.bean.net.emby.EmbyTranscodingProfileDto
import com.ai.playtv.model.network.error.RepositoryFailure
import com.ai.playtv.model.network.protocol.RequestExecutor
import com.ai.playtv.model.network.service.emby.EmbyService
import com.ai.playtv.support.network.error.NetworkFailure
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Why browsing or playback preparation failed, for the page to explain. */
enum class EmbyBrowseError { SIGNED_OUT, UNREACHABLE, NOT_FOUND, NO_STREAM, BAD_RESPONSE }

class EmbyBrowseException(val reason: EmbyBrowseError) : Exception(reason.name)

/**
 * Reads a signed-in server's libraries, items, seasons and episodes, loads posters, and asks the
 * server for a playable stream (`PlaybackInfo`). See docs/feature/source-library.md (Emby 浏览与播放).
 *
 * Every URL is built from the stored server base, which must still pass [EmbyEndpointPolicy];
 * stream URLs the server returns must have the same origin. API calls carry the token in a header.
 * Stream URLs carry it as `api_key` because the player cannot send request headers, so callers
 * must not log or persist them.
 */
class EmbyLibraryRepository(private val service: EmbyService, private val requests: RequestExecutor,
    private val deviceId: String) {

    suspend fun libraries(server: EmbyServer): Result<List<EmbyLibrary>> = call(server) { base ->
        service.items("$base/Users/${segment(server.userId)}/Views", server.token)
    }.map { dto ->
        dto.items.orEmpty().mapNotNull { item ->
            val id = item.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val type = item.collectionType?.lowercase(Locale.ROOT)
            if (type != null && type !in BROWSABLE_COLLECTIONS) return@mapNotNull null
            EmbyLibrary(id, item.name?.takeIf { it.isNotBlank() } ?: id, type)
        }
    }

    /** Movies, series and videos anywhere below [library], by name, [limit] at a time. */
    suspend fun items(server: EmbyServer, library: EmbyLibrary, startIndex: Int, limit: Int = PAGE_SIZE): Result<EmbyPage> =
        call(server) { base ->
            service.items("$base/Users/${segment(server.userId)}/Items", server.token, mapOf(
                "ParentId" to library.id, "Recursive" to "true", "IncludeItemTypes" to includeTypes(library.collectionType),
                "SortBy" to "SortName", "SortOrder" to "Ascending", "StartIndex" to startIndex.coerceAtLeast(0).toString(),
                "Limit" to limit.coerceIn(1, PAGE_SIZE).toString(), "Fields" to "ProductionYear",
                "EnableImageTypes" to "Primary", "ImageTypeLimit" to "1",
            ))
        }.map { dto ->
            val items = dto.items.orEmpty().mapNotNull(::toItem)
            EmbyPage(items, dto.totalRecordCount ?: (startIndex + items.size))
        }

    suspend fun seasons(server: EmbyServer, seriesId: String): Result<List<EmbyItem>> = call(server) { base ->
        service.items("$base/Shows/${segment(seriesId)}/Seasons", server.token,
            mapOf("UserId" to server.userId, "EnableImageTypes" to "Primary", "ImageTypeLimit" to "1"))
    }.map { dto -> dto.items.orEmpty().mapNotNull(::toItem).filter { it.type == EmbyItemType.SEASON } }

    /** Episodes of one season, or of the whole series when [seasonId] is null; at most [MAX_EPISODES]. */
    suspend fun episodes(server: EmbyServer, seriesId: String, seasonId: String?): Result<List<EmbyItem>> = call(server) { base ->
        service.items("$base/Shows/${segment(seriesId)}/Episodes", server.token, buildMap {
            put("UserId", server.userId)
            seasonId?.let { put("SeasonId", it) }
            put("Fields", "ProductionYear")
            put("EnableImageTypes", "Primary")
            put("ImageTypeLimit", "1")
            put("Limit", MAX_EPISODES.toString())
        })
    }.map { dto -> dto.items.orEmpty().mapNotNull(::toItem).filter { it.type == EmbyItemType.EPISODE } }

    /** Primary image bytes, at most [MAX_IMAGE_BYTES]; null when the item has no poster. */
    suspend fun poster(server: EmbyServer, item: EmbyItem, maxWidth: Int): Result<ByteArray?> {
        val tag = item.imageTag ?: return Result.success(null)
        val base = checkedBase(server).getOrElse { return Result.failure(it) }
        val url = base.toHttpUrl().newBuilder().addPathSegment("Items").addPathSegment(item.id).addPathSegment("Images")
            .addPathSegment("Primary").addQueryParameter("maxWidth", maxWidth.coerceIn(64, 1280).toString())
            .addQueryParameter("tag", tag).addQueryParameter("quality", "90").build().toString()
        return requests.execute({
            val response = service.image(url, server.token)
            val body = response.body()
            if (!response.isSuccessful || body == null) {
                response.errorBody()?.close()
                body?.close()
                throw retrofit2.HttpException(response)
            }
            body.use {
                if (it.contentLength() > MAX_IMAGE_BYTES) throw IOException("Poster exceeds limit")
                withContext(Dispatchers.IO) {
                    val bytes = it.byteStream().readNBytesCompat(MAX_IMAGE_BYTES + 1)
                    if (bytes.size > MAX_IMAGE_BYTES) throw IOException("Poster exceeds limit")
                    bytes
                }
            }
        }) { it as ByteArray? }.recoverCatching { throw browseFailure(it) }
    }

    /**
     * Asks the server how to play [itemId] on this TV and returns the stream URL: direct play of the
     * original file first, then the server's direct-stream (remux) URL, then its HLS transcode.
     * Fresh per attempt, because the play session it names expires.
     */
    suspend fun streamUrl(server: EmbyServer, itemId: String): Result<String> {
        val base = checkedBase(server).getOrElse { return Result.failure(it) }
        val info = call(server) {
            service.playbackInfo("$it/Items/${segment(itemId)}/PlaybackInfo", server.token, authorization(server.token),
                mapOf("UserId" to server.userId), playbackRequest(server.userId))
        }.getOrElse { return Result.failure(it) }
        return choose(base, itemId, server.token, info)
    }

    internal fun choose(base: String, itemId: String, token: String, info: EmbyPlaybackInfoDto): Result<String> {
        val error = info.errorCode?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (error.isNotEmpty()) return failure(if (error == "notallowed") EmbyBrowseError.SIGNED_OUT else EmbyBrowseError.NO_STREAM)
        val session = info.playSessionId?.trim()?.takeIf { it.isNotEmpty() }
        val sources = info.mediaSources.orEmpty().filter { !it.id.isNullOrBlank() }
        val url = sources.firstNotNullOfOrNull { directPlay(base, itemId, token, it, session) }
            ?: sources.firstNotNullOfOrNull { source ->
                source.directStreamUrl?.takeIf { source.supportsDirectStream == true }?.let { serverUrl(base, it, token) }
            }
            ?: sources.firstNotNullOfOrNull { source ->
                source.transcodingUrl?.takeIf {
                    source.supportsTranscoding == true && source.transcodingSubProtocol.equals("hls", ignoreCase = true)
                }?.let { serverUrl(base, it, token) }
            }
        return url?.let { Result.success(it) } ?: failure(EmbyBrowseError.NO_STREAM)
    }

    private fun directPlay(base: String, itemId: String, token: String, source: EmbyMediaSourceDto, session: String?): String? {
        if (source.supportsDirectPlay != true || session == null) return null
        return base.toHttpUrl().newBuilder().addPathSegment("Videos").addPathSegment(itemId).addPathSegment("stream")
            .addQueryParameter("Static", "true").addQueryParameter("MediaSourceId", source.id)
            .addQueryParameter("DeviceId", deviceId).addQueryParameter("PlaySessionId", session)
            .addQueryParameter("api_key", token).build().toString()
    }

    /**
     * Resolves a server-provided relative or absolute URL against [base] (keeping a reverse-proxy
     * base path), refuses dot segments, credentials, fragments and other origins, removes any
     * credential parameters the server added and appends this session's `api_key`.
     */
    internal fun serverUrl(base: String, raw: String, token: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || '#' in trimmed || hasDotSegment(trimmed.substringBefore('?'))) return null
        val baseUrl = base.toHttpUrl()
        val resolved: HttpUrl = if ("://" in trimmed) trimmed.toHttpUrlOrNull() ?: return null else {
            val path = trimmed.substringBefore('?')
            val query = trimmed.substringAfter('?', "").takeIf { '?' in trimmed }
            val basePath = baseUrl.encodedPath.trimEnd('/')
            val absolutePath = when {
                basePath.isNotEmpty() && (path == basePath || path.startsWith("$basePath/")) -> path
                else -> basePath + "/" + path.trimStart('/')
            }
            (baseUrl.newBuilder().encodedPath(absolutePath).encodedQuery(query).build())
        }
        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
        if (!EmbyEndpointPolicy.sameOrigin(base, resolved.toString())) return null
        val builder = resolved.newBuilder()
        resolved.queryParameterNames.filter(::isCredentialName).forEach { builder.removeAllQueryParameters(it) }
        return builder.addQueryParameter("api_key", token).build().toString()
    }

    private suspend fun <D> call(server: EmbyServer, request: suspend (base: String) -> D): Result<D> {
        val base = checkedBase(server).getOrElse { return Result.failure(it) }
        return requests.execute({ request(base) }) { it }.recoverCatching { throw browseFailure(it) }
    }

    private fun checkedBase(server: EmbyServer): Result<String> =
        if (EmbyEndpointPolicy.isAllowedBase(server.url)) Result.success(server.url) else failure(EmbyBrowseError.BAD_RESPONSE)

    private fun authorization(token: String): String =
        "MediaBrowser Client=\"PlayTV\", Device=\"Android TV\", DeviceId=\"${deviceId.filter { it.isLetterOrDigit() || it in "-_." }}\", " +
            "Version=\"0.1\", Token=\"${token.filter { it.isLetterOrDigit() || it in "-_." }}\""

    private fun toItem(dto: EmbyItemDto): EmbyItem? {
        val id = dto.id?.takeIf { it.isNotBlank() } ?: return null
        val type = when (dto.type?.lowercase(Locale.ROOT)) {
            "movie" -> EmbyItemType.MOVIE
            "series" -> EmbyItemType.SERIES
            "season" -> EmbyItemType.SEASON
            "episode" -> EmbyItemType.EPISODE
            "video", "musicvideo" -> EmbyItemType.VIDEO
            "folder", "collectionfolder" -> EmbyItemType.FOLDER
            else -> EmbyItemType.OTHER
        }
        return EmbyItem(id, dto.name?.takeIf { it.isNotBlank() } ?: id, type, dto.productionYear, dto.indexNumber,
            dto.parentIndexNumber, dto.runTimeTicks?.takeIf { it > 0 }?.div(10_000), dto.imageTags?.get("Primary"))
    }

    companion object {
        const val PAGE_SIZE = 60
        const val MAX_EPISODES = 500
        private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
        private val BROWSABLE_COLLECTIONS = setOf("movies", "tvshows", "homevideos", "mixed", "musicvideos")

        private fun includeTypes(collectionType: String?): String = when (collectionType) {
            "movies" -> "Movie"
            "tvshows" -> "Series"
            "musicvideos" -> "MusicVideo"
            else -> "Movie,Series,Video"
        }

        private fun segment(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun failure(reason: EmbyBrowseError): Result<Nothing> = Result.failure(EmbyBrowseException(reason))

        private fun browseFailure(failure: Throwable): Throwable = when (failure) {
            is EmbyBrowseException -> failure
            is NetworkFailure.Http -> EmbyBrowseException(when (failure.statusCode) {
                401, 403 -> EmbyBrowseError.SIGNED_OUT
                404 -> EmbyBrowseError.NOT_FOUND
                else -> EmbyBrowseError.BAD_RESPONSE
            })
            is NetworkFailure.Timeout, is NetworkFailure.Transport -> EmbyBrowseException(EmbyBrowseError.UNREACHABLE)
            is RepositoryFailure, is NetworkFailure -> EmbyBrowseException(EmbyBrowseError.BAD_RESPONSE)
            else -> failure
        }

        private fun hasDotSegment(path: String): Boolean {
            var current = path
            repeat(4) {
                if (current.replace('\\', '/').split('/').any { it == "." || it == ".." }) return true
                val decoded = runCatching { java.net.URLDecoder.decode(current.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return true
                if (decoded == current) return false
                current = decoded
            }
            return true
        }

        private fun isCredentialName(name: String): Boolean {
            val normalized = name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
            return normalized in setOf("token", "authorization", "authentication") || normalized.endsWith("apikey") ||
                normalized.endsWith("accesstoken") || normalized.endsWith("authtoken") ||
                ((normalized.startsWith("xemby") || normalized.startsWith("mediabrowser")) &&
                    (normalized.contains("authorization") || normalized.endsWith("token")))
        }

        /**
         * What this TV build plays directly. Conservative on audio (no AC-3/E-AC-3/DTS until verified on
         * target devices), so the server remuxes or transcodes those instead of handing over a file
         * that would fail. Fallback is HLS with H.264 + AAC stereo.
         */
        internal fun playbackRequest(userId: String) = EmbyPlaybackInfoRequestDto(
            userId = userId, maxStreamingBitrate = MAX_BITRATE, startTimeTicks = 0, maxAudioChannels = 6,
            enableDirectPlay = true, enableDirectStream = true, enableTranscoding = true,
            deviceProfile = EmbyDeviceProfileDto(
                name = "PlayTV Android TV", maxStreamingBitrate = MAX_BITRATE,
                directPlayProfiles = listOf(
                    EmbyDirectPlayProfileDto("mp4,m4v,mov", "h264,hevc,av1,mpeg4", "aac,mp3,flac,opus", "Video"),
                    EmbyDirectPlayProfileDto("mkv,webm", "h264,hevc,vp8,vp9,av1,mpeg4", "aac,mp3,flac,opus,vorbis", "Video"),
                    EmbyDirectPlayProfileDto("ts,mpegts,m2ts", "h264,hevc,mpeg2video", "aac,mp3", "Video"),
                    EmbyDirectPlayProfileDto("ogg,ogv", "theora,vp8", "vorbis,opus", "Video"),
                ),
                transcodingProfiles = listOf(EmbyTranscodingProfileDto("ts", "Video", "h264", "aac", "hls", "Streaming", "2", 1, true)),
                subtitleProfiles = emptyList(),
            ),
        )

        private const val MAX_BITRATE = 120_000_000L

        private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (output.size() < limit) {
                val count = read(buffer, 0, minOf(buffer.size, limit - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }
}
