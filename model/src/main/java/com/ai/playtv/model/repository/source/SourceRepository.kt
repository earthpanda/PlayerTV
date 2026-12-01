package com.ai.playtv.model.repository.source

import com.ai.playtv.model.bean.domain.source.*
import com.ai.playtv.model.network.service.source.GithubSourceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.net.URI
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Page-scoped, bounded discovery. Results are candidates, not playback guarantees. */
class SourceRepository(private val service: GithubSourceService) {
    private companion object { val README_FOLDER = listOf("README.md") }
    private val maxText = 1024 * 1024
    private val maxItems = MAX_IMPORTED_SOURCES
    private val maxMarkdown = 12

    private class DiscoveryProxy : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<DiscoveryProxy>
        val mutex = Mutex()
        var prefix: String? = null // null = not selected; empty = direct access
    }

    suspend fun discover(input: String, onUpdate: suspend (SourceDiscovery) -> Unit = {}): SourceDiscovery {
        val selection = coroutineContext[DiscoveryProxy] ?: DiscoveryProxy()
        return withContext(selection) { discoverInSession(input, onUpdate) }
    }

    private suspend fun discoverInSession(input: String, onUpdate: suspend (SourceDiscovery) -> Unit): SourceDiscovery {
        val uri = SourceRules.checkedUrl(input)
        val parts = uri.path.trim('/').split('/').filter { it.isNotEmpty() }
        if (uri.host.equals("github.com", true) && parts.size == 2) return repository(parts[0], parts[1].removeSuffix(".git"), onUpdate)
        if (uri.host.equals("github.com", true) && parts.size >= 3 && parts[2] == "tree") throw IOException("Directory URLs are not supported")
        val origin = if (uri.host.equals("github.com", true) || uri.host.equals("raw.githubusercontent.com", true)) SourceOrigin.GITHUB_FILE else SourceOrigin.NETWORK
        if (ReferenceKind.CLOUD_SHARE in SourceRules.referenceKinds(uri.toString())) return SourceDiscovery(origin, emptyList(), references = setOf(ReferenceKind.CLOUD_SHARE)).also { onUpdate(it) }
        val normalized = normalizeGithubFile(uri)
        val fetched = fetch(normalized, true)
        val content = fetched.text
        if (SourceRules.isJson(uri.path.orEmpty()) || fetched.isJson) {
            val items = mutableListOf<ImportedSource>()
            val urls = mutableSetOf<String>()
            lateinit var scanner: JsonScanner
            scanner = JsonScanner({ it }, { items.size >= maxItems }) { batch ->
                var changed = false
                var clipped = false
                for (source in batch) {
                    if (source.url in urls) {
                        val index = items.indexOfFirst { it.url == source.url }
                        if (index >= 0) {
                            val merged = items[index].withMissingMetadataFrom(source)
                            if (merged != items[index]) { items[index] = merged; changed = true }
                        }
                        continue
                    }
                    if (items.size >= maxItems) { clipped = true; continue }
                    urls.add(source.url); items.add(source); changed = true
                }
                if (changed) onUpdate(bounded(origin, items, scanner.partial || clipped, emptySet()))
                clipped
            }
            scanner.scan(normalized, initial = fetched, required = true)
            return bounded(origin, items, scanner.partial, emptySet(), emptyVerified = scanner.recognized && !scanner.partial).also { onUpdate(it) }
        }
        val type = if (fetched.isHtml) SourceKind.UNKNOWN else content?.let(SourceRules::kind) ?: SourceKind.UNKNOWN
        val playlist = if (!fetched.isHtml && type == SourceKind.UNKNOWN && content != null &&
            (content.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U", true) || uri.path.endsWith(".m3u", true) || uri.path.endsWith(".m3u8", true) || uri.path.endsWith(".txt", true)))
            SourceRules.playlist(URI(fetched.finalUrl), if (fetched.truncated) content.substringBeforeLast('\n', "") else content,
                uri.path.endsWith(".txt", true)) else null
        val items = when {
            type != SourceKind.UNKNOWN -> listOf(item(normalized, type))
            playlist != null -> playlist.items
            content != null && SourceRules.isMarkdown(uri.path) -> SourceRules.markdownLinks(content, URI(fetched.finalUrl)).map { item(it, SourceKind.UNKNOWN) }
            content != null -> emptyList()
            else -> listOf(item(normalized, if (SourceRules.candidate(uri.path)) SourceKind.MEDIA else SourceKind.UNKNOWN))
        }
        val references = when {
            fetched.isHtml -> setOf(ReferenceKind.WEBSITE)
            content != null && SourceRules.isMarkdown(uri.path) -> SourceRules.referenceKinds(content)
            else -> emptySet()
        }
        if (content != null && SourceRules.isMarkdown(uri.path)) {
            val jsonLinks = SourceRules.markdownJsonLinks(content, URI(fetched.finalUrl))
            if (jsonLinks.isNotEmpty()) {
                val initial = bounded(origin, items, items.size > maxItems || fetched.truncated, references)
                val found = initial.items.toMutableList()
                val urls = found.mapTo(mutableSetOf()) { it.url }
                lateinit var scanner: JsonScanner
                scanner = JsonScanner({ it }, { found.size >= maxItems }) { batch ->
                    var changed = false
                    var clipped = false
                    for (source in batch) {
                        if (source.url in urls) {
                            val index = found.indexOfFirst { it.url == source.url }
                            if (index >= 0) {
                                val merged = found[index].withMissingMetadataFrom(source)
                                if (merged != found[index]) { found[index] = merged; changed = true }
                            }
                            continue
                        }
                        if (found.size >= maxItems) { clipped = true; continue }
                        urls.add(source.url); found.add(source); changed = true
                    }
                    if (changed) onUpdate(bounded(origin, found, initial.partial || scanner.partial || clipped, references))
                    clipped
                }
                if (found.isNotEmpty()) onUpdate(initial)
                for (link in jsonLinks) scanner.scan(link, folder = listOf(fileName(link)))
                return bounded(origin, found, initial.partial || scanner.partial, references).also { onUpdate(it) }
            }
        }
        val verifiedEmpty = playlist != null && !fetched.isHtml && !fetched.truncated && !playlist.skipped &&
            content?.trimStart('\uFEFF', ' ', '\n', '\r', '\t')?.startsWith("#EXTM3U", true) == true
        return bounded(origin, items, items.size > maxItems || fetched.truncated || playlist?.skipped == true,
            references, emptyVerified = verifiedEmpty).also { onUpdate(it) }
    }

    /** Resolve redirects again at selection time so temporary signed targets are not saved. */
    suspend fun playbackUrl(url: String): String = fetch(SourceRules.checkedUrl(url).toString(), false).finalUrl

    /**
     * Opens [url] once and closes it unread. Returns normally when the server answered with any status;
     * throws the transport failure when no connection was made.
     */
    suspend fun probe(url: String) {
        val response = service.content(SourceRules.checkedUrl(url).toString())
        withContext(NonCancellable + Dispatchers.IO) { response.body()?.close(); response.errorBody()?.close() }
    }

    /** Ordered discovery: raw README, repository API, then the rendered README article. */
    private suspend fun repository(owner: String, repo: String, onUpdate: suspend (SourceDiscovery) -> Unit,
        followLinks: Boolean = true): SourceDiscovery {
        require(owner.matches(Regex("[A-Za-z0-9_.-]+")) && repo.matches(Regex("[A-Za-z0-9_.-]+")))
        val rawRoot = "https://raw.githubusercontent.com/".toHttpUrl().newBuilder()
            .addPathSegment(owner).addPathSegment(repo).build().toString().trimEnd('/') + "/"
        var branch: String? = null
        val results = mutableListOf<ImportedSource>()
        val resultKeys = mutableSetOf<String>()
        val references = mutableSetOf<ReferenceKind>()
        val scannedDocuments = mutableListOf<String>()
        val scannedLists = mutableListOf<String>()
        val scannedTransport = mutableListOf<String>()
        val linkedPages = mutableListOf<String>()
        var scanningLinkedPages = false
        var rootListCount = 0
        var linkedListCount = 0
        var partial = false
        var rateLimited = false
        var verifiedEmpty = false
        var apiFailure: Exception? = null

        fun raw(ref: String, path: String): String {
            val builder = "https://raw.githubusercontent.com/".toHttpUrl().newBuilder()
                .addPathSegment(owner).addPathSegment(repo).addPathSegment(ref)
            path.split('/').forEach { builder.addPathSegment(it) }
            return builder.build().toString()
        }
        // HEAD and the API-reported default branch refer to the same repository snapshot.
        fun canonical(url: String): String {
            val prefixes = listOfNotNull("HEAD", branch).map { raw(it, "") }
            val prefix = prefixes.firstOrNull { url.startsWith(it) } ?: return url
            return rawRoot + "<default>/" + url.removePrefix(prefix)
        }
        fun seen(url: String, existing: List<String>): Boolean = existing.any { canonical(it) == canonical(url) }
        /** Path of [url] inside this repository (any ref), or null when it points elsewhere. */
        fun repoPath(url: String): List<String>? {
            val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
            val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            val refStart = when {
                uri.host.equals("raw.githubusercontent.com", true) -> 2
                uri.host.equals("github.com", true) && segments.getOrNull(2) in setOf("blob", "raw") -> 3
                else -> return null
            }
            // A ref is one segment ("main", "HEAD") or a full "refs/heads/<branch>" / "refs/tags/<tag>".
            val fullRef = segments.getOrNull(refStart) == "refs" && segments.getOrNull(refStart + 1) in setOf("heads", "tags")
            val skip = refStart + if (fullRef) 3 else 1
            if (segments.size <= skip || !segments[0].equals(owner, true) || !segments[1].equals(repo, true)) return null
            return segments.drop(skip)
        }
        /** Folder an entry linked from [context] lands in: its own directory when it is a file of this repository. */
        fun fileFolder(url: String, context: List<String>): List<String> = repoPath(url)?.dropLast(1) ?: context
        /** Folder a list file opens as: its repository path, or the linking document's folder plus its name. */
        fun listFolder(url: String, context: List<String>): List<String> = repoPath(url) ?: (context + fileName(url))
        fun isList(path: String): Boolean = listOf(".m3u", ".m3u8", ".mpd", ".txt").any { path.endsWith(it, true) }
        fun isTs(path: String): Boolean = path.endsWith(".ts", true)
        fun add(source: ImportedSource): Boolean {
            val key = canonical(source.url)
            if (key in resultKeys) {
                val index = results.indexOfFirst { canonical(it.url) == key }
                if (index < 0) return false
                val merged = results[index].withMissingMetadataFrom(source)
                if (merged == results[index]) return false
                results[index] = merged
                return true
            }
            if (results.size >= maxItems) { partial = true; return false }
            resultKeys.add(key)
            results.add(source)
            return true
        }
        suspend fun publish() {
            onUpdate(bounded(SourceOrigin.GITHUB_REPOSITORY, results, partial, references.toSet(), rateLimited))
        }
        val jsonScanner = JsonScanner(::canonical, { results.size >= maxItems }) { batch ->
            var changed = false
            var clipped = false
            for (source in batch) {
                if (canonical(source.url) !in resultKeys && results.size >= maxItems) { clipped = true; continue }
                if (add(source)) changed = true
            }
            partial = partial || clipped
            if (changed) publish()
            clipped
        }
        suspend fun processLinks(links: List<String>, context: List<String>) {
            val lists = mutableListOf<String>()
            val transport = mutableListOf<String>()
            val json = mutableListOf<String>()
            var added = false
            for (link in links) {
                val path = URI(link).path.orEmpty()
                when {
                    SourceRules.isJson(path) -> json.add(link)
                    isList(path) -> lists.add(link)
                    isTs(path) -> transport.add(link)
                    else -> if (add(item(link, SourceKind.UNKNOWN).copy(folder = SourceFolders.clean(fileFolder(link, context))))) added = true
                }
            }
            if (added) publish()
            for (url in transport) {
                coroutineContext.ensureActive()
                if (results.size >= maxItems) { partial = true; break }
                if (seen(url, scannedTransport)) continue
                if (scannedTransport.size >= 8) { partial = true; break }
                scannedTransport.add(url)
                try {
                    val probe = withTimeoutOrNull(5_000L) { fetch(url, true, probeTransport = true) }
                    if (probe == null) partial = true
                    else if (probe.isTransportStream && add(item(url, SourceKind.MEDIA).copy(folder = SourceFolders.clean(fileFolder(url, context))))) publish()
                } catch (e: IOException) { partial = true }
            }
            for (url in lists) {
                coroutineContext.ensureActive()
                if (results.size >= maxItems) { partial = true; break }
                if (seen(url, scannedLists)) continue
                if ((if (scanningLinkedPages) linkedListCount else rootListCount) >= 8) { partial = true; break }
                scannedLists.add(url)
                if (scanningLinkedPages) linkedListCount++ else rootListCount++
                try {
                    val found = withTimeoutOrNull(5_000L) { discover(url) }
                    if (found == null) { partial = true; continue }
                    verifiedEmpty = verifiedEmpty || found.emptyVerified
                    var changed = false
                    // A list address that turned out to be one stream is a file, not a folder.
                    val single = found.items.singleOrNull()?.takeIf { it.kind != SourceKind.UNKNOWN }
                    if (single != null) { if (add(single.copy(folder = SourceFolders.clean(fileFolder(url, context))))) changed = true }
                    else found.items.forEach { if (add(it.under(listFolder(url, context)))) changed = true }
                    partial = partial || found.partial
                    references.addAll(found.references)
                    if (changed) publish()
                } catch (e: IOException) { partial = true }
                catch (e: retrofit2.HttpException) { partial = true; rateLimited = rateLimited || e.isGithubRateLimited() }
            }
            for (url in json) {
                coroutineContext.ensureActive()
                if (results.size >= maxItems) { partial = true; break }
                jsonScanner.scan(url, folder = listFolder(url, context))
                partial = partial || jsonScanner.partial
                verifiedEmpty = verifiedEmpty || (jsonScanner.recognized && !jsonScanner.partial)
            }
        }
        suspend fun scanMarkdown(url: String, collectLinks: Boolean = false) {
            if (seen(url, scannedDocuments)) return
            val fetched = fetch(url, true)
            scannedDocuments.add(url)
            partial = partial || fetched.truncated
            val folder = listFolder(url, emptyList())
            fetched.text?.let { text ->
                references.addAll(SourceRules.referenceKinds(text))
                if (collectLinks) linkedPages.addAll(SourceRules.linkedPages(text, URI(fetched.finalUrl), html = false))
                processLinks(SourceRules.markdownLinks(text, URI(fetched.finalUrl)), folder)
                processLinks(SourceRules.markdownJsonLinks(text, URI(fetched.finalUrl)), folder)
            }
        }

        val readmeFinished = withTimeoutOrNull(15_000L) {
            try { scanMarkdown(raw("HEAD", "README.md"), collectLinks = followLinks) }
            catch (e: SourceHttpFailure) { if (e.statusCode != 404) partial = true }
            catch (e: IOException) { partial = true }
            true
        }
        if (readmeFinished == null) partial = true

        // One layer only; linked repositories use their normal discovery without following more links.
        if (followLinks && linkedPages.isNotEmpty() && results.size < maxItems) {
            scanningLinkedPages = true
            val seen = mutableSetOf("https://github.com/$owner/$repo")
            val pages = linkedPages.distinct()
            if (pages.size > 12) partial = true
            val finished = withTimeoutOrNull(30_000L) {
                for (url in pages.take(12)) {
                    coroutineContext.ensureActive()
                    if (results.size >= maxItems) { partial = true; break }
                    if (!seen.add(url.trimEnd('/'))) continue
                    try {
                        val completed = withTimeoutOrNull(5_000L) {
                            val uri = SourceRules.checkedUrl(url)
                            val parts = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
                            if (uri.host.equals("github.com", true) && parts.size == 2) {
                                val linked = README_FOLDER + "${parts[0]}/${parts[1].removeSuffix(".git")}"
                                val found = repository(parts[0], parts[1].removeSuffix(".git"), { update ->
                                    var changed = false
                                    update.items.forEach { if (add(it.under(linked))) changed = true }
                                    partial = partial || update.partial
                                    references.addAll(update.references)
                                    rateLimited = rateLimited || update.rateLimited
                                    if (changed) publish()
                                }, followLinks = false)
                                partial = partial || found.partial
                                verifiedEmpty = verifiedEmpty || found.emptyVerified
                            } else {
                                val normalized = normalizeGithubFile(uri)
                                val pageFolder = README_FOLDER + fileName(normalized)
                                val page = fetch(normalized, true)
                                partial = partial || page.truncated
                                if (page.text == null) {
                                    if (page.isMedia) {
                                        if (add(item(normalized, SourceKind.MEDIA).copy(folder = README_FOLDER))) publish()
                                    } else partial = true
                                }
                                page.text?.let { content ->
                                    references.addAll(SourceRules.referenceKinds(content))
                                    val base = URI(page.finalUrl)
                                    when {
                                        page.isJson -> {
                                            jsonScanner.scan(normalized, initial = page, folder = pageFolder)
                                            partial = partial || jsonScanner.partial
                                            verifiedEmpty = verifiedEmpty || (jsonScanner.recognized && !jsonScanner.partial)
                                        }
                                        page.isHtml -> processLinks(SourceRules.htmlSourceLinks(content, base), pageFolder)
                                        content.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U", true) -> {
                                            val kind = SourceRules.kind(content)
                                            if (kind != SourceKind.UNKNOWN) {
                                                if (add(item(normalized, kind).copy(folder = README_FOLDER))) publish()
                                            } else {
                                                val text = if (page.truncated) content.substringBeforeLast('\n', "") else content
                                                val playlist = SourceRules.playlist(base, text)
                                                verifiedEmpty = verifiedEmpty || (!page.truncated && !playlist.skipped && playlist.items.isEmpty())
                                                var changed = false
                                                playlist.items.forEach { if (add(it.under(pageFolder))) changed = true }
                                                partial = partial || playlist.skipped
                                                if (changed) publish()
                                            }
                                        }
                                        else -> {
                                            processLinks(SourceRules.markdownLinks(content, base), pageFolder)
                                            processLinks(SourceRules.markdownJsonLinks(content, base), pageFolder)
                                        }
                                    }
                                }
                            }
                            true
                        }
                        if (completed == null) partial = true
                    } catch (e: IOException) { partial = true }
                    catch (e: retrofit2.HttpException) { partial = true; rateLimited = rateLimited || e.isGithubRateLimited() }
                    catch (e: IllegalArgumentException) { partial = true }
                }
                true
            }
            if (finished == null) partial = true
            scanningLinkedPages = false
        } else if (followLinks && linkedPages.isNotEmpty()) partial = true

        if (results.size < maxItems) {
            val apiFinished = withTimeoutOrNull(30_000L) {
                try {
                    val defaultBranch = service.repository(owner, repo).defaultBranch?.takeIf { it.isNotBlank() }
                        ?: throw IOException("Missing default branch")
                    branch = defaultBranch
                    resultKeys.clear()
                    results.mapTo(resultKeys) { canonical(it.url) }
                    val tree = service.tree(owner, repo, defaultBranch)
                    val files = (tree.tree ?: throw IOException("Missing repository tree"))
                        .filter { it.type == "blob" && it.path != null }
                    partial = partial || tree.truncated != false
                    val media = files.filter { SourceRules.candidate(it.path!!) && !isList(it.path!!) && !isTs(it.path!!) }
                    processLinks(media.map { raw(defaultBranch, it.path!!) }, emptyList())
                    val markdown = files.filter { SourceRules.isMarkdown(it.path!!) }
                    if (markdown.size > maxMarkdown) partial = true
                    for (entry in markdown.take(maxMarkdown)) {
                        coroutineContext.ensureActive()
                        if (results.size >= maxItems) { partial = true; break }
                        try { scanMarkdown(raw(defaultBranch, entry.path!!)) }
                        catch (e: IOException) { partial = true }
                        catch (e: retrofit2.HttpException) { partial = true; rateLimited = rateLimited || e.isGithubRateLimited() }
                    }
                    val remaining = files.filter { isList(it.path!!) || isTs(it.path!!) || SourceRules.isJson(it.path!!) }
                        .map { raw(defaultBranch, it.path!!) }
                    processLinks(remaining, emptyList())
                } catch (e: IOException) {
                    apiFailure = e; partial = true
                } catch (e: retrofit2.HttpException) {
                    apiFailure = e; partial = true; rateLimited = e.isGithubRateLimited()
                } catch (e: com.google.gson.JsonParseException) {
                    apiFailure = e; partial = true
                }
                true
            }
            if (apiFinished == null) partial = true
        } else partial = true
        if (results.isNotEmpty()) publish()

        if (results.size < maxItems) {
            val htmlFinished = withTimeoutOrNull(15_000L) {
                try {
                    val page = fetch("https://github.com/$owner/$repo", true)
                    partial = partial || page.truncated
                    page.text?.let { html ->
                        processLinks(SourceRules.githubReadmeHtmlLinks(html, URI(page.finalUrl)), README_FOLDER)
                        processLinks(SourceRules.githubReadmeHtmlJsonLinks(html, URI(page.finalUrl), URI(raw("HEAD", "README.md"))), README_FOLDER)
                    }
                } catch (e: IOException) { partial = true }
                catch (e: retrofit2.HttpException) { partial = true }
                true
            }
            if (htmlFinished == null) partial = true
        }
        if (results.isEmpty() && apiFailure != null) throw apiFailure!!
        return bounded(SourceOrigin.GITHUB_REPOSITORY, results, partial, references.toSet(), rateLimited,
            emptyVerified = verifiedEmpty && !partial && !rateLimited).also { onUpdate(it) }
    }

    private suspend fun normalizeGithubFile(uri: URI): String {
        val p = uri.path.trim('/').split('/')
        if (!uri.host.equals("github.com", true) || p.size < 5 || p[2] != "blob") return uri.toString()
        // Resolve ambiguous slash-containing refs against GitHub, longest first.
        for (end in p.size - 1 downTo 4) {
            val ref = p.subList(3, end).joinToString("/")
            try {
                service.commit(p[0], p[1], ref)
                val b = "https://raw.githubusercontent.com/".toHttpUrl().newBuilder().addPathSegment(p[0]).addPathSegment(p[1]).addPathSegment(ref)
                p.subList(end, p.size).forEach { b.addPathSegment(it) }
                return b.build().toString()
            } catch (e: retrofit2.HttpException) { if (e.code() != 404 && e.code() != 422) throw e }
        }
        throw IOException("GitHub ref not found")
    }

    private data class Fetched(val finalUrl: String, val text: String?, val truncated: Boolean,
        val isHtml: Boolean = false, val isTransportStream: Boolean = false, val isJson: Boolean = false,
        val isMedia: Boolean = false)

    /** One bounded scan is shared by all JSON references in the discovery session. */
    private inner class JsonScanner(
        private val canonical: (String) -> String,
        private val full: () -> Boolean,
        private val emit: suspend (List<ImportedSource>) -> Boolean,
    ) {
        private val configs = mutableSetOf<String>()
        private val lists = mutableSetOf<String>()
        var partial = false
            private set
        var recognized = false
            private set

        private suspend fun deliver(batch: List<ImportedSource>, folder: List<String>) {
            if (emit(batch.map { it.under(folder) })) partial = true
        }

        /** Items found through [url] land in [folder]; lists and nested JSON it references open as sub-folders. */
        suspend fun scan(url: String, depth: Int = 0, initial: Fetched? = null, required: Boolean = false,
            folder: List<String> = emptyList()) {
            coroutineContext.ensureActive()
            if (full()) { partial = true; return }
            if (depth > 3) { partial = true; return }
            val normalized = try {
                if (initial != null) SourceRules.checkedUrl(url).toString()
                else withTimeoutOrNull(5_000L) { normalizeGithubFile(SourceRules.checkedUrl(url)) }
                    ?: run { partial = true; return }
            }
                catch (e: IOException) { if (required) throw e else { partial = true; return } }
                catch (e: retrofit2.HttpException) { if (required) throw e else { partial = true; return } }
                catch (e: IllegalArgumentException) { if (required) throw e else { partial = true; return } }
                catch (e: java.net.URISyntaxException) { if (required) throw e else { partial = true; return } }
            val key = canonical(normalized)
            if (key in configs) return
            if (configs.size >= 16) { partial = true; return }
            configs.add(key)
            try {
                val fetched = initial ?: withTimeoutOrNull(5_000L) { fetch(normalized, true) }
                if (fetched == null) { partial = true; return }
                if (fetched.truncated) { partial = true; return }
                val parsed = SourceJsonRules.parse(fetched.text ?: throw IOException("Missing JSON content"))
                recognized = recognized || parsed.recognized
                partial = partial || parsed.truncated || !parsed.recognized
                val catalogBatch = mutableListOf<ImportedSource>()
                suspend fun flushCatalog() {
                    if (catalogBatch.isNotEmpty()) {
                        deliver(catalogBatch.toList(), folder)
                        catalogBatch.clear()
                    }
                }
                for (reference in parsed.references) {
                    coroutineContext.ensureActive()
                    if (reference.type != SourceJsonRules.ReferenceType.CATALOG) flushCatalog()
                    if (full()) { partial = true; break }
                    val target = try { SourceRules.checkedUrl(URI(fetched.finalUrl).resolve(reference.url).toString()) }
                        catch (_: IllegalArgumentException) { partial = true; continue }
                        catch (_: java.net.URISyntaxException) { partial = true; continue }
                    val path = target.path.orEmpty()
                    val nested = folder + (reference.name?.trim()?.takeIf { it.isNotEmpty() } ?: fileName(target.toString()))
                    when {
                        reference.type == SourceJsonRules.ReferenceType.CATALOG -> {
                            val named = item(target.toString(), SourceKind.UNKNOWN).let { source ->
                                source.copy(name = reference.name?.trim()?.takeIf { it.isNotEmpty() }?.take(256) ?: source.name,
                                    channelId = reference.channelId?.trim()?.takeIf { it.isNotEmpty() && it.length <= 256 },
                                    folder = reference.group?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) })
                            }
                            catalogBatch.add(named)
                            if (catalogBatch.size >= 50) flushCatalog()
                        }
                        SourceRules.isJson(path) -> scan(target.toString(), depth + 1, folder = nested)
                        reference.type == SourceJsonRules.ReferenceType.CONFIG && !SourceRules.candidate(path) && path.substringAfterLast('/').contains('.').not() ->
                            scan(target.toString(), depth + 1, folder = nested)
                        reference.type == SourceJsonRules.ReferenceType.LIVE_LIST || SourceRules.candidate(path) -> scanLive(target, reference.name, folder)
                        else -> partial = true
                    }
                }
                flushCatalog()
            } catch (e: IOException) {
                if (required) throw e
                partial = true
            }
        }

        private suspend fun scanLive(uri: URI, name: String?, folder: List<String>) {
            val url = uri.toString()
            val path = uri.path.orEmpty()
            val list = listOf(".m3u", ".m3u8", ".mpd", ".txt").any { path.endsWith(it, true) }
            fun named(kind: SourceKind): ImportedSource = item(url, kind).let { source ->
                source.copy(name = name?.trim()?.takeIf { it.isNotEmpty() }?.take(256) ?: source.name)
            }
            if (!list && SourceRules.candidate(path)) { deliver(listOf(named(SourceKind.MEDIA)), folder); return }
            if (!lists.add(canonical(url))) return
            if (lists.size > 8) { partial = true; return }
            try {
                val fetched = withTimeoutOrNull(5_000L) { fetch(url, true) }
                if (fetched == null || fetched.text == null) { partial = true; return }
                partial = partial || fetched.truncated
                val content = if (fetched.truncated) fetched.text.substringBeforeLast('\n', "") else fetched.text
                val kind = SourceRules.kind(content)
                val listFolder = folder + (name?.trim()?.takeIf { it.isNotEmpty() } ?: fileName(url))
                if (kind != SourceKind.UNKNOWN) {
                    deliver(listOf(named(kind)), folder)
                } else {
                    val parsed = SourceRules.playlist(URI(fetched.finalUrl), content,
                        txt = !content.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U", true))
                    partial = partial || fetched.truncated || parsed.skipped
                    if (parsed.items.isNotEmpty()) deliver(parsed.items.take(1), listFolder)
                    for (batch in parsed.items.drop(1).chunked(50)) {
                        coroutineContext.ensureActive()
                        if (full()) { partial = true; break }
                        deliver(batch, listFolder)
                    }
                }
            } catch (_: IOException) { partial = true }
        }
    }
    private suspend fun fetch(initial: String, readText: Boolean, probeTransport: Boolean = false): Fetched {
        var current = initial
        val visited = mutableSetOf<String>()
        repeat(6) {
            coroutineContext.ensureActive()
            current = SourceRules.checkedUrl(current).toString()
            if (!visited.add(current)) throw IOException("Redirect loop")
            val response = contentForDiscovery(current, readText && !probeTransport)
            val body = response.body()
            val errorBody = response.errorBody()
            try {
                if (response.code() in 300..399) {
                    val location = response.headers()["Location"] ?: throw IOException("Missing redirect location")
                    current = SourceRules.checkedUrl(URI(current).resolve(location).toString()).toString()
                    return@repeat
                }
                if (!response.isSuccessful) throw SourceHttpFailure(response.code())
                if (body == null) throw IOException("Missing response body")
                return withContext(Dispatchers.IO) {
                    if (!readText) return@withContext Fetched(current, null, false)
                    if (probeTransport) {
                        val bytes = ByteArray(564)
                        val stream = body.byteStream()
                        var count = 0
                        while (count < bytes.size) {
                            ensureActive()
                            val n = stream.read(bytes, count, bytes.size - count)
                            if (n < 0) break
                            count += n
                        }
                        return@withContext Fetched(current, null, false, isTransportStream = SourceRules.isTransportStream(bytes.copyOf(count)))
                    }
                    val mime = body.contentType()?.toString()?.lowercase().orEmpty()
                    val path = URI(current).path.orEmpty()
                    val json = mime.contains("json") || SourceRules.isJson(path)
                    val textual = mime.startsWith("text/") || mime.contains("mpegurl") || mime.contains("dash+xml") || mime.contains("xml") || json || SourceRules.isMarkdown(path) || path.endsWith(".txt", true) || path.endsWith(".m3u", true) || path.endsWith(".m3u8", true) || path.endsWith(".mpd", true)
                    if (!textual) return@withContext Fetched(current, null, false,
                        isMedia = mime.startsWith("video/") || mime.startsWith("audio/"))
                    val stream = body.byteStream()
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (output.size() <= maxText) {
                        ensureActive()
                        val n = stream.read(buffer, 0, minOf(buffer.size, maxText + 1 - output.size()))
                        if (n < 0) break
                        output.write(buffer, 0, n)
                    }
                    val bytes = output.toByteArray()
                    Fetched(current, bytes.take(maxText).toByteArray().toString(Charsets.UTF_8), bytes.size > maxText, mime.startsWith("text/html"), isJson = json)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { body?.close(); errorBody?.close() }
            }
        }
        throw IOException("Too many redirects")
    }

    /** Accelerate public GitHub text files while keeping their original URL as the parsing base. */
    private suspend fun contentForDiscovery(url: String, readText: Boolean): retrofit2.Response<okhttp3.ResponseBody> {
        val uri = URI(url)
        val path = uri.path.orEmpty()
        val supported = readText && uri.scheme.equals("https", true) &&
            uri.host.equals("raw.githubusercontent.com", true) && uri.userInfo == null && uri.rawQuery == null &&
            (SourceRules.isMarkdown(path) || SourceRules.isJson(path) ||
                listOf(".txt", ".m3u", ".m3u8", ".mpd").any { path.endsWith(it, true) })
        val selection = coroutineContext[DiscoveryProxy]
        if (supported && selection != null) return selection.mutex.withLock {
            suspend fun close(response: retrofit2.Response<okhttp3.ResponseBody>?) {
                withContext(NonCancellable + Dispatchers.IO) { response?.body()?.close(); response?.errorBody()?.close() }
            }
            fun usable(response: retrofit2.Response<okhttp3.ResponseBody>?): Boolean {
                val body = response?.body()
                return response != null && response.isSuccessful && body != null &&
                    !body.contentType().toString().startsWith("text/html", true)
            }
            val prefix = selection.prefix
            if (prefix != null) {
                if (prefix.isNotEmpty()) {
                    var received: retrofit2.Response<okhttp3.ResponseBody>? = null
                    var handedOff = false
                    try {
                        val response = try {
                            withTimeoutOrNull(2_000L) { service.content(prefix + url).also { received = it } }
                        } catch (_: IOException) { null }
                        if (usable(response)) {
                            handedOff = true
                            return@withLock response!!
                        }
                    } finally {
                        if (!handedOff) close(received)
                    }
                }
                return@withLock service.content(url)
            }
            val selected = coroutineScope {
                val prefixes = listOf("https://ghfast.top/", "https://ghproxy.com/", "https://ghproxy.net/")
                val responses = Channel<Pair<String, retrofit2.Response<okhttp3.ResponseBody>?>>(Channel.UNLIMITED)
                val jobs = prefixes.map { prefix ->
                    launch {
                        var response: retrofit2.Response<okhttp3.ResponseBody>? = null
                        try {
                            response = try { service.content(prefix + url) } catch (_: IOException) { null }
                            if (responses.trySend(prefix to response).isSuccess) response = null
                        } finally {
                            close(response)
                        }
                    }
                }
                var winner: retrofit2.Response<okhttp3.ResponseBody>? = null
                var winnerPrefix: String? = null
                try {
                    try {
                        withTimeoutOrNull(2_000L) {
                            repeat(prefixes.size) {
                                val (candidate, response) = responses.receive()
                                // Redirects and HTML error pages cannot stand in for the requested raw file.
                                if (usable(response)) {
                                    winner = response
                                    winnerPrefix = candidate
                                    return@withTimeoutOrNull
                                }
                                close(response)
                            }
                        }
                    } finally {
                        withContext(NonCancellable) {
                            jobs.forEach { it.cancel() }
                            jobs.forEach { it.cancelAndJoin() }
                            while (true) {
                                val pending = responses.tryReceive()
                                if (pending.isFailure) break
                                close(pending.getOrNull()?.second)
                            }
                            responses.close()
                        }
                    }
                    coroutineContext.ensureActive()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    close(winner)
                    throw cancelled
                }
                selection.prefix = winnerPrefix ?: ""
                winner
            }
            selected ?: service.content(url)
        }
        return service.content(url)
    }
    private fun item(url: String, kind: SourceKind): ImportedSource {
        val uri = SourceRules.checkedUrl(url)
        return ImportedSource(url, uri.path.substringAfterLast('/').ifEmpty { uri.host }, url, kind)
    }
    private fun fileName(url: String): String = try {
        URI(url).let { uri -> uri.path.orEmpty().substringAfterLast('/').ifEmpty { uri.host.orEmpty() } }
    } catch (_: java.net.URISyntaxException) { "" }

    /** Every returned item has a folder; one found directly by the scanned address sits at the root. */
    private fun bounded(origin: SourceOrigin, items: List<ImportedSource>, incomplete: Boolean, references: Set<ReferenceKind>,
        rateLimited: Boolean = false, emptyVerified: Boolean = false): SourceDiscovery {
        val kept = mutableListOf<ImportedSource>()
        for (item in items) {
            if (kept.size >= maxItems) break
            kept.add(item.copy(name = item.name.take(256), folder = SourceFolders.clean(item.folder.orEmpty())))
        }
        return SourceDiscovery(origin, kept, incomplete || kept.size < items.size, references, rateLimited,
            emptyVerified = emptyVerified && kept.isEmpty() && !incomplete && !rateLimited)
    }
}
