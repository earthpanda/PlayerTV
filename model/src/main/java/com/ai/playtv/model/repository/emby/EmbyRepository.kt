package com.ai.playtv.model.repository.emby

import com.ai.playtv.model.bean.domain.emby.EmbyServer
import com.ai.playtv.model.bean.net.emby.EmbyLoginDto
import com.ai.playtv.model.network.error.RepositoryFailure
import com.ai.playtv.model.network.protocol.RequestExecutor
import com.ai.playtv.model.network.service.emby.EmbyService
import com.ai.playtv.support.network.error.NetworkFailure
import java.net.URI
import java.security.MessageDigest

/** Why connecting failed, for the form to explain. */
/**
 * Why connecting failed, for the form to explain. [HTTP_CONFIRM] asks the user to confirm an
 * unencrypted local-network address; [HTTP_PUBLIC] refuses plain HTTP to a non-local host.
 */
enum class EmbyConnectError { INVALID_ADDRESS, HTTP_CONFIRM, HTTP_PUBLIC, UNREACHABLE, CREDENTIALS, BAD_RESPONSE }

class EmbyConnectException(val reason: EmbyConnectError) : Exception(reason.name)

/**
 * Signs in to a user's Emby server: public info first (server name), then `AuthenticateByName`.
 * Addresses pass [EmbyEndpointPolicy]: HTTPS anywhere, HTTP only on the local network after the
 * user confirmed it.
 */
class EmbyRepository(private val service: EmbyService, private val requests: RequestExecutor, private val deviceId: String) {
    suspend fun connect(address: String, username: String, password: String, confirmedLocalHttp: Boolean,
        nowMs: Long): Result<EmbyServer> {
        val base = EmbyEndpointPolicy.normalize(address, confirmedLocalHttp).getOrElse { return Result.failure(it) }
        val info = requests.execute({ service.publicInfo("$base/System/Info/Public") }) { it }
            .getOrElse { return Result.failure(EmbyConnectException(mapFailure(it, signingIn = false))) }
        val auth = requests.execute({
            service.authenticate("$base/Users/AuthenticateByName", authorization(), EmbyLoginDto(username.trim(), password))
        }) { dto ->
            val token = dto.accessToken?.takeIf { it.isNotBlank() }
            val userId = dto.user?.id?.takeIf { it.isNotBlank() }
            if (token == null || userId == null) throw RepositoryFailure(RepositoryFailure.Kind.PROTOCOL)
            Triple(token, userId, dto.user?.name ?: username.trim())
        }.getOrElse { return Result.failure(EmbyConnectException(mapFailure(it, signingIn = true))) }
        val serverId = info.id?.takeIf { it.isNotBlank() } ?: base
        return Result.success(EmbyServer(
            id = sha256("$serverId|${auth.second}"), name = info.serverName?.takeIf { it.isNotBlank() } ?: URI(base).host,
            url = base, userId = auth.second, userName = auth.third, token = auth.first, addedAtMs = nowMs,
        ))
    }

    private fun authorization(): String =
        "MediaBrowser Client=\"PlayTV\", Device=\"Android TV\", DeviceId=\"$deviceId\", Version=\"0.1\""

    companion object {
        private fun mapFailure(failure: Throwable, signingIn: Boolean): EmbyConnectError = when (failure) {
            is NetworkFailure.Http -> if (signingIn && failure.statusCode in setOf(400, 401, 403)) EmbyConnectError.CREDENTIALS
                else EmbyConnectError.BAD_RESPONSE
            is NetworkFailure.Timeout, is NetworkFailure.Transport -> EmbyConnectError.UNREACHABLE
            else -> EmbyConnectError.BAD_RESPONSE
        }

        private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }
}
