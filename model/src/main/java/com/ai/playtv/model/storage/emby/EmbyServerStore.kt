package com.ai.playtv.model.storage.emby

import com.ai.playtv.model.bean.domain.emby.EmbyServer
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Signed-in Emby servers in one JSON file under an app-private, no-backup directory.
 * Tokens are stored as plain JSON there (no extra encryption; see the feature spec). Writes go to
 * a temporary file and are renamed into place. Same server and user replaces the old entry.
 */
class EmbyServerStore(private val directory: suspend () -> File) {
    private val mutex = Mutex()
    private val gson = Gson()
    private val mutableServers = MutableStateFlow<List<EmbyServer>>(emptyList())
    val servers = mutableServers.asStateFlow()
    private var loaded = false

    suspend fun load(): List<EmbyServer> = mutex.withLock { ensureLoaded() }

    suspend fun find(id: String): EmbyServer? = load().firstOrNull { it.id == id }

    suspend fun save(server: EmbyServer) = mutex.withLock {
        val updated = listOf(server) + ensureLoaded().filterNot { it.id == server.id }
        withContext(Dispatchers.IO) {
            val target = File(directory(), FILE)
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "$FILE.tmp")
            temp.writeText(gson.toJson(updated))
            if (!temp.renameTo(target)) { temp.delete(); throw java.io.IOException("Could not store Emby servers") }
        }
        mutableServers.value = updated
    }

    private suspend fun ensureLoaded(): List<EmbyServer> {
        if (loaded) return mutableServers.value
        val list = withContext(Dispatchers.IO) {
            val file = File(directory(), FILE)
            if (!file.isFile) emptyList()
            else gson.fromJson<List<EmbyServer>>(file.readText(), object : TypeToken<List<EmbyServer>>() {}.type).orEmpty()
        }
        loaded = true
        mutableServers.value = list
        return list
    }

    private companion object { const val FILE = "emby_servers.json" }
}
