package com.ai.playtv.ui.test.tvplayback

import com.ai.playtv.model.bean.domain.player.EndAction
import com.ai.playtv.model.bean.domain.player.PictureMode
import com.ai.playtv.model.bean.domain.player.PlayerPreferences
import com.ai.playtv.model.bean.domain.player.PlayerTrack
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceKind
import com.ai.playtv.model.contract.tvplayback.TvPlaybackEvent
import com.ai.playtv.model.contract.tvplayback.TvPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSettingsTest {
    @Test fun fitKeepsRatioAndFillCoversTheScreen() {
        // 4:3 picture on a 1920×1080 screen.
        assertEquals(PictureFrame(1440, 1080, 1f, 1f), PictureGeometry.frame(PictureMode.FIT, 4.0 / 3, 1920, 1080))
        val fill = PictureGeometry.frame(PictureMode.FILL, 4.0 / 3, 1920, 1080)
        assertEquals(1440, fill.width)
        assertEquals(fill.scaleX, fill.scaleY)
        assertEquals(1920f, fill.width * fill.scaleX, 0.5f)
        // 2.39:1 picture filled: the height decides, the sides overflow and are clipped.
        val wide = PictureGeometry.frame(PictureMode.FILL, 2.39, 1920, 1080)
        assertEquals(1080f, wide.height * wide.scaleY, 0.5f)
    }

    @Test fun stretchAndForcedRatiosScaleUnequally() {
        val stretch = PictureGeometry.frame(PictureMode.STRETCH, 4.0 / 3, 1920, 1080)
        assertEquals(1920f, stretch.width * stretch.scaleX, 0.5f)
        assertEquals(1080f, stretch.height * stretch.scaleY, 0.5f)
        val forced = PictureGeometry.frame(PictureMode.RATIO_4_3, 16.0 / 9, 1920, 1080)
        assertEquals(4.0 / 3, (forced.width * forced.scaleX / (forced.height * forced.scaleY)).toDouble(), 0.01)
        assertEquals(1080f, forced.height * forced.scaleY, 0.5f)
    }

    @Test fun unknownRatioUsesTheWholeScreen() {
        assertEquals(PictureFrame(1920, 1080, 1f, 1f), PictureGeometry.frame(PictureMode.FILL, null, 1920, 1080))
    }

    @Test fun steppingStopsAtTheEndsAndSkipsDisabledSettings() {
        val state = TvPlaybackState(adjustable = true, speed = 2.0)
        val speed = PlayerSettingsMenu.choice(SettingKey.SPEED, state)
        assertNull(PlayerSettingsMenu.step(speed, 1))
        assertEquals("1.5", PlayerSettingsMenu.step(speed, -1))
        assertNull(PlayerSettingsMenu.step(PlayerSettingsMenu.choice(SettingKey.SPEED, state.copy(adjustable = false)), -1))
        val picture = PlayerSettingsMenu.choice(SettingKey.PICTURE, state)
        assertEquals("FILL", PlayerSettingsMenu.step(picture, 1))
        assertNull(PlayerSettingsMenu.step(picture, -1))
    }

    @Test fun tracksAndSubtitlesMapToEvents() {
        val tracks = listOf(PlayerTrack(0, null, "chi", "AAC"), PlayerTrack(1, "English", "eng", "AAC"))
        val state = TvPlaybackState(audioTracks = tracks, audioIndex = 0, subtitleTracks = tracks.take(1), subtitleIndex = null)
        val audio = PlayerSettingsMenu.choice(SettingKey.AUDIO, state)
        assertEquals(listOf("0", "1"), audio.ids)
        assertEquals(TvPlaybackEvent.SelectAudioTrack(1), PlayerSettingsMenu.event(SettingKey.AUDIO, PlayerSettingsMenu.step(audio, 1)!!))
        val subtitle = PlayerSettingsMenu.choice(SettingKey.SUBTITLE, state)
        assertEquals(PlayerSettingsMenu.SUBTITLE_OFF, subtitle.currentId)
        assertEquals(TvPlaybackEvent.SelectSubtitleTrack(null), PlayerSettingsMenu.event(SettingKey.SUBTITLE, PlayerSettingsMenu.SUBTITLE_OFF))
        assertFalse(PlayerSettingsMenu.choice(SettingKey.AUDIO, state.copy(audioTracks = tracks.take(1))).enabled)
        assertEquals(TvPlaybackEvent.SetEndAction(EndAction.STOP), PlayerSettingsMenu.event(SettingKey.END_ACTION, "STOP"))
        assertEquals("1.25", PlayerSettingsMenu.speedId(1.2499))
    }

    @Test fun nextPlayableSkipsUnplayableAndStopsAtTheEnd() {
        fun item(id: String) = ImportedSource(id, id, "https://example.org/$id.mp4", SourceKind.MEDIA)
        val items = listOf(item("a"), item("bad"), item("c"))
        assertEquals("c", nextPlayable(items, "a") { it.id != "bad" }?.id)
        assertNull(nextPlayable(items, "c") { true })
        assertNull(nextPlayable(items, "missing") { true })
        assertEquals(EndAction.NEXT, PlayerPreferences().endAction)
    }
}
