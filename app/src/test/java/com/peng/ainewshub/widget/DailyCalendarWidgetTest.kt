package com.peng.ainewshub.widget

import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.peng.ainewshub.R
import com.peng.ainewshub.data.repo.OverviewDigest
import com.peng.ainewshub.data.repo.OverviewEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Calendar
import java.util.TimeZone

/**
 * 纸墨台历小组件 Android 框架层契约（Robolectric）：
 * 覆盖 ICU 农历换算、轻量缓存读写、4×4 迷你月历 Canvas 渲染及三尺寸 RemoteViews 膨胀验证。
 */
@RunWith(RobolectricTestRunner::class)
class DailyCalendarWidgetTest {

    private val shanghai: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    @Test
    fun `formatLunarDate 基于 ICU ChineseCalendar 准确换算春节与普通公历日`() {
        val cny2026 = Calendar.getInstance(shanghai).apply {
            set(2026, Calendar.FEBRUARY, 17, 12, 0, 0)
        }.timeInMillis
        assertEquals("正月初一", DailyCalendarLogic.formatLunarDate(cny2026, shanghai))

        val dec17 = Calendar.getInstance(shanghai).apply {
            set(2026, Calendar.DECEMBER, 17, 12, 0, 0)
        }.timeInMillis
        assertEquals("十一月初九", DailyCalendarLogic.formatLunarDate(dec17, shanghai))
    }

    @Test
    fun `DailyCalendarWidgetStore 正常保存与读取最近头版缓存`() {
        val context = RuntimeEnvironment.getApplication()
        val store = DailyCalendarWidgetStore(context)
        val digest = OverviewDigest(
            items = listOf(
                OverviewEntry("openai-anthropic-news", "头版标题", "https://example.com/1", "", "", true)
            ),
            generatedAt = 100L,
            dataFetchedAt = 90L,
            digest = "",
            missingSources = emptyList()
        )
        store.saveDigest(digest)
        val loaded = store.loadDigest()
        assertNotNull(loaded)
        assertEquals("头版标题", loaded!!.items.first().title)
    }

    @Test
    fun `DailyCalendarMonthGridRenderer 生成有效透明底迷你月历 Bitmap`() {
        val context = RuntimeEnvironment.getApplication()
        val grid = DailyCalendarLogic.buildMonthGrid(2026, Calendar.DECEMBER, 17)
        val bitmap = DailyCalendarMonthGridRenderer.render(context, grid)
        assertTrue(bitmap.width > 0)
        assertTrue(bitmap.height > 0)
        bitmap.recycle()
    }

    @Test
    fun `DailyCalendarWidgetRenderer 在三种尺寸与在线离线态下均能正常 inflate RemoteViews`() {
        val context = RuntimeEnvironment.getApplication()
        val date = CalendarDateInfo(
            dateKey = "2026-12-19",
            year = 2026,
            monthIndex = 11,
            dayOfMonth = 19,
            weekdayIndex = 5,
            dayOfYear = 353,
            daysInYear = 365,
            yearProgressPercent = 97,
            isWeekend = true,
            lunarLabel = "十一月十一"
        )
        val onlineSnapshot = DailyCalendarSnapshot(
            dateInfo = date,
            leadStory = WidgetLeadStory(
                source = "openai-anthropic-news",
                title = "OpenAI 报告 confession 监控器或存在自袒护迹象",
                url = "https://example.com/1",
                comment = "安全评测引发模型自检讨论",
                breaking = true
            ),
            readLaterCount = 17
        )
        val offlineSnapshot = DailyCalendarSnapshot(
            dateInfo = date,
            leadStory = null,
            readLaterCount = 17,
            fallbackQuote = "好工具不是按钮越多，而是让你忘了工具本身。",
            fallbackQuoteSource = "Small Tools"
        )

        val host = FrameLayout(context)
        for (mode in WidgetLayoutMode.entries) {
            val onlineRv = DailyCalendarWidgetRenderer.build(context, 7, mode, onlineSnapshot)
            val onlineView = onlineRv.apply(context, host)
            assertNotNull(onlineView)
            assertEquals("19", onlineView.findViewById<TextView>(R.id.widget_day_num).text.toString())
            assertTrue(
                onlineView.findViewById<TextView>(R.id.widget_read_later_entry).text.toString()
                    .contains("17")
            )
            if (mode != WidgetLayoutMode.COMPACT_2X2) {
                assertEquals(View.VISIBLE, onlineView.findViewById<View>(R.id.widget_lead_online).visibility)
                assertEquals(View.GONE, onlineView.findViewById<View>(R.id.widget_lead_offline).visibility)
            }
            if (mode == WidgetLayoutMode.WIDE_4X2) {
                assertEquals("2026 · DEC", onlineView.findViewById<TextView>(R.id.widget_month_line).text.toString())
                assertTrue(
                    onlineView.findViewById<TextView>(R.id.widget_lead_source).text.toString()
                        .contains("安全评测引发模型自检讨论")
                )
            }
            if (mode == WidgetLayoutMode.FULL_4X4) {
                assertNotNull(onlineView.findViewById<ImageView>(R.id.widget_month_grid).drawable)
            }

            val offlineRv = DailyCalendarWidgetRenderer.build(context, 7, mode, offlineSnapshot)
            val offlineView = offlineRv.apply(context, host)
            assertNotNull(offlineView)
            if (mode != WidgetLayoutMode.COMPACT_2X2) {
                assertEquals(View.GONE, offlineView.findViewById<View>(R.id.widget_lead_online).visibility)
                assertEquals(View.VISIBLE, offlineView.findViewById<View>(R.id.widget_lead_offline).visibility)
                assertTrue(
                    offlineView.findViewById<TextView>(R.id.widget_offline_quote).text.toString()
                        .contains("好工具")
                )
            }
        }
    }

    @Test
    fun `4x4 英文模式下隐藏重复星期行且省略重复年份`() {
        val baseContext = RuntimeEnvironment.getApplication()
        val enConfig = android.content.res.Configuration(baseContext.resources.configuration).apply {
            setLocale(java.util.Locale.ENGLISH)
        }
        val enContext = baseContext.createConfigurationContext(enConfig)
        val date = CalendarDateInfo(
            dateKey = "2026-12-19",
            year = 2026,
            monthIndex = 11,
            dayOfMonth = 19,
            weekdayIndex = 5,
            dayOfYear = 353,
            daysInYear = 365,
            yearProgressPercent = 97,
            isWeekend = true,
            lunarLabel = ""
        )
        val snapshot = DailyCalendarSnapshot(
            dateInfo = date,
            leadStory = null,
            readLaterCount = 3,
            fallbackQuote = "Keep reading quietly.",
            fallbackQuoteSource = "Notes"
        )
        val host = FrameLayout(enContext)
        val rv = DailyCalendarWidgetRenderer.build(enContext, 9, WidgetLayoutMode.FULL_4X4, snapshot)
        val view = rv.apply(enContext, host)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_weekday_en).visibility)
        assertEquals("97%", view.findViewById<TextView>(R.id.widget_lunar_pct).text.toString())
    }
}
