package com.ai.playtv.ui.test.sourceentry

import java.util.Locale

/**
 * How a live channel's name is laid out on its generated cover: a large [mark], an optional channel
 * [number] set beside it in the accent colour, a small [caption] line, and a picture-quality [badge].
 * [family] seeds the colour so channels of one network (CCTV-1 … CCTV-17) share a palette sweep.
 *
 * Pure text heuristics over the name only; a name that fits no rule is shown whole as the mark.
 */
data class ChannelTitle(val mark: String, val number: String?, val caption: String?, val badge: String?,
    val family: String, val step: Int) {
    companion object {
        private val brackets = Regex("[\\[【(（]([^\\]】)）]*)[\\]】)）]")
        private val quality = Regex("(?i)(?<![A-Za-z0-9])(8K|4K|2160P|UHD|FHD|1080[PI]?|720P|HD|SD)(?![A-Za-z0-9])|超高清|超清|高清|蓝光|标清")
        private val networkNumber = Regex("^([A-Za-z]{2,6})[\\s\\-_]*(\\d{1,3}\\+?)(?:[\\s\\-_]+(.*))?$")
        private val acronymLead = Regex("^([A-Z][A-Z0-9&]{1,5})[\\s\\-_]+(.+)$")
        private val cjk = Regex("\\p{IsHan}")
        /** Longest first, so "新闻综合" wins over "综合". */
        private val cjkSuffixes = listOf("新闻综合", "公共新闻", "维语综合", "教科影院", "民生休闲", "经济生活", "钱江都市",
            "卫视", "新闻", "综合", "体育", "少儿", "国际", "影院", "都市", "经视", "珠江", "电影", "纪录", "财经", "综艺",
            "音乐", "戏曲", "科教", "频道")
        private val cctvCaptions = mapOf("1" to "综合", "2" to "财经", "3" to "综艺", "4" to "中文国际", "5" to "体育",
            "5+" to "体育赛事", "6" to "电影", "7" to "国防军事", "8" to "电视剧", "9" to "纪录", "10" to "科教",
            "11" to "戏曲", "12" to "社会与法", "13" to "新闻", "14" to "少儿", "15" to "音乐", "16" to "奥林匹克",
            "17" to "农业农村")

        fun parse(name: String): ChannelTitle {
            var badge: String? = null
            fun takeQuality(text: String): String = quality.replace(text) { match ->
                if (badge == null) badge = badgeFor(match.value)
                " "
            }
            // Bracketed notes are dropped, but a quality note inside them still becomes the badge.
            var text = brackets.replace(name) { takeQuality(it.groupValues[1]); " " }
            text = takeQuality(text).replace(Regex("\\s+"), " ").trim(' ', '-', '_', '·', '|')
            if (text.isEmpty()) text = name.trim()

            networkNumber.matchEntire(text)?.let { match ->
                val network = match.groupValues[1].uppercase(Locale.ROOT)
                val number = match.groupValues[2]
                val rest = match.groupValues[3].trim().ifEmpty { null }
                val caption = rest ?: if (network == "CCTV") cctvCaptions[number] else null
                return ChannelTitle(network, number, caption?.let(::captionCase), badge, network,
                    number.trimEnd('+').toIntOrNull() ?: 0)
            }
            acronymLead.matchEntire(text)?.let { match ->
                val lead = match.groupValues[1]
                return ChannelTitle(lead, null, captionCase(match.groupValues[2]), badge, lead, 0)
            }
            if (cjk.containsMatchIn(text) && !text.contains(' ')) {
                val suffix = cjkSuffixes.firstOrNull { text.endsWith(it) && text.length - it.length in 2..4 }
                // Short names stay whole, except satellite channels, which read best as "湖南" over "卫视".
                if (suffix != null && (text.length > 4 || suffix == "卫视")) {
                    val stem = text.dropLast(suffix.length)
                    return ChannelTitle(stem, null, suffix, badge, stem, 0)
                }
            }
            return ChannelTitle(text, null, null, badge, text, 0)
        }

        private fun badgeFor(token: String): String? = when (token.uppercase(Locale.ROOT)) {
            "8K" -> "8K"
            "4K", "2160P", "UHD", "超高清" -> "4K"
            "SD", "标清" -> null
            else -> "HD"
        }

        /** Latin captions read as small capitals; CJK stays as written. */
        private fun captionCase(text: String): String = if (cjk.containsMatchIn(text)) text else text.uppercase(Locale.ROOT)
    }
}
