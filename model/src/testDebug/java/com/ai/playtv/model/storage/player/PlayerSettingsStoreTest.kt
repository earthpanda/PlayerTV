package com.ai.playtv.model.storage.player

import com.ai.playtv.model.bean.domain.player.DecoderPreference
import com.ai.playtv.model.bean.domain.player.EndAction
import com.ai.playtv.model.bean.domain.player.PictureMode
import com.ai.playtv.model.bean.domain.player.PlayerPreferences
import com.ai.playtv.model.bean.domain.player.SubtitleSize
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSettingsStoreTest {
    @Test fun roundTripsAndKeepsKnownValuesWhenOneIsUnknown() {
        val saved = PlayerPreferences(PictureMode.FILL, SubtitleSize.LARGE, EndAction.STOP, DecoderPreference.SOFTWARE)
        assertEquals(saved, PlayerSettingsStore.decode(PlayerSettingsStore.encode(saved)))
        val partly = PlayerSettingsStore.decode("""{"picture":"ZOOM_200","subtitleSize":"EXTRA"}""")
        assertEquals(PlayerPreferences(subtitleSize = SubtitleSize.EXTRA), partly)
        assertNull(PlayerSettingsStore.decode("not json ["))
    }

    @Test fun saveThenLoadFromAFreshStore() = runBlocking {
        val directory = Files.createTempDirectory("player-settings").toFile()
        try {
            val saved = PlayerPreferences(picture = PictureMode.RATIO_4_3)
            PlayerSettingsStore { directory }.save(saved)
            assertEquals(saved, PlayerSettingsStore { directory }.load())
            assertEquals(PlayerPreferences(), PlayerSettingsStore { File(directory, "empty") }.load())
        } finally { directory.deleteRecursively() }
    }
}
