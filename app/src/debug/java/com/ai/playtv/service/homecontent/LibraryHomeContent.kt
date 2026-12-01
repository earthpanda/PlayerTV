package com.ai.playtv.service.homecontent

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.ai.playtv.R
import com.ai.playtv.model.bean.domain.library.LibraryCategories
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.bean.domain.source.SourceHistoryEntry
import com.ai.playtv.model.repository.artwork.LibraryCoverRepository
import com.ai.playtv.model.storage.artwork.ArtworkFileStore
import com.ai.playtv.model.storage.artwork.ArtworkSlot
import com.ai.playtv.ui.test.sourceentry.LiveChannelArt
import com.ai.playtv.ui.test.sourceentry.MediaTitle
import com.ai.playtv.ui.test.sourceentry.SourceCardLabel
import com.ai.playtv.ui.test.sourceentry.TitleCoverArt
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug desktop content (docs/feature/gentv-desktop-display.md). For a trusted GenTV with a non-empty
 * library: a `media_row` of the latest unfinished video, the latest watched live channel and the latest
 * used source in the home card styles, then the three shortcuts. Otherwise null, so the service sends
 * the public shortcuts; a host that shows `summary` icons gets them once the icons are supplied.
 *
 * Images are served by [HomeContentImageProvider] under versioned paths; only the exact URIs of the
 * current snapshot are granted to GenTV, and earlier grants are revoked.
 */
