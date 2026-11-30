package com.ai.playtv.model.repository.emby

import com.ai.playtv.model.bean.net.emby.EmbyMediaSourceDto
import com.ai.playtv.model.bean.net.emby.EmbyPlaybackInfoDto
import com.ai.playtv.model.network.protocol.RequestExecutor
import com.ai.playtv.model.network.service.emby.EmbyService
import java.lang.reflect.Proxy
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyLibraryRepositoryTest {
    private val unusedService = Proxy.newProxyInstance(EmbyService::class.java.classLoader, arrayOf(EmbyService::class.java)) { _, _, _ ->
        error("Not used by these tests")
    } as EmbyService
    private val repository = EmbyLibraryRepository(unusedService, RequestExecutor(), "device-1")
    private val base = "http://192.168.1.20:8096"

    private fun source(id: String = "ms1", direct: Boolean = false, stream: String? = null, transcode: String? = null) =
        EmbyMediaSourceDto(id, "mkv", direct, stream != null, transcode != null, stream, transcode, transcode?.let { "hls" })

    private fun reason(result: Result<String>) = (result.exceptionOrNull() as? EmbyBrowseException)?.reason

    @Test fun directPlayIsPreferredAndCarriesSessionAndKey() {
        val url = repository.choose(base, "item1", "tok", EmbyPlaybackInfoDto(
            listOf(source(direct = true, transcode = "/videos/item1/master.m3u8?x=1")), "ps1", null)).getOrThrow().toHttpUrl()
        assertEquals("/Videos/item1/stream", url.encodedPath)
        assertEquals("true", url.queryParameter("Static"))
        assertEquals("ms1", url.queryParameter("MediaSourceId"))
        assertEquals("ps1", url.queryParameter("PlaySessionId"))
        assertEquals("device-1", url.queryParameter("DeviceId"))
        assertEquals("tok", url.queryParameter("api_key"))
    }

    @Test fun directPlayNeedsAPlaySessionThenFallsBackToHls() {
        val url = repository.choose(base, "item1", "tok", EmbyPlaybackInfoDto(
            listOf(source(direct = true, transcode = "/videos/item1/master.m3u8?api_key=old&X-Emby-Token=old&AudioStreamIndex=1")),
            null, null)).getOrThrow().toHttpUrl()
        assertEquals("/videos/item1/master.m3u8", url.encodedPath)
        assertEquals(listOf("tok"), url.queryParameterValues("api_key"))
        assertNull(url.queryParameter("X-Emby-Token"))
        assertEquals("1", url.queryParameter("AudioStreamIndex"))
    }

    @Test fun serverUrlsKeepTheBasePathAndOrigin() {
        val proxied = "https://media.example.com/emby"
        assertEquals("https://media.example.com/emby/videos/1/stream.mkv?Static=true&api_key=tok",
            repository.serverUrl(proxied, "/videos/1/stream.mkv?Static=true", "tok"))
        assertEquals("https://media.example.com/emby/videos/1/stream.mkv?api_key=tok",
            repository.serverUrl(proxied, "/emby/videos/1/stream.mkv", "tok"))
        assertNull(repository.serverUrl(proxied, "https://other.example.com/emby/videos/1", "tok"))
        assertNull(repository.serverUrl(proxied, "/videos/../../admin", "tok"))
        assertNull(repository.serverUrl(proxied, "/videos/%2e%2e/admin", "tok"))
        assertNull(repository.serverUrl(proxied, "https://u:p@media.example.com/emby/videos/1", "tok"))
    }

    @Test fun serverErrorsAndEmptyAnswersAreNoStream() {
        assertEquals(EmbyBrowseError.NO_STREAM, reason(repository.choose(base, "i", "t", EmbyPlaybackInfoDto(listOf(source()), "ps", null))))
        assertEquals(EmbyBrowseError.NO_STREAM, reason(repository.choose(base, "i", "t", EmbyPlaybackInfoDto(null, "ps", "NoCompatibleStream"))))
        assertEquals(EmbyBrowseError.SIGNED_OUT, reason(repository.choose(base, "i", "t", EmbyPlaybackInfoDto(null, "ps", "NotAllowed"))))
    }

    @Test fun profileLeavesUnverifiedAudioToTheServer() {
        val profile = EmbyLibraryRepository.playbackRequest("u").deviceProfile
        assertTrue(profile.directPlayProfiles.none { "ac3" in it.audioCodec || "dts" in it.audioCodec })
        assertEquals("hls", profile.transcodingProfiles.single().protocol)
    }
}
