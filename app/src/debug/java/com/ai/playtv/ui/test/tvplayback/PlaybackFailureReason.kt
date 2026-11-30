package com.ai.playtv.ui.test.tvplayback

import com.ai.playback.PlaybackErrorCode
import com.ai.playback.PlaybackFailure
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal const val SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE"
/** The Emby server offered no stream this TV can play. */
internal const val EMBY_NO_STREAM = "EMBY_NO_STREAM"
/** The Emby sign-in is no longer accepted; the server must be connected again. */
internal const val EMBY_SIGNED_OUT = "EMBY_SIGNED_OUT"
/**
 * The server hosting the video could not be reached at all (time-out, refused, unknown host), as
 * opposed to answering with an error. Usually the network, or a site this network only reaches through
 * a proxy the TV does not use; the page says so and OK retries.
 */
internal const val SOURCE_UNREACHABLE = "SOURCE_UNREACHABLE"

internal fun playbackFailureReason(failure: PlaybackFailure?): String? = when {
    failure == null -> null
    failure.code == PlaybackErrorCode.SOURCE_IO && failure.diagnostic == "http_404" -> SOURCE_UNAVAILABLE
    failure.code == PlaybackErrorCode.SOURCE_IO && failure.diagnostic == "timeout" -> SOURCE_UNREACHABLE
    else -> failure.code.name
}

internal fun resolutionFailureReason(httpStatus: Int?, unreachable: Boolean = false): String = when {
    httpStatus == 404 -> SOURCE_UNAVAILABLE
    httpStatus == null && unreachable -> SOURCE_UNREACHABLE
    else -> "SOURCE_RESOLUTION_FAILED"
}

/**
 * The player's HTTP source reports GStreamer's RESOURCE/OPEN_READ both when it could not connect at all
 * and when the server answered with an error status other than 404 or an auth refusal, so this
 * diagnostic alone cannot tell "unreachable" from "server error".
 */
internal const val PLAYER_OPEN_READ = "gstreamer:gst-resource-error-quark:5"

/** A player failure that may mean the server was unreachable; a probe of the address decides. */
internal fun PlaybackFailure.mayBeUnreachable(): Boolean = code == PlaybackErrorCode.SOURCE_IO && diagnostic == PLAYER_OPEN_READ

/**
 * Outcome of that probe: [failure] is null when the server answered with any status, else what the
 * attempt threw. The probe never turns a status into an error, so any I/O failure (time-out, refused,
 * unknown host, reset or closed during setup) means no answer came back.
 */
internal fun probeShowsUnreachable(failure: Throwable?): Boolean = failure is java.io.IOException

/** True when this failure, or one of its causes, means no connection to the server was made or kept. */
internal fun Throwable.isUnreachable(): Boolean = generateSequence(this) { it.cause }.take(8).any {
    it is SocketTimeoutException || it is ConnectException || it is UnknownHostException || it is NoRouteToHostException
}
