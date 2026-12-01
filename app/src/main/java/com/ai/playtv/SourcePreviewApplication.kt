package com.ai.playtv

import com.ai.playtv.model.storage.player.PlayerSettingsStore
import com.ai.playtv.model.storage.playback.PlaybackProgressStore
import com.ai.playtv.di.SourceDiscoveryOwner
import com.ai.playtv.base.storage.AppDirectories
import com.ai.playtv.base.diagnostics.DiagnosticEvent
import com.ai.playtv.base.diagnostics.DiagnosticLevel
import com.ai.playtv.base.diagnostics.DiagnosticLog
import com.ai.playtv.model.storage.source.SourceHistoryStore
import com.ai.playtv.model.storage.artwork.ArtworkFileStore
import com.ai.playtv.support.image.GeneratedImageCache
import com.ai.playtv.ui.sourceentry.LibraryCoverLoader
import com.ai.playtv.model.repository.sourcesearch.SourceSearchIndex
import com.ai.playtv.di.NetworkDependencies
import com.ai.playtv.model.network.service.emby.EmbyService
import com.ai.playtv.model.repository.emby.EmbyLibraryRepository
import com.ai.playtv.model.repository.emby.EmbyRepository
import com.ai.playtv.model.storage.emby.EmbyServerStore
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.network.service.artwork.ArtworkHttpService
import com.ai.playtv.model.network.service.artwork.MediaSampleService
import com.ai.playtv.model.repository.artwork.ArtworkRepository
import com.ai.playtv.model.repository.artwork.LibraryCoverRepository
import com.ai.playtv.model.repository.artwork.SearchArtworkRepository
import com.ai.playtv.model.storage.artwork.AndroidVideoFrameDecoder
import com.ai.playtv.model.storage.artwork.AndroidWebpEncoder
import com.ai.playtv.support.network.NetworkConfig
import android.provider.Settings
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import com.ai.playtv.service.homecontent.HomeContentLibrary
import com.ai.playtv.service.homecontent.HomeContentRequest
import com.ai.playtv.service.homecontent.HomeContentSource
import com.ai.playtv.service.homecontent.LibraryHomeContent
import org.json.JSONObject
import com.ai.playtv.model.storage.smb.SmbServerStore
import com.ai.playtv.model.storage.smb.SmbCredentialStore

