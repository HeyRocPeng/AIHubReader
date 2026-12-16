package com.peng.ainewshub.widget

import com.peng.ainewshub.data.repo.OverviewDigest
import com.peng.ainewshub.data.repo.OverviewEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * 纸墨台历小组件纯逻辑契约（无 Android 框架依赖，秒级运行）。
 */
class DailyCalendarLogicTest {

    private val shanghai: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    @Test
    fun `resolve 按桌面宽高正确匹配 2x2 与 4x2 与 4x4 三档布局`() {
        assertEquals(WidgetLayoutMode.WIDE_4X2, WidgetLayoutMode.resolve(0, 0))
        assertEquals(WidgetLayoutMode.COMPACT_2X2, WidgetLayoutMode.resolve(150, 150))
        assertEquals(WidgetLayoutMode.WIDE_4X2, WidgetLayoutMode.resolve(320, 150))
        assertEquals(WidgetLayoutMode.FULL_4X4, WidgetLayoutMode.resolve(320, 310))
        // 窄高极端形态不误判为 4x4，安全落回 4x2
        assertEquals(WidgetLayoutMode.WIDE_4X2, WidgetLayoutMode.resolve(150, 310))
    }

    @Test
    fun `buildDateInfo 准确计算工作日与周末红字标记及年度进度`() {
        // 2026-12-17 星期四（第 351/365 天，96%）
        val thu = Calendar.getInstance(shanghai).apply {
            set(2026, Calendar.DECEMBER, 17, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val thuInfo = DailyCalendarLogic.buildDateInfo(thu, shanghai) { _, _ -> "十一月初九" }
        assertEquals("2026-12-17", thuInfo.dateKey)
        assertEquals(17, thuInfo.dayOfMonth)
        assertEquals(11, thuInfo.monthIndex)
        assertEquals(3, thuInfo.weekdayIndex)
        assertEquals(351, thuInfo.dayOfYear)
        assertEquals(96, thuInfo.yearProgressPercent)
        assertFalse(thuInfo.isWeekend)
        assertEquals("十一月初九", thuInfo.lunarLabel)

        // 2026-12-19 星期六（周末应触发红字日期）
        val sat = Calendar.getInstance(shanghai).apply {
            set(2026, Calendar.DECEMBER, 19, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val satInfo = DailyCalendarLogic.buildDateInfo(sat, shanghai) { _, _ -> "" }
        assertEquals(5, satInfo.weekdayIndex)
        assertTrue(satInfo.isWeekend)
    }

    @Test
    fun `buildMonthGrid 准确生成周一首列月历矩阵并覆盖闰年与 6 周月份`() {
        // 2026 年 12 月：12 月 1 日为周二，共 31 天，跨 5 周
        val dec2026 = DailyCalendarLogic.buildMonthGrid(2026, Calendar.DECEMBER, 17)
        assertEquals(5, dec2026.weeks.size)
        assertEquals(listOf(null, 1, 2, 3, 4, 5, 6), dec2026.weeks.first())
        assertEquals(listOf(28, 29, 30, 31, null, null, null), dec2026.weeks.last())

        // 2024 年 2 月（闰年 29 天，2 月 1 日为周四）
        val feb2024 = DailyCalendarLogic.buildMonthGrid(2024, Calendar.FEBRUARY, 29)
        assertEquals(29, feb2024.weeks.flatten().filterNotNull().last())
        assertEquals(listOf(null, null, null, 1, 2, 3, 4), feb2024.weeks.first())

        // 2026 年 8 月：8 月 1 日为周六，共 31 天，跨 6 周
        val aug2026 = DailyCalendarLogic.buildMonthGrid(2026, Calendar.AUGUST, 1)
        assertEquals(6, aug2026.weeks.size)
        assertEquals(listOf(null, null, null, null, null, 1, 2), aug2026.weeks.first())
        assertEquals(listOf(31, null, null, null, null, null, null), aug2026.weeks.last())
    }

    @Test
    fun `formatLunarMonthDay 覆盖初一初十二十廿一三十与闰月边界`() {
        assertEquals("正月初一", DailyCalendarLogic.formatLunarMonthDay(0, false, 1))
        assertEquals("十一月初九", DailyCalendarLogic.formatLunarMonthDay(10, false, 9))
        assertEquals("腊月初十", DailyCalendarLogic.formatLunarMonthDay(11, false, 10))
        assertEquals("五月十五", DailyCalendarLogic.formatLunarMonthDay(4, false, 15))
        assertEquals("八月二十", DailyCalendarLogic.formatLunarMonthDay(7, false, 20))
        assertEquals("腊月廿三", DailyCalendarLogic.formatLunarMonthDay(11, false, 23))
        assertEquals("腊月三十", DailyCalendarLogic.formatLunarMonthDay(11, false, 30))
        assertEquals("闰六月初一", DailyCalendarLogic.formatLunarMonthDay(5, true, 1))
        assertEquals("", DailyCalendarLogic.formatLunarMonthDay(-1, false, 1))
        assertEquals("", DailyCalendarLogic.formatLunarMonthDay(0, false, 31))
    }

    @Test
    fun `extractLeadStory 跳过无效条目并只取首条有效头版`() {
        val digest = OverviewDigest(
            items = listOf(
                OverviewEntry("bad", "   ", "https://example.com/0", "", "", true),
                OverviewEntry("openai-anthropic-news", "头版标题", "https://example.com/1", "", "", true),
                OverviewEntry("github-trending", "次条", "https://example.com/2", "", "", false)
            ),
            generatedAt = 1L,
            dataFetchedAt = 1L,
            digest = "",
            missingSources = emptyList()
        )
        val lead = DailyCalendarLogic.extractLeadStory(digest)!!
        assertEquals("头版标题", lead.title)
        assertEquals("openai-anthropic-news", lead.source)
        assertEquals("https://example.com/1", lead.url)
        assertTrue(lead.breaking)
        assertNull(DailyCalendarLogic.extractLeadStory(null))
    }

    @Test
    fun `encodeDigestJson 与 decodeDigestJson 完整往返并容忍损坏输入`() {
        val original = OverviewDigest(
            items = listOf(
                OverviewEntry(
                    source = "openai-anthropic-news",
                    title = "OpenAI 报告 confession 监控器或存在自袒护迹象",
                    url = "https://example.com/a",
                    metrics = "",
                    comment = "",
                    breaking = true
                ),
                OverviewEntry(
                    source = "github-trending",
                    title = "次条不进轻量缓存",
                    url = "https://example.com/b",
                    metrics = "",
                    comment = "",
                    breaking = false
                )
            ),
            generatedAt = 1765846800000L,
            dataFetchedAt = 1765846500000L,
            digest = "",
            missingSources = emptyList()
        )
        val encoded = DailyCalendarLogic.encodeDigestJson(original)
        val decoded = DailyCalendarLogic.decodeDigestJson(encoded)!!
        // 仅持久化第 1 条头版，保持轻量
        assertEquals(1, decoded.items.size)
        assertEquals(original.items[0].title, decoded.items[0].title)
        assertTrue(decoded.items[0].breaking)
        assertEquals(original.generatedAt, decoded.generatedAt)

        assertNull(DailyCalendarLogic.decodeDigestJson(null))
        assertNull(DailyCalendarLogic.decodeDigestJson("{broken"))
        assertNull(DailyCalendarLogic.decodeDigestJson("""{"items":[]}"""))
    }
}
