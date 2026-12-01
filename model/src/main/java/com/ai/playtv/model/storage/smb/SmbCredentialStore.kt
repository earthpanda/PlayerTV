package com.ai.playtv.model.storage.smb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.ai.playtv.model.bean.domain.smb.SmbLogin
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores the most recently successful identity for each SMB location.
 * All instances share one lock because they update the same encrypted file.
 */
class SmbCredentialStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE_NAME))

    suspend fun candidates(host: String, share: String, path: String): List<SmbLogin> = access {
        val entries = read()
        val server = normalizeHost(host)
        val shareName = normalizeShare(share)
        val result = mutableListOf<SmbLogin>()
        var current = path
        while (true) {
            entries.firstOrNull { it.host == server && it.share == shareName && it.path == current }
                ?.let { if (it.login !in result) result.add(it.login) }
            if (current.isEmpty()) break
            current = current.substringBeforeLast('/', "")
        }
        entries.firstOrNull { it.host == server && it.share.isEmpty() && it.path.isEmpty() }
            ?.let { if (it.login !in result) result.add(it.login) }
        result
    }

    suspend fun exact(host: String, share: String, path: String): SmbLogin? = access {
        val server = normalizeHost(host)
        val shareName = normalizeShare(share)
        read().firstOrNull { it.host == server && it.share == shareName && it.path == path }?.login
    }

    suspend fun remember(host: String, share: String, path: String, login: SmbLogin) = access {
        val entries = read().toMutableList()
        val server = normalizeHost(host)
        val shareName = normalizeShare(share)
        val existing = entries.firstOrNull { it.host == server && it.share == shareName && it.path == path }
        val deviceLogin = entries.firstOrNull { it.host == server && it.share.isEmpty() && it.path.isEmpty() }
        val updateDevice = shareName.isNotEmpty() && (deviceLogin == null || (deviceLogin.login.isGuest && !login.isGuest))
        if (existing?.login == login && !updateDevice) return@access
        entries.removeAll { it.host == server && it.share == shareName && it.path == path }
        entries.add(Entry(server, shareName, path, login))
        if (updateDevice) {
            entries.removeAll { it.host == server && it.share.isEmpty() && it.path.isEmpty() }
            entries.add(Entry(server, "", "", login))
        }
        write(entries)
    }

    /** Forget only this location, and only if its saved identity is the rejected one. */
    suspend fun forgetRejected(host: String, share: String, path: String, login: SmbLogin) = access {
        val entries = read().toMutableList()
        val server = normalizeHost(host)
        val shareName = normalizeShare(share)
        if (entries.removeAll {
                it.host == server && it.share == shareName && it.path == path && it.login == login
            }) write(entries)
    }

    private suspend fun <T> access(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { block() }
    }

    private fun read(): List<Entry> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return emptyList()
        val encrypted = file.openRead().use { input ->
            if (input.channel.size() > MAX_BYTES) throw IOException("SMB credential store is too large")
            val bytes = input.readBytes()
            bytes
        }
        if (encrypted.size < HEADER.size + IV_BYTES + TAG_BYTES ||
            !encrypted.copyOfRange(0, HEADER.size).contentEquals(HEADER)) {
            throw IOException("Invalid SMB credential store")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false),
            GCMParameterSpec(TAG_BYTES * 8, encrypted, HEADER.size, IV_BYTES))
        val plain = cipher.doFinal(encrypted, HEADER.size + IV_BYTES, encrypted.size - HEADER.size - IV_BYTES)
        val document = JSONObject(plain.toString(Charsets.UTF_8))
        if (document.getInt("version") != 1) throw IOException("Unsupported SMB credential store")
        val values = document.getJSONArray("entries")
        val entries = ArrayList<Entry>(values.length())
        val locations = HashSet<Triple<String, String, String>>()
        for (index in 0 until values.length()) {
            val item = values.getJSONObject(index)
            val host = item.getString("host")
            val share = item.getString("share")
            val path = item.getString("path")
            if (host.isEmpty() || !locations.add(Triple(host, share, path))) {
                throw IOException("Invalid SMB credential locations")
            }
            entries.add(Entry(host, share, path,
                SmbLogin(item.getString("username"), item.getString("password"), item.getString("domain"))))
        }
        return entries
    }

    private fun write(entries: List<Entry>) {
        val values = JSONArray()
        entries.forEach { entry ->
            values.put(JSONObject().put("host", entry.host).put("share", entry.share).put("path", entry.path)
                .put("username", entry.login.username).put("password", entry.login.password)
                .put("domain", entry.login.domain))
        }
        val plain = JSONObject().put("version", 1).put("entries", values).toString().toByteArray(Charsets.UTF_8)
        if (plain.size + HEADER.size + IV_BYTES + TAG_BYTES > MAX_BYTES) {
            throw IOException("SMB credential store is full")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val encrypted = HEADER + cipher.iv + cipher.doFinal(plain)
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw IOException("SMB credential key is unavailable")
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    private data class Entry(val host: String, val share: String, val path: String, val login: SmbLogin)

    private companion object {
        const val FILE_NAME = "smb-credentials-v1"
        const val KEY_ALIAS = "playtv-smb-credentials-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val MAX_BYTES = 1024 * 1024
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
        val HEADER = byteArrayOf(0x53, 0x4d, 0x42, 0x01)
        val lock = Mutex()

        fun normalizeHost(host: String): String {
            val value = host.trim().lowercase(Locale.ROOT)
            return if (value.endsWith(":445") && (value.startsWith("[") || value.count { it == ':' } == 1))
                value.dropLast(4) else value
        }

        fun normalizeShare(share: String): String = share.lowercase(Locale.ROOT)
    }
}
