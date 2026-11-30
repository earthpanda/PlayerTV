package com.ai.playtv.ui.test.tvplayback

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.leanback.widget.VerticalGridView
import com.ai.playtv.R
import com.ai.playtv.model.bean.domain.player.DecoderPreference
import com.ai.playtv.model.bean.domain.player.EndAction
import com.ai.playtv.model.bean.domain.player.PictureMode
import com.ai.playtv.model.bean.domain.player.PlaybackSpeeds
import com.ai.playtv.model.bean.domain.player.PlayerTrack
import com.ai.playtv.model.bean.domain.player.SleepTimer
import com.ai.playtv.model.bean.domain.player.SubtitleSize
import com.ai.playtv.model.contract.tvplayback.TvPlaybackEvent
import com.ai.playtv.model.contract.tvplayback.TvPlaybackState
import com.ai.playtv.ui.test.sourceentry.MediaTitle
import java.util.Locale
import kotlin.math.ceil

/**
 * The player settings panel (docs/feature/player-settings.md): a first level of grouped settings
 * whose values ◀ ▶ step in place, and a second level listing one setting's options. Owned by the
 * player activity; it only builds rows from the page state and sends [TvPlaybackEvent]s.
 */
class PlayerSettingsPanel(
    private val context: Context,
    private val overlay: View,
    private val title: TextView,
    private val subtitle: TextView,
    private val hint: TextView,
    private val list: VerticalGridView,
    private val send: (TvPlaybackEvent) -> Unit,
) {
    /** Setting whose options are listed; null on the first level. */
    private var level: SettingKey? = null
    private var state = TvPlaybackState()
    private val adapter = PlayerSettingsAdapter(
        onStep = { key, delta -> PlayerSettingsMenu.step(PlayerSettingsMenu.choice(key, state), delta)?.let { choose(key, it, stay = true) } },
        onOpen = { key -> showOptions(key) },
        onChoose = { key, id -> choose(key, id, stay = false) },
    )

    val visible: Boolean get() = overlay.visibility == View.VISIBLE

    init {
        list.setNumColumns(1)
        list.itemAnimator = null
        list.adapter = adapter
    }

    fun open() {
        level = null
        overlay.visibility = View.VISIBLE
        rebuild { entries -> focus(entries.indexOfFirst { it is SettingsEntry.Row }) }
    }

    fun close() {
        overlay.visibility = View.GONE
        level = null
    }

    /** Back: from options to the settings, otherwise false so the caller closes the panel. */
    fun back(): Boolean {
        val from = level ?: return false
        level = null
        rebuild { entries -> focus(entries.indexOfFirst { it is SettingsEntry.Row && it.setting == from }) }
        return true
    }

    fun render(state: TvPlaybackState) {
        this.state = state
        if (visible) rebuild()
    }

    private fun showOptions(key: SettingKey) {
        level = key
        rebuild { entries -> focus(entries.indexOfFirst { it is SettingsEntry.Option && it.selected }) }
    }

    private fun choose(key: SettingKey, id: String, stay: Boolean) {
        PlayerSettingsMenu.event(key, id)?.let(send)
        if (!stay) back()
    }

    private fun rebuild(after: ((List<SettingsEntry>) -> Unit)? = null) {
        val key = level
        title.text = if (key == null) context.getString(R.string.s_settings_title) else "‹  " + label(key)
        subtitle.text = state.activeName?.let(MediaTitle::label).orEmpty()
        hint.setText(if (key == null) R.string.s_settings_hint_rows else R.string.s_settings_hint_options)
        val entries = if (key == null) settings() else options(key)
        adapter.submitList(entries) { after?.invoke(entries) }
    }

    private fun focus(index: Int) {
        val target = index.coerceAtLeast(0)
        list.setSelectedPosition(target)
        list.post {
            if (visible) list.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus() ?: list.requestFocus()
        }
    }

    private fun settings(): List<SettingsEntry> = buildList {
        add(SettingsEntry.Header(context.getString(R.string.s_settings_group_picture)))
        add(row(SettingKey.PICTURE))
        add(SettingsEntry.Header(context.getString(R.string.s_settings_group_playback)))
        add(row(SettingKey.SPEED)); add(row(SettingKey.END_ACTION)); add(row(SettingKey.SLEEP))
        add(SettingsEntry.Header(context.getString(R.string.s_settings_group_audio)))
        add(row(SettingKey.AUDIO)); add(row(SettingKey.SUBTITLE)); add(row(SettingKey.SUBTITLE_SIZE))
        add(SettingsEntry.Header(context.getString(R.string.s_settings_group_advanced)))
        add(row(SettingKey.DECODER))
        add(SettingsEntry.Header(context.getString(R.string.s_settings_group_info)))
        add(SettingsEntry.Info(info()))
    }

    private fun row(key: SettingKey): SettingsEntry.Row {
        val choice = PlayerSettingsMenu.choice(key, state)
        val value = if (choice.enabled) currentValue(key, choice) else unavailable(key)
        return SettingsEntry.Row(key, label(key), value, choice.enabled,
            PlayerSettingsMenu.canStep(choice, -1), PlayerSettingsMenu.canStep(choice, 1))
    }

    private fun options(key: SettingKey): List<SettingsEntry> {
        val choice = PlayerSettingsMenu.choice(key, state)
        return choice.ids.map { id ->
            val (name, detail) = option(key, id)
            SettingsEntry.Option(key, id, name, detail, id == choice.currentId)
        }
    }

    private fun currentValue(key: SettingKey, choice: SettingChoice): String = when (key) {
        SettingKey.SLEEP -> sleepValue()
        else -> choice.currentId?.let { option(key, it).first }.orEmpty()
    }

    /** Why a setting cannot change right now. */
    private fun unavailable(key: SettingKey): String = context.getString(when (key) {
        SettingKey.SPEED -> if (state.sourceResolving || state.phase == "PREPARING" || state.phase == "INITIALIZING")
            R.string.s_setting_preparing else R.string.s_setting_live
        SettingKey.AUDIO -> if (state.audioTracks.isEmpty()) R.string.s_setting_preparing else R.string.s_setting_single_track
        SettingKey.SUBTITLE -> R.string.s_setting_no_subtitles
        else -> R.string.s_setting_preparing
    }).let { reason ->
        // A single track is still worth naming: "中文 · 仅一条".
        if (key == SettingKey.AUDIO && state.audioTracks.size == 1) "${trackName(state.audioTracks[0], 0, audio = true)} · $reason" else reason
    }

    private fun label(key: SettingKey): String = context.getString(when (key) {
        SettingKey.PICTURE -> R.string.s_setting_picture
        SettingKey.SPEED -> R.string.s_setting_speed
        SettingKey.END_ACTION -> R.string.s_setting_end
        SettingKey.SLEEP -> R.string.s_setting_sleep
        SettingKey.AUDIO -> R.string.s_setting_audio
        SettingKey.SUBTITLE -> R.string.s_setting_subtitle
        SettingKey.SUBTITLE_SIZE -> R.string.s_setting_subtitle_size
        SettingKey.DECODER -> R.string.s_setting_decoder
    })

    /** Name and optional note of one option. */
    private fun option(key: SettingKey, id: String): Pair<String, String?> {
        fun s(res: Int) = context.getString(res)
        return when (key) {
            SettingKey.PICTURE -> when (PictureMode.valueOf(id)) {
                PictureMode.FIT -> s(R.string.s_picture_fit) to s(R.string.s_picture_fit_detail)
                PictureMode.FILL -> s(R.string.s_picture_fill) to s(R.string.s_picture_fill_detail)
                PictureMode.STRETCH -> s(R.string.s_picture_stretch) to s(R.string.s_picture_stretch_detail)
                PictureMode.RATIO_16_9 -> s(R.string.s_picture_16_9) to null
                PictureMode.RATIO_4_3 -> s(R.string.s_picture_4_3) to null
            }
            SettingKey.SPEED -> context.getString(R.string.s_speed_value, id) to
                (if (id.toDouble() == PlaybackSpeeds.NORMAL) s(R.string.s_speed_normal) else null)
            SettingKey.END_ACTION -> s(when (EndAction.valueOf(id)) {
                EndAction.NEXT -> R.string.s_end_next
                EndAction.REPEAT -> R.string.s_end_repeat
                EndAction.STOP -> R.string.s_end_stop
            }) to null
            SettingKey.SLEEP -> SleepTimer.valueOf(id).let { timer ->
                when {
                    timer == SleepTimer.OFF -> s(R.string.s_sleep_off)
                    timer == SleepTimer.END_OF_ITEM -> s(R.string.s_sleep_end)
                    else -> context.resources.getQuantityString(R.plurals.s_sleep_minutes, timer.minutes!!, timer.minutes)
                } to (if (timer == state.sleep && timer.minutes != null) sleepValue() else null)
            }
            SettingKey.AUDIO -> state.audioTracks.withIndex().firstOrNull { it.value.index.toString() == id }
                ?.let { (position, track) -> trackName(track, position, audio = true) to trackDetail(track) } ?: (id to null)
            SettingKey.SUBTITLE -> if (id == PlayerSettingsMenu.SUBTITLE_OFF) s(R.string.s_subtitle_off) to null
                else state.subtitleTracks.withIndex().firstOrNull { it.value.index.toString() == id }
                    ?.let { (position, track) -> trackName(track, position, audio = false) to trackDetail(track) } ?: (id to null)
            SettingKey.SUBTITLE_SIZE -> s(when (SubtitleSize.valueOf(id)) {
                SubtitleSize.SMALL -> R.string.s_subtitle_small
                SubtitleSize.STANDARD -> R.string.s_subtitle_standard
                SubtitleSize.LARGE -> R.string.s_subtitle_large
                SubtitleSize.EXTRA -> R.string.s_subtitle_extra
            }) to null
            SettingKey.DECODER -> when (DecoderPreference.valueOf(id)) {
                DecoderPreference.AUTO -> s(R.string.s_decoder_auto) to s(R.string.s_decoder_auto_detail)
                DecoderPreference.HARDWARE -> s(R.string.s_decoder_hardware) to s(R.string.s_decoder_hardware_detail)
                DecoderPreference.SOFTWARE -> s(R.string.s_decoder_software) to s(R.string.s_decoder_software_detail)
            }
        }
    }

    private fun sleepValue(): String {
        val at = state.sleepAtElapsedMs
        return when {
            state.sleep == SleepTimer.OFF -> context.getString(R.string.s_sleep_off)
            state.sleep == SleepTimer.END_OF_ITEM -> context.getString(R.string.s_sleep_end)
            at != null -> {
                val minutes = ceil((at - SystemClock.elapsedRealtime()).coerceAtLeast(0) / 60_000.0).toInt().coerceAtLeast(1)
                context.resources.getQuantityString(R.plurals.s_sleep_remaining, minutes, minutes)
            }
            else -> context.getString(R.string.s_sleep_off)
        }
    }

    /** The track's own title, else its language, else "Track N". */
    private fun trackName(track: PlayerTrack, position: Int, audio: Boolean): String =
        track.title?.trim()?.takeIf { it.isNotEmpty() } ?: languageName(track.language)
            ?: context.getString(if (audio) R.string.s_track_number else R.string.s_subtitle_number, position + 1)

    private fun trackDetail(track: PlayerTrack): String? {
        val titled = !track.title.isNullOrBlank()
        return listOfNotNull(if (titled) languageName(track.language) else null, track.codec?.takeIf { it.isNotBlank() })
            .joinToString(" · ").ifEmpty { null }
    }

    private fun info(): String {
        val media = state.media
        val video = listOfNotNull(
            if (media.width != null && media.height != null) "${media.width}×${media.height}" else null,
            media.videoCodec,
            media.frameRate?.let { if (it % 1.0 == 0.0) "${it.toInt()} fps" else String.format(Locale.ROOT, "%.2f fps", it) },
        ).joinToString(" · ")
        val audio = listOfNotNull(
            media.audioCodec,
            media.channels?.let { context.resources.getQuantityString(R.plurals.s_info_channels, it, it) },
            media.sampleRateHz?.let { if (it % 1000 == 0) "${it / 1000} kHz" else String.format(Locale.ROOT, "%.1f kHz", it / 1000.0) },
        ).joinToString(" · ")
        val decoding = media.hardwareDecoding?.let { context.getString(if (it) R.string.s_info_hardware else R.string.s_info_software) }
        if (video.isEmpty() && audio.isEmpty() && decoding == null) return context.getString(R.string.s_info_waiting)
        return listOfNotNull(
            video.ifEmpty { null }?.let { context.getString(R.string.s_info_video) + "　" + it },
            audio.ifEmpty { null }?.let { context.getString(R.string.s_info_audio) + "　" + it },
            decoding?.let { context.getString(R.string.s_info_decoding) + "　" + it },
        ).joinToString("\n")
    }

    private companion object {
        /** ISO 639-2 codes (terminology and bibliographic) to the language they name. */
        val languages: Map<String, Locale> by lazy {
            val map = mutableMapOf<String, Locale>()
            for (code in Locale.getISOLanguages()) {
                val locale = Locale(code)
                map[code] = locale
                runCatching { locale.isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { map[it] = locale }
            }
            mapOf("chi" to "zh", "fre" to "fr", "ger" to "de", "dut" to "nl", "cze" to "cs", "gre" to "el", "per" to "fa",
                "rum" to "ro", "slo" to "sk", "wel" to "cy", "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my",
                "geo" to "ka", "ice" to "is", "mac" to "mk", "mao" to "mi", "may" to "ms", "tib" to "bo")
                .forEach { (code, language) -> map[code] = Locale(language) }
            map
        }

        fun languageName(code: String?): String? {
            val key = code?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() && it != "und" } ?: return null
            val locale = languages[key] ?: languages[key.substringBefore('-')] ?: return null
            return locale.getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() && !it.equals(key, true) }
        }
    }
}
