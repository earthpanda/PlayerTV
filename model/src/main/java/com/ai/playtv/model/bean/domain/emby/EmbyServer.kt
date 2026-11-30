package com.ai.playtv.model.bean.domain.emby

/**
 * A signed-in Emby server. [token] is the server-issued access token (stored in app-private,
 * no-backup storage); the password is never kept. [addedAtMs] is epoch milliseconds.
 */
data class EmbyServer(
    val id: String,
    val name: String,
    val url: String,
    val userId: String,
    val userName: String,
    val token: String,
    val addedAtMs: Long,
)
