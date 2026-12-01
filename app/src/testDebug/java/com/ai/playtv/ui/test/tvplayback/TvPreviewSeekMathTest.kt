package com.ai.playtv.ui.tvplayback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPreviewSeekMathTest {
    @Test fun swipeDirectionRequiresTravelAndClearDominance() {
        assertEquals(0, TvPreviewSeekMath.axis(15f, 0f, 10))
        assertEquals(0, TvPreviewSeekMath.axis(30f, 25f, 10))
        assertEquals(1, TvPreviewSeekMath.axis(45f, 20f, 10))
        assertEquals(2, TvPreviewSeekMath.axis(20f, 45f, 10))
        assertEquals(2, TvPreviewSeekMath.axis(-20f, -45f, 10))
        assertEquals(0, TvPreviewSeekMath.axis(Float.NaN, 100f, 10))
    }

    @Test fun onlyUpwardVerticalSwipeOpensPlaylist() {
        assertTrue(TvPreviewSeekMath.opensPlaylist(2, -30f, 10))
        assertFalse(TvPreviewSeekMath.opensPlaylist(2, 30f, 10))
        assertFalse(TvPreviewSeekMath.opensPlaylist(2, -10f, 10))
        assertFalse(TvPreviewSeekMath.opensPlaylist(1, -30f, 10))
    }

    @Test fun swipeUsesStartPositionAndClampsToMediaBounds() {
        assertEquals(60_000L, TvPreviewSeekMath.drag(30_000, 300f, 1200, 120_000))
        assertEquals(0L, TvPreviewSeekMath.drag(30_000, -900f, 1200, 120_000))
        assertEquals(120_000L, TvPreviewSeekMath.drag(30_000, 1800f, 1200, 120_000))
    }

    @Test fun trackMapsVisibleEndpointsAndMiddle() {
        assertEquals(0L, TvPreviewSeekMath.track(5f, 10f, 220, 100_000))
        assertEquals(50_000L, TvPreviewSeekMath.track(110f, 10f, 220, 100_000))
        assertEquals(100_000L, TvPreviewSeekMath.track(220f, 10f, 220, 100_000))
    }

    @Test fun unknownDurationAndInvalidGeometryDoNotCreateTargets() {
        assertNull(TvPreviewSeekMath.drag(0, 20f, 100, 0))
        assertNull(TvPreviewSeekMath.drag(0, 20f, 0, 100))
        assertNull(TvPreviewSeekMath.drag(0, Float.NaN, 100, 100))
        assertNull(TvPreviewSeekMath.track(1f, 10f, 20, 100))
        assertNull(TvPreviewSeekMath.step(0, 10_000, 0))
        assertNull(TvPreviewSeekMath.remoteTarget(0, 0, forward = true, movingForMs = 2_000))
    }

    @Test fun repeatedRemoteStepsStopAtEitherEnd() {
        assertEquals(0L, TvPreviewSeekMath.step(3_000, -10_000, 50_000))
        assertEquals(50_000L, TvPreviewSeekMath.step(45_000, 10_000, 50_000))
    }

    @Test fun remoteTapStepsImmediatelyAndUsesShorterStepsForShortMedia() {
        assertEquals(20_000L, TvPreviewSeekMath.remoteTarget(10_000, 3_600_000, true, 0))
        assertEquals(11_200L, TvPreviewSeekMath.remoteTarget(10_000, 120_000, true, 0))
        assertEquals(9_000L, TvPreviewSeekMath.remoteTarget(10_000, 60_000, false, 0))
    }

    @Test fun remoteHoldAcceleratesSmoothlyToItsMaximumSpeed() {
        val duration = 3_600_000L
        val atStart = TvPreviewSeekMath.remoteTarget(0, duration, true, 0)!!
        val nextUpdate = TvPreviewSeekMath.remoteTarget(0, duration, true, 33)!!
        val afterOne = TvPreviewSeekMath.remoteTarget(0, duration, true, 1_000)!!
        val afterTwo = TvPreviewSeekMath.remoteTarget(0, duration, true, 2_000)!!
        val afterFour = TvPreviewSeekMath.remoteTarget(0, duration, true, 4_000)!!
        val afterFive = TvPreviewSeekMath.remoteTarget(0, duration, true, 5_000)!!
        val afterSix = TvPreviewSeekMath.remoteTarget(0, duration, true, 6_000)!!
        assertTrue(nextUpdate - atStart in 1L..3_000L)
        assertTrue(afterTwo - afterOne > afterOne - atStart)
        assertEquals(648_000L, afterFive - afterFour)
        assertEquals(afterFive - afterFour, afterSix - afterFive)
    }

    @Test fun longRemotePressScalesToDurationAndStopsAtEitherEnd() {
        val shortTarget = TvPreviewSeekMath.remoteTarget(0, 120_000, true, 2_000)
        val longTarget = TvPreviewSeekMath.remoteTarget(0, 3_600_000, true, 2_000)
        assertEquals(9_200L, shortTarget)
        assertEquals(250_000L, longTarget)
        assertEquals(50_000L, TvPreviewSeekMath.remoteTarget(40_000, 50_000, true, 8_000))
        assertEquals(0L, TvPreviewSeekMath.remoteTarget(40_000, 50_000, false, 8_000))
    }
}
