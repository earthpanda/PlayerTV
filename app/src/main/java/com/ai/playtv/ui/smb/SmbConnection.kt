package com.ai.playtv.ui.smb

import android.content.Context
import com.ai.playback.SmbCredentials
import com.ai.playback.SmbException
import com.ai.playback.SmbSession
import com.ai.playtv.model.bean.domain.smb.SmbLogin

internal suspend fun openSmbSession(context: Context, host: String, share: String, login: SmbLogin): SmbSession =
    SmbSession.create(context, host, share.ifEmpty { "IPC\$" },
        SmbCredentials(login.username, login.password, login.domain))

private val rejectedCredentials = setOf(0xC0000064L, 0xC000006AL, 0xC000006DL, 0xC0000149L)

/** Only explicit authentication failures can invalidate a saved identity. */
internal fun smbFailure(error: Exception): String {
    val smb = error as? SmbException ?: return "CONNECT_FAILED"
    return when {
        smb.ntStatus in rejectedCredentials -> "AUTH_REJECTED"
        smb.code == -13 || smb.code == -1 -> "ACCESS_DENIED"
        smb.code == -110 -> "TIMEOUT"
        else -> "CONNECT_FAILED"
    }
}
