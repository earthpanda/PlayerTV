package com.ai.playtv.ui.test.tvplayback

import com.ai.playtv.model.bean.domain.player.DecoderPreference
import com.ai.playtv.model.bean.domain.player.EndAction
import com.ai.playtv.model.bean.domain.player.PictureMode
import com.ai.playtv.model.bean.domain.player.PlaybackSpeeds
import com.ai.playtv.model.bean.domain.player.SleepTimer
import com.ai.playtv.model.bean.domain.player.SubtitleSize
import com.ai.playtv.model.contract.tvplayback.TvPlaybackEvent
import com.ai.playtv.model.contract.tvplayback.TvPlaybackState

/** The settings rows of the player's settings panel, in panel order. */
enum class SettingKey { PICTURE, SPEED, END_ACTION, SLEEP, AUDIO, SUBTITLE, SUBTITLE_SIZE, DECODER }

/** The options of one setting as ids, the current one, and whether the setting can change now. */
data class SettingChoice(val key: SettingKey, val ids: List<String>, val currentId: String?, val enabled: Boolean) {
    val currentIndex: Int get() = ids.indexOf(currentId)
}

/**
 * Option lists and stepping for the settings panel, independent of views and strings. Ids are enum
 * names, speeds as written ("1.25"), track indexes, or [SUBTITLE_OFF].
 */
object PlayerSettingsMenu {
    const val SUBTITLE_OFF = "off"

    fun choice(key: SettingKey, state: TvPlaybackState): SettingChoice = when (key) {
        SettingKey.PICTURE -> SettingChoice(key, PictureMode.entries.map { it.name }, state.preferences.picture.name, true)
        SettingKey.SPEED -> SettingChoice(key, PlaybackSpeeds.all.map(::speedId), speedId(state.speed), state.adjustable)
        SettingKey.END_ACTION -> SettingChoice(key, EndAction.entries.map { it.name }, state.preferences.endAction.name, true)
        SettingKey.SLEEP -> SettingChoice(key, SleepTimer.entries.map { it.name }, state.sleep.name, true)
        SettingKey.AUDIO -> SettingChoice(key, state.audioTracks.map { it.index.toString() }, state.audioIndex?.toString(),
            state.audioTracks.size > 1)
        SettingKey.SUBTITLE -> SettingChoice(key, listOf(SUBTITLE_OFF) + state.subtitleTracks.map { it.index.toString() },
            state.subtitleIndex?.toString() ?: SUBTITLE_OFF, state.subtitleTracks.isNotEmpty())
        SettingKey.SUBTITLE_SIZE -> SettingChoice(key, SubtitleSize.entries.map { it.name }, state.preferences.subtitleSize.name, true)
        SettingKey.DECODER -> SettingChoice(key, DecoderPreference.entries.map { it.name }, state.preferences.decoder.name, true)
    }

    /** The neighbouring option [delta] steps away, stopping at either end; null when nothing would change. */
    fun step(choice: SettingChoice, delta: Int): String? {
        if (!choice.enabled || choice.ids.isEmpty()) return null
        val from = choice.currentIndex.takeIf { it >= 0 } ?: return choice.ids.first()
        val to = (from + delta).coerceIn(0, choice.ids.lastIndex)
        return if (to == from) null else choice.ids[to]
    }

    fun canStep(choice: SettingChoice, delta: Int): Boolean = step(choice, delta) != null

    fun event(key: SettingKey, id: String): TvPlaybackEvent? = when (key) {
        SettingKey.PICTURE -> PictureMode.entries.firstOrNull { it.name == id }?.let(TvPlaybackEvent::SetPictureMode)
        SettingKey.SPEED -> id.toDoubleOrNull()?.let(TvPlaybackEvent::SetSpeed)
        SettingKey.END_ACTION -> EndAction.entries.firstOrNull { it.name == id }?.let(TvPlaybackEvent::SetEndAction)
        SettingKey.SLEEP -> SleepTimer.entries.firstOrNull { it.name == id }?.let(TvPlaybackEvent::SetSleepTimer)
        SettingKey.AUDIO -> id.toIntOrNull()?.let(TvPlaybackEvent::SelectAudioTrack)
        SettingKey.SUBTITLE -> if (id == SUBTITLE_OFF) TvPlaybackEvent.SelectSubtitleTrack(null)
            else id.toIntOrNull()?.let { TvPlaybackEvent.SelectSubtitleTrack(it) }
        SettingKey.SUBTITLE_SIZE -> SubtitleSize.entries.firstOrNull { it.name == id }?.let(TvPlaybackEvent::SetSubtitleSize)
        SettingKey.DECODER -> DecoderPreference.entries.firstOrNull { it.name == id }?.let(TvPlaybackEvent::SetDecoder)
    }

    /** The closest offered speed, so a speed reported as 1.2499 still marks 1.25. */
    fun speedId(speed: Double): String = PlaybackSpeeds.all.minByOrNull { kotlin.math.abs(it - speed) }!!.toString()
}
