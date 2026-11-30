package com.ai.playtv.model.bean.domain.player

/** How the picture fills the screen (docs/feature/player-settings.md). */
enum class PictureMode { FIT, FILL, STRETCH, RATIO_16_9, RATIO_4_3 }

/** Subtitle text size; the player page draws subtitle text itself. */
enum class SubtitleSize { SMALL, STANDARD, LARGE, EXTRA }

/** What happens when a programme plays to its end. */
enum class EndAction { NEXT, REPEAT, STOP }

/** Decoder used when a programme is loaded. */
enum class DecoderPreference { AUTO, HARDWARE, SOFTWARE }

/** Sleep timer for the current player page; [END_OF_ITEM] closes when the current programme ends. */
enum class SleepTimer(val minutes: Int?) { OFF(null), M15(15), M30(30), M60(60), M90(90), END_OF_ITEM(null) }

/** Settings kept between player pages; everything else lasts for one page only. */
data class PlayerPreferences(
    val picture: PictureMode = PictureMode.FIT,
    val subtitleSize: SubtitleSize = SubtitleSize.STANDARD,
    val endAction: EndAction = EndAction.NEXT,
    val decoder: DecoderPreference = DecoderPreference.AUTO,
)

/** Speeds offered by the settings panel, within the player's supported 0.5–2.0 range. */
object PlaybackSpeeds {
    val all = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)
    const val NORMAL = 1.0
}

/** A track of the current programme as the settings panel lists it. */
data class PlayerTrack(val index: Int, val title: String?, val language: String?, val codec: String?)

/** Read-only facts about the current programme for the settings panel's info block. */
data class PlayerMediaInfo(
    val width: Int? = null, val height: Int? = null, val videoCodec: String? = null, val frameRate: Double? = null,
    val audioCodec: String? = null, val channels: Int? = null, val sampleRateHz: Int? = null,
    /** Whether the video decoder in use is a hardware one; null before one is known. */
    val hardwareDecoding: Boolean? = null,
)