class LibraryHomeContent(private val context: Context, private val library: HomeContentLibrary,
    private val artwork: ArtworkFileStore, private val covers: LibraryCoverRepository) {
    private val authority = "${context.packageName}.homecontent"
    private val granted = mutableSetOf<Uri>()
    private val renderLocks = ConcurrentHashMap<String, Any>()
    /**
     * Library reads and missing video covers run here, so a slow first read finishes in the background
     * (warming the stores for the next request) while the caller stops waiting at its budget.
     */
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun snapshot(request: HomeContentRequest): JSONObject? {
        val images = mutableListOf<Uri>()
        val snapshot = if (GenTvHostTrust.isTrusted(context, request.hostUid)) {
            val cards = read(SNAPSHOT_BUDGET_MS) { card(it, request.chinese) }
            if (cards != null && cards.any { it != null }) row(request, cards, images) else null
        } else null
        val result = snapshot ?: if (request.itemIcon && request.shortcuts.all { HomeCardArt.hasIcon(it.id) }) {
            HomeContentService.summary(request.appName, JSONArray().apply {
                request.shortcuts.forEach { shortcut -> put(shortcutItem(request, shortcut, images)) }
            }).put("snapshotId", "playtv-shortcuts-icons-$ART_VERSION")
        } else null
        grant(images)
        return result
    }

    /**
     * The file for a provider read by [uid], or null when the path is unknown, stale or not allowed.
     * Public shortcut images need only the GenTV package; library images need the trusted host.
     */
    fun image(segments: List<String>, uid: Int): File? {
        if (segments.size != 3 || !GenTvHostTrust.isHost(context, uid)) return null
        val (kind, slot, token) = segments
        val shortcut = slot in SHORTCUTS
        return when {
            kind == "icon" && shortcut && token == ART_VERSION -> cached("icon-$slot", token, Bitmap.CompressFormat.PNG) {
                HomeCardArt.icon(context, slot)
            }
            kind == "card" && shortcut && token == ART_VERSION -> cached("card-$slot", token, Bitmap.CompressFormat.JPEG) {
                HomeCardArt.shortcut(context, slot)
            }
            kind == "card" && slot in LIBRARY_SLOTS && GenTvHostTrust.isTrusted(context, uid) -> {
                val card = read(IMAGE_BUDGET_MS) { cards -> card(cards, chinese = false).getOrNull(LIBRARY_SLOTS.indexOf(slot)) } ?: return null
                if (card.token != token) return null // Changed since that snapshot; the next one has the new path.
                cached("card-$slot", token, Bitmap.CompressFormat.JPEG) { render(card) }
            }
            else -> null
        }
    }

    /** One library card: [slot] is its action id; [token] versions its image path. */
    private class Card(val slot: String, val entry: SourceHistoryEntry, val title: String, val subtitle: String,
        val progress: Double?, val token: String, val art: Art)
    private sealed interface Art {
        data class Video(val itemId: String, val name: String, val category: LibraryCategory, val cover: File?) : Art
        data class Channel(val name: String) : Art
        data class Source(val title: String) : Art
    }

    /** Cards in row order; texts in the host's language (an image read needs only the art and token). */
    private suspend fun card(cards: HomeContentLibrary.Cards, chinese: Boolean): List<Card?> {
        val video = cards.video?.let { watched ->
            val cover = artwork.find(watched.entry.id, watched.item.id, ArtworkSlot.SMALL)
            if (cover == null) backgroundScope.launch {
                try { covers.cover(watched.entry.id, watched.item.id) } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* Title card stays; the cover repository logs its misses. */ }
            }
            val left = ((watched.progress.durationMs ?: 0L) - watched.progress.positionMs).coerceAtLeast(0L)
            Card(HomeContentActions.CONTINUE_WATCHING, watched.entry, MediaTitle.label(watched.item.name),
                remaining(left, chinese), watched.progress.ratio?.let { Math.round(it * 1000) / 1000.0 },
                token(HomeContentActions.CONTINUE_WATCHING, watched.entry.id, watched.item.id, watched.item.name, (cover != null).toString()),
                Art.Video(watched.item.id, watched.item.name, LibraryCategories.classify(watched.item), cover))
        }
        val channel = cards.channel?.let { watched ->
            Card(HomeContentActions.RECENT_CHANNEL, watched.entry, watched.item.name,
                if (chinese) "最近看过的直播" else "Recently watched channel", null,
                token(HomeContentActions.RECENT_CHANNEL, watched.entry.id, watched.item.id, watched.item.name),
                Art.Channel(watched.item.name))
        }
        val source = cards.source?.let { entry ->
            val title = sourceTitle(entry)
            val label = SourceCardLabel.parse(title)
            val count = entry.items.size
            Card(HomeContentActions.RECENT_SOURCE, entry, label.name,
                if (chinese) "${label.site} · $count 个内容" else "${label.site} · $count ${if (count == 1) "item" else "items"}",
                null, token(HomeContentActions.RECENT_SOURCE, entry.id, title), Art.Source(title))
        }
        return listOf(video, channel, source)
    }

    private fun row(request: HomeContentRequest, cards: List<Card?>, images: MutableList<Uri>): JSONObject {
        val items = JSONArray()
        cards.filterNotNull().forEach { card ->
            val uri = Uri.parse("content://$authority/card/${card.slot}/${card.token}").also(images::add)
            items.put(JSONObject().put("id", card.slot)
                .put("title", text(card.title, 80, if (request.chinese) "未命名" else "Untitled"))
                .apply { text(card.subtitle, 160, "").takeIf { it.isNotEmpty() }?.let { put("subtitle", it) } }
                .put("image", uri.toString())
                .apply { card.progress?.let { put("progress", it) } }
                .put("activity", request.activity).put("actionId", card.slot))
        }
        request.shortcuts.forEach { shortcut -> items.put(shortcutItem(request, shortcut, images)) }
        return JSONObject().put("protocolMajor", 1)
            .put("snapshotId", "playtv-library-" + token(*cards.map { it?.token.orEmpty() }.toTypedArray()))
            .put("template", "media_row").put("privacy", "personal").put("ttlSeconds", 120)
            // The host already shows the app's name above a media row, so the title names the content.
            .put("title", if (request.chinese) "片库" else "Library").put("items", items)
    }

    /**
     * A shortcut item. A host with `itemIcon` gets the glyph alone and draws its own text card (the same
     * as the empty-library cards); an older host gets the drawn shortcut card as the item image.
     */
    private fun shortcutItem(request: HomeContentRequest, shortcut: HomeShortcut, images: MutableList<Uri>): JSONObject {
        val item = HomeContentService.shortcutItem(shortcut, request.activity)
        return if (request.itemIcon && HomeCardArt.hasIcon(shortcut.id))
            item.put("icon", Uri.parse("content://$authority/icon/${shortcut.id}/$ART_VERSION").also(images::add).toString())
        else item.put("image", Uri.parse("content://$authority/card/${shortcut.id}/$ART_VERSION").also(images::add).toString())
    }

    // The host shows titles under the cover, so the desktop covers carry no labels.
    private fun render(card: Card): Bitmap = when (val art = card.art) {
        is Art.Video -> art.cover?.let(HomeCardArt::cover) ?: TitleCoverArt.render(art.name, context.getString(when (art.category) {
            LibraryCategory.MOVIE -> R.string.s_cover_kicker_movie
            LibraryCategory.SERIES -> R.string.s_cover_kicker_series
            else -> R.string.s_cover_kicker_other
        }), HomeCardArt.WIDTH, HomeCardArt.HEIGHT, includeLabels = false)
        is Art.Channel -> LiveChannelArt.render(art.name, HomeCardArt.WIDTH, HomeCardArt.HEIGHT, includeLabels = false)
        is Art.Source -> HomeCardArt.source(context, art.title)
    }

    /** Reads the library within [budgetMs]; null when it is empty, unreadable or too slow. */
    private fun <T> read(budgetMs: Long, block: suspend (HomeContentLibrary.Cards) -> T): T? {
        // Awaiting a separate job keeps the budget even while the store does blocking database reads.
        val work = backgroundScope.async { library.cards().takeUnless { it.isEmpty }?.let { block(it) } }
        return try {
            runBlocking { withTimeoutOrNull(budgetMs) { work.await() } }
        } catch (cancelled: CancellationException) {
            null
        } catch (error: Exception) {
            Log.w(TAG, "library unavailable: ${error.javaClass.simpleName}")
            null
        }
    }

    /** The rendered image for [name] at [token], drawn once; older versions of the same image are removed. */
    private fun cached(name: String, token: String, format: Bitmap.CompressFormat, draw: () -> Bitmap?): File? =
        synchronized(renderLocks.getOrPut(name) { Any() }) {
            val directory = File(context.cacheDir, "home_content").apply { mkdirs() }
            val extension = if (format == Bitmap.CompressFormat.PNG) "png" else "jpg"
            val file = File(directory, "$name-$token.$extension")
            if (file.isFile) return@synchronized file
            val bitmap = try { draw() } catch (error: RuntimeException) {
                Log.w(TAG, "card render failed: ${error.javaClass.simpleName}"); null
            } ?: return@synchronized null
            val temp = File(directory, "${file.name}.tmp")
            val written = try { temp.outputStream().use { bitmap.compress(format, 90, it) } } finally { bitmap.recycle() }
            if (!written || !temp.renameTo(file)) { temp.delete(); return@synchronized null }
            directory.listFiles { other -> other.name.startsWith("$name-") && other != file }?.forEach { it.delete() }
            file
        }

    /** Grants GenTV read access to exactly [uris]; grants of earlier snapshots are revoked. */
    private fun grant(uris: List<Uri>) = synchronized(granted) {
        (granted - uris.toSet()).forEach {
            context.revokeUriPermission(HomeContentActions.HOST_PACKAGE, it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        uris.forEach { context.grantUriPermission(HomeContentActions.HOST_PACKAGE, it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        granted.clear()
        granted += uris
    }

    private companion object {
        const val TAG = "HomeContent"
        /** The host waits about one second for the snapshot. */
        const val SNAPSHOT_BUDGET_MS = 600L
        /** The host gives each image about two seconds. */
        const val IMAGE_BUDGET_MS = 1_200L
        /** Bumped when a card's drawing changes, so the host sees a new path. */
        const val ART_VERSION = "v3"
        val SHORTCUTS = setOf(HomeContentActions.SHARE_CODE, HomeContentActions.HISTORY, HomeContentActions.SEARCH)
        val LIBRARY_SLOTS = listOf(HomeContentActions.CONTINUE_WATCHING, HomeContentActions.RECENT_CHANNEL,
            HomeContentActions.RECENT_SOURCE)

        /** The library card title of a saved source, as the home page builds it. */
        fun sourceTitle(entry: SourceHistoryEntry): String =
            runCatching { URI(entry.input).let { it.host + it.rawPath.orEmpty() } }.getOrDefault(entry.input)

        fun remaining(leftMs: Long, chinese: Boolean): String {
            val minutes = ((leftMs + 59_999) / 60_000).coerceAtLeast(1)
            val hours = minutes / 60
            val rest = minutes % 60
            return when {
                chinese && hours > 0 -> "继续观看 · 剩余 $hours 小时" + if (rest > 0) " $rest 分钟" else ""
                chinese -> "继续观看 · 剩余 $minutes 分钟"
                hours > 0 -> "Continue · ${hours} h" + (if (rest > 0) " $rest min" else "") + " left"
                else -> "Continue · $minutes min left"
            }
        }

        /** GHCP strings: no control or bidirectional control characters, at most [max] UTF-16 units. */
        fun text(value: String, max: Int, fallback: String): String {
            val clean = value.filterNot { Character.isISOControl(it) || it in '‪'..'‮' || it in '⁦'..'⁩' }.trim()
            var cut = clean.take(max)
            if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) cut = cut.dropLast(1)
            return cut.ifBlank { fallback }
        }

        fun token(vararg parts: String): String = MessageDigest.getInstance("SHA-256")
            .digest((listOf(ART_VERSION) + parts).joinToString("\u0000").toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
    }
}
