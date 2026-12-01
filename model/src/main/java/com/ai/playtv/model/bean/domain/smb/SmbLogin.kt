package com.ai.playtv.model.bean.domain.smb

/** Authentication information kept separately from an SMB location. */
data class SmbLogin(val username: String = "", val password: String = "", val domain: String = "") {
    override fun toString(): String = "SmbLogin(redacted)"

    val isGuest: Boolean get() = username.isEmpty() && password.isEmpty() && domain.isEmpty()
}