/** Composition root for the player and its source library. */
class SourcePreviewApplication : AppApplication(), HomeContentSource {
    val smbServers: SmbServerStore by lazy { SmbServerStore(this) }
    val smbCredentials: SmbCredentialStore by lazy { SmbCredentialStore(this) }
    /** GenTV desktop row (docs/feature/gentv-desktop-display.md); the service calls [snapshot] on its worker thread. */
    val homeContent: LibraryHomeContent by lazy {
        LibraryHomeContent(this, HomeContentLibrary(sourceHistory, playbackProgress), sourceArtwork, libraryCovers)
    }
    override fun snapshot(request: HomeContentRequest): JSONObject? = homeContent.snapshot(request)
    private val historyComponents: Pair<SourceHistoryStore, SourceSearchIndex> by lazy {
        val directories = AppDirectories(this)
        val history = SourceHistoryStore { directories.noBackup("source_history") }
        history to SourceSearchIndex(history) { errorType ->
            DiagnosticLog.write(DiagnosticLevel.WARN,
                DiagnosticEvent("source_search_index", "prepare", "failed", errorType = errorType))
        }
    }
    val sourceHistory: SourceHistoryStore get() = historyComponents.first
    val sourceSearchIndex: SourceSearchIndex get() = historyComponents.second
    val discoveryOwner: SourceDiscoveryOwner by lazy { SourceDiscoveryOwner(sourceHistory) }
    /** Signed-in Emby servers (token only, never the password); app-private, no backup. */
    /** Player preferences kept between player pages (docs/feature/player-settings.md). */
    val playerSettings: PlayerSettingsStore by lazy {
        val directories = AppDirectories(this)
        PlayerSettingsStore { directories.files("player") }
    }
    /** Where saved-source items were last watched, for the GenTV desktop row (docs/feature/gentv-desktop-display.md). */
    val playbackProgress: PlaybackProgressStore by lazy {
        val directories = AppDirectories(this)
        PlaybackProgressStore { directories.noBackup("playback_progress") }
    }
    val embyServers: EmbyServerStore by lazy {
        val directories = AppDirectories(this)
        EmbyServerStore { directories.noBackup("emby") }
    }
    /**
     * Process-lifetime network graph for user Emby servers; requests use absolute server URLs.
     * Cleartext is allowed on this client only, for local-network servers that passed
     * EmbyEndpointPolicy; repositories rebuild every URL from such a checked base.
     * Connection recovery is on because home servers restart and routers drop idle keep-alive
     * connections; resending is safe here: reads are GETs, and a repeated sign-in or PlaybackInfo
     * only creates another token or play session on the server.
     */
    private val embyNetwork: NetworkDependencies by lazy {
        NetworkDependencies(NetworkConfig("https://emby.invalid/".toHttpUrl(), callTimeoutSeconds = 30,
            allowCleartext = true, retryOnConnectionFailure = true))
    }
    private val embyDeviceId: String by lazy {
        Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "playtv-preview"
    }
    val embyRepository: EmbyRepository by lazy {
        EmbyRepository(embyNetwork.service(EmbyService::class.java), embyNetwork.requests, embyDeviceId)
    }
    val embyLibrary: EmbyLibraryRepository by lazy {
        EmbyLibraryRepository(embyNetwork.service(EmbyService::class.java), embyNetwork.requests, embyDeviceId)
    }
    /**
     * Process-lifetime cover pipeline for library cards: channel logos (iptv-org) and frames taken
     * from on-demand videos, cached in [sourceArtwork]. HTTPS only, like source discovery.
     */
    private val coverNetwork: NetworkDependencies by lazy {
        NetworkDependencies(NetworkConfig("https://iptv-org.github.io/".toHttpUrl(), connectTimeoutSeconds = 8,
            readTimeoutSeconds = 20, callTimeoutSeconds = 45))
    }
    val libraryCovers: LibraryCoverRepository by lazy {
        val encoder = AndroidWebpEncoder(512, 512, 1920, 1080, 80)
        val findItem: suspend (String, String) -> ImportedSource? = { historyId, itemId ->
            sourceHistory.find(historyId)?.items?.firstOrNull { it.id == itemId }
        }
        val logos = SearchArtworkRepository(findItem,
            ArtworkRepository(coverNetwork.service(ArtworkHttpService::class.java), cacheChannelIndexes = true),
            sourceArtwork, encoder, 5L * 1024 * 1024)
        LibraryCoverRepository(findItem, logos::small, coverNetwork.service(MediaSampleService::class.java), sourceArtwork,
            encoder, AndroidVideoFrameDecoder(), { File(cacheDir, "cover_samples") },
            onMiss = { reason, errorType ->
                // Expected skips (live, DASH, encrypted, no logo match) are INFO; failed downloads or decodes are WARN.
                val level = if (reason in setOf("live", "dash", "encrypted", "logo", "item")) DiagnosticLevel.INFO else DiagnosticLevel.WARN
                DiagnosticLog.write(level, DiagnosticEvent("library_cover", "make", reason, errorType = errorType))
            })
    }
    private val generatedCoverCache by lazy {
        GeneratedImageCache(File(cacheDir, "generated_card_art"), maxBytes = 32L * 1024 * 1024)
    }

    fun newLibraryCoverLoader() = LibraryCoverLoader(libraryCovers, generatedCoverCache)

    val sourceArtwork: ArtworkFileStore by lazy {
        ArtworkFileStore(File(noBackupFilesDir, "source_artwork"), 5L * 1024 * 1024, 128L * 1024 * 1024)
    }
}
