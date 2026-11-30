package com.ai.playtv.ui.test.tvplayback

import com.ai.playback.PlaybackErrorCode
import com.ai.playback.PlaybackFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFailureReasonTest {
    @Test fun onlyConfirmed404IsReportedAsUnavailable() {
        assertEquals(SOURCE_UNAVAILABLE, playbackFailureReason(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, "http_404")))
        assertEquals("SOURCE_IO", playbackFailureReason(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, "http_403")))
        assertEquals(SOURCE_UNREACHABLE, playbackFailureReason(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, "timeout")))
        assertEquals("DECODE_FAILED", playbackFailureReason(PlaybackFailure(PlaybackErrorCode.DECODE_FAILED, "http_404")))
        assertNull(playbackFailureReason(null))
    }

    @Test fun sourceResolutionDistinguishes404FromOtherFailures() {
        assertEquals(SOURCE_UNAVAILABLE, resolutionFailureReason(404))
        assertEquals("SOURCE_RESOLUTION_FAILED", resolutionFailureReason(403))
        assertEquals("SOURCE_RESOLUTION_FAILED", resolutionFailureReason(null))
    }

    @Test fun connectionFailuresAreReportedAsUnreachable() {
        assertEquals(SOURCE_UNREACHABLE, resolutionFailureReason(null, unreachable = true))
        assertEquals(SOURCE_UNAVAILABLE, resolutionFailureReason(404, unreachable = true))
        assertTrue(java.io.IOException("wrapped", java.net.SocketTimeoutException()).isUnreachable())
        assertTrue(java.net.UnknownHostException().isUnreachable())
        assertFalse(java.io.IOException("HTTP 500").isUnreachable())
    }

    @Test fun playerOpenReadFailuresAreProbedAndOnlyNoAnswerCountsAsUnreachable() {
        assertTrue(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, PLAYER_OPEN_READ).mayBeUnreachable())
        assertFalse(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, "http_404").mayBeUnreachable())
        assertFalse(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, "gstreamer:gst-resource-error-quark:3").mayBeUnreachable())
        assertFalse(PlaybackFailure(PlaybackErrorCode.DECODE_FAILED, PLAYER_OPEN_READ).mayBeUnreachable())
        // Without a probe result the reason stays the generic player failure.
        assertEquals("SOURCE_IO", playbackFailureReason(PlaybackFailure(PlaybackErrorCode.SOURCE_IO, PLAYER_OPEN_READ)))
        assertFalse(probeShowsUnreachable(null))
        assertFalse(probeShowsUnreachable(IllegalArgumentException("not an allowed address")))
        assertTrue(probeShowsUnreachable(java.net.SocketException("Connection reset")))
        assertTrue(probeShowsUnreachable(java.net.SocketTimeoutException("no answer within the probe time")))
        assertTrue(probeShowsUnreachable(java.net.ConnectException()))
    }
}
