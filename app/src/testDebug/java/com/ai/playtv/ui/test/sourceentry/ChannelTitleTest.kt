package com.ai.playtv.ui.test.sourceentry

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelTitleTest {
    private fun parts(name: String) = ChannelTitle.parse(name).let { listOf(it.mark, it.number, it.caption, it.badge) }

    @Test fun networkNumbersSplitAndCctvGetsItsChannelName() {
        assertEquals(listOf("CCTV", "1", "综合", null), parts("CCTV-1"))
        assertEquals(listOf("CCTV", "5+", "体育赛事", "HD"), parts("CCTV-5+ HD"))
        assertEquals(listOf("CCTV", "13", "新闻", null), parts("cctv13"))
        assertEquals(listOf("FRANCE", "24", "ESPAÑOL", null), parts("France 24 Español"))
        assertEquals(ChannelTitle.parse("CCTV-1").family, ChannelTitle.parse("CCTV-9").family)
    }

    @Test fun acronymsLeadAndTheRestBecomesTheCaption() {
        assertEquals(listOf("CGTN", null, "纪录", null), parts("CGTN 纪录"))
        assertEquals(listOf("BBC", null, "NEWS UK", null), parts("BBC News UK"))
        assertEquals(listOf("Al Jazeera English", null, null, null), parts("Al Jazeera English"))
        assertEquals(listOf("CGTN", null, null, null), parts("CGTN"))
    }

    @Test fun chineseNamesSplitOnKnownSuffixesOnlyWhenTheStemReadsAlone() {
        assertEquals(listOf("湖南", null, "卫视", null), parts("湖南卫视"))
        assertEquals(listOf("黑龙江", null, "卫视", null), parts("黑龙江卫视"))
        assertEquals(listOf("七台河", null, "新闻综合", null), parts("七台河新闻综合"))
        assertEquals(listOf("湖南经视", null, null, null), parts("湖南经视"))
        assertEquals(listOf("面包台", null, null, null), parts("面包台"))
    }

    @Test fun bracketsAndQualityTokensBecomeTheBadge() {
        assertEquals(listOf("浙江", null, "卫视", "4K"), parts("浙江卫视【超高清】"))
        assertEquals(listOf("Big Buck Bunny", null, null, null), parts("Big Buck Bunny（HLS）"))
        assertEquals(listOf("东方", null, "卫视", null), parts("东方卫视 标清"))
    }
}
