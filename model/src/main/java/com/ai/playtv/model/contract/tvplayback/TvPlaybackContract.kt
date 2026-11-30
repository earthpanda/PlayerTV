package com.ai.playtv.model.contract.tvplayback

import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState
import com.ai.playtv.model.bean.domain.player.DecoderPreference
import com.ai.playtv.model.bean.domain.player.EndAction
import com.ai.playtv.model.bean.domain.player.PictureMode
import com.ai.playtv.model.bean.domain.player.PlaybackSpeeds
import com.ai.playtv.model.bean.domain.player.PlayerMediaInfo
import com.ai.playtv.model.bean.domain.player.PlayerPreferences
import com.ai.playtv.model.bean.domain.player.PlayerTrack
import com.ai.playtv.model.bean.domain.player.SleepTimer
import com.ai.playtv.model.bean.domain.player.SubtitleSize
import com.ai.playtv.model.bean.domain.source.ImportedSource

data class TvPlaybackState(
    val phase: String = "INITIALIZING", val positionMs: Long = 0,
    val durationMs: Long? = null, val seekable: Boolean = false, val bufferedPercent: Int = 0,
    val error: String? = null, val activeId: String? = null, val activeName: String? = null,
    val imported: List<ImportedSource> = emptyList(), val importPartial: Boolean = false,
    val sourceResolving: Boolean = false,
    val audioWithoutVideo: Boolean = false,
    val hideVideo: Boolean = false,
    val discoveryRunning: Boolean = false, val discoveryFailed: Boolean = false,
    val discoveryRateLimited: Boolean = false, val historyFailed: Boolean = false,
    // Player settings (docs/feature/player-settings.md).
    val preferences: PlayerPreferences = PlayerPreferences(),
    /** Speed chosen for this page; applied to each programme that supports it. */
    val speed: Double = PlaybackSpeeds.NORMAL,
    /** The current programme can change speed and loop (prepared, seekable, known length: not live). */
    val adjustable: Boolean = false,
    val audioTracks: List<PlayerTrack> = emptyList(), val audioIndex: Int? = null,
    val subtitleTracks: List<PlayerTrack> = emptyList(), val subtitleIndex: Int? = null,
    /** Subtitle text to show now; null when subtitles are off or between lines. */
    val subtitleText: String? = null,
    /** Display aspect ratio of the current picture (width / height), once known. */
    val videoAspect: Double? = null,
    val media: PlayerMediaInfo = PlayerMediaInfo(),
    val sleep: SleepTimer = SleepTimer.OFF,
    /** [android.os.SystemClock.elapsedRealtime] at which a timed sleep closes the page. */
    val sleepAtElapsedMs: Long? = null,
) : UiState
sealed interface TvPlaybackEvent : UiEvent {
    data object Toggle : TvPlaybackEvent
    data class SetPlaying(val playing: Boolean) : TvPlaybackEvent
    data class Seek(val deltaMs: Long) : TvPlaybackEvent
    data class SeekTo(val positionMs: Long) : TvPlaybackEvent
    data class SelectImported(val source: ImportedSource) : TvPlaybackEvent
    data object Background : TvPlaybackEvent
    data class SetPictureMode(val mode: PictureMode) : TvPlaybackEvent
    data class SetSpeed(val speed: Double) : TvPlaybackEvent
    data class SelectAudioTrack(val index: Int) : TvPlaybackEvent
    /** Null turns subtitles off. */
    data class SelectSubtitleTrack(val index: Int?) : TvPlaybackEvent
    data class SetSubtitleSize(val size: SubtitleSize) : TvPlaybackEvent
    data class SetEndAction(val action: EndAction) : TvPlaybackEvent
    data class SetSleepTimer(val timer: SleepTimer) : TvPlaybackEvent
    data class SetDecoder(val decoder: DecoderPreference) : TvPlaybackEvent
}
sealed interface TvPlaybackEffect : UiEffect {
    data object ServerForbidden : TvPlaybackEffect
    /** The player refused a setting; [setting] names it (SPEED, AUDIO, SUBTITLE, LOOP, SAVE). */
    data class SettingRejected(val setting: String) : TvPlaybackEffect
    /** The sleep timer ran out: playback is paused and the page should close. */
    data object SleepFinished : TvPlaybackEffect
}
