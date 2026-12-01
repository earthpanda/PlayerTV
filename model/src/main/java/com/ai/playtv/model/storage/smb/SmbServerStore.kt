package com.ai.playtv.model.storage.smb

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Saved server roots only. Credentials are held separately by [SmbCredentialStore]. */
class SmbServerStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "smb-servers-v1.json"))
    private val lock = Mutex()
    private var loaded = false
    private val mutableServers = MutableStateFlow<List<String>>(emptyList())
    val servers: StateFlow<List<String>> = mutableServers

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!loaded) {
                val text = if (file.baseFile.exists()) file.openRead().bufferedReader().use { it.readText() } else "[]"
                val json = JSONArray(text)
                mutableServers.value = (0 until json.length()).map { json.getString(it) }
                loaded = true
            }
            mutableServers.value
        }
    }

    suspend fun save(host: String) {
        load()
        withContext(Dispatchers.IO) {
            lock.withLock {
                val key = host.trim().lowercase(Locale.ROOT)
                val next = listOf(host.trim()) + mutableServers.value.filterNot { it.lowercase(Locale.ROOT) == key }
                val bytes = JSONArray(next).toString().toByteArray(Charsets.UTF_8)
                val output = file.startWrite()
                try {
                    output.write(bytes)
                    file.finishWrite(output)
                } catch (error: Exception) {
                    file.failWrite(output)
                    throw error
                }
                mutableServers.value = next
            }
        }
    }
}
