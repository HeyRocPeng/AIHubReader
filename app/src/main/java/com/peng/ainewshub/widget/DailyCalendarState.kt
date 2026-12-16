package com.peng.ainewshub.widget

import android.icu.util.ChineseCalendar
import com.peng.ainewshub.data.repo.OverviewDigest
import com.peng.ainewshub.data.repo.OverviewEntry
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * 方案 3（单向历极简留白书页 + 4×4 迷你月历）自适应尺寸档位。
 *
 * 按 Launcher 上报的 `OPTION_APPWIDGET_MIN_WIDTH` / `OPTION_APPWIDGET_MIN_HEIGHT` 切换布局：
 *  - [COMPACT_2X2]：2×2 极简方寸历（巨型日期 + 农历 + 轻稍后读入口）
 *  - [WIDE_4X2]：4×2 留白书页历（巨型日期 + 红线今日第 1 条 + 轻稍后读入口，默认尺寸）
 *  - [FULL_4X4]：4×4 整页书页历（极简日期 + 迷你整月月历 + 今日第 1 条 + 轻稍后读入口）
 */
enum class WidgetLayoutMode {
    COMPACT_2X2,
    WIDE_4X2,
    FULL_4X4;

    companion object {
        private const val COMPACT_MAX_DP = 210
        private const val FULL_MIN_HEIGHT_DP = 230

        fun resolve(minWidthDp: Int, minHeightDp: Int): WidgetLayoutMode = when {
            minWidthDp <= 0 && minHeightDp <= 0 -> WIDE_4X2
            minHeightDp >= FULL_MIN_HEIGHT_DP && minWidthDp >= COMPACT_MAX_DP -> FULL_4X4
            minWidthDp in 1 until COMPACT_MAX_DP && minHeightDp in 1 until FULL_MIN_HEIGHT_DP -> COMPACT_2X2
            else -> WIDE_4X2
        }
    }
}

/** 纸质台历头部 / 日期区所需的纯日期元数据。 */
data class CalendarDateInfo(
    val dateKey: String,
    val year: Int,
    /** 0..11 */
    val monthIndex: Int,
    val dayOfMonth: Int,
    /** 0..6（周一=0 .. 周日=6） */
    val weekdayIndex: Int,
    val dayOfYear: Int,
    val daysInYear: Int,
    val yearProgressPercent: Int,
    /** 周六或周日：沿用纸质日历印刷习惯，大号日期与星期切报纸红。 */
    val isWeekend: Boolean,
    /** 农历月日（如「十一月初九」）；不可用时为空串。 */
    val lunarLabel: String
)

/** 4×4 迷你当月月历矩阵（周一至周日 7 列，4–6 行，空槽为 null）。 */
data class MonthGridData(
    val year: Int,
    val monthIndex: Int,
    val todayDay: Int,
    val weeks: List<List<Int?>>
)

/** 今日第 1 条头条投影。 */
data class WidgetLeadStory(
    val source: String,
    val title: String,
    val url: String,
    val comment: String = "",
    val breaking: Boolean
)

/** 渲染一次台历小组件所需的完整只读快照。 */
data class DailyCalendarSnapshot(
    val dateInfo: CalendarDateInfo,
    val leadStory: WidgetLeadStory?,
    val readLaterCount: Int,
    val fallbackQuote: String = "",
    val fallbackQuoteSource: String = ""
)

/** 点击小组件头条行拉起 MainActivity 内置 WebView 的深链载荷。 */
data class WidgetWebLaunch(
    val url: String,
    val title: String,
    val source: String?
)

internal object DailyCalendarLogic {

    private val LUNAR_MONTHS = arrayOf(
        "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "十一月", "腊月"
    )
    private val LUNAR_DIGITS = arrayOf(
        "零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十"
    )

    /** 构造指定时刻的日历日期信息（注入时刻/时区/农历函数便于单测钉死）。 */
    fun buildDateInfo(
        nowMillis: Long,
        zone: TimeZone = TimeZone.getDefault(),
        lunarFormatter: (Long, TimeZone) -> String = ::formatLunarDate
    ): CalendarDateInfo {
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
        val year = cal.get(Calendar.YEAR)
        val monthIndex = cal.get(Calendar.MONTH)
        val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        val weekdayIndex = toMondayBasedWeekday(cal.get(Calendar.DAY_OF_WEEK))
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val daysInYear = cal.getActualMaximum(Calendar.DAY_OF_YEAR).coerceAtLeast(365)
        val pct = ((dayOfYear.toDouble() / daysInYear.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(1, 100)
        val dateKey = String.format(Locale.US, "%04d-%02d-%02d", year, monthIndex + 1, dayOfMonth)
        return CalendarDateInfo(
            dateKey = dateKey,
            year = year,
            monthIndex = monthIndex,
            dayOfMonth = dayOfMonth,
            weekdayIndex = weekdayIndex,
            dayOfYear = dayOfYear,
            daysInYear = daysInYear,
            yearProgressPercent = pct,
            isWeekend = weekdayIndex >= 5,
            lunarLabel = lunarFormatter(nowMillis, zone)
        )
    }

    /** 构造周一为首列的当月迷你月历网格（纯函数，无 Android 依赖）。 */
    fun buildMonthGrid(year: Int, monthIndex: Int, todayDay: Int): MonthGridData {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, monthIndex, 1)
        }
        val firstCol = toMondayBasedWeekday(cal.get(Calendar.DAY_OF_WEEK))
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)

        val cells = ArrayList<Int?>(firstCol + daysInMonth + 6)
        repeat(firstCol) { cells.add(null) }
        for (d in 1..daysInMonth) cells.add(d)
        while (cells.size % 7 != 0) cells.add(null)

        val weeks = cells.chunked(7)
        return MonthGridData(
            year = year,
            monthIndex = monthIndex,
            todayDay = todayDay,
            weeks = weeks
        )
    }

    /**
     * 基于 Android ICU `ChineseCalendar`（API 24+ 内置）计算农历月日（如「十一月初九」「闰六月初一」）。
     * 在纯 JVM 单测环境无 android.icu 实现时安全降级为空串。
     */
    fun formatLunarDate(nowMillis: Long, zone: TimeZone = TimeZone.getDefault()): String =
        runCatching {
            val icuZone = android.icu.util.TimeZone.getTimeZone(zone.id)
            val cal = ChineseCalendar(icuZone).apply { timeInMillis = nowMillis }
            val month = cal.get(ChineseCalendar.MONTH)
            val isLeap = cal.get(ChineseCalendar.IS_LEAP_MONTH) == 1
            val day = cal.get(ChineseCalendar.DAY_OF_MONTH)
            formatLunarMonthDay(monthIndex = month, isLeapMonth = isLeap, dayOfMonth = day)
        }.getOrDefault("")

    /** 纯函数格式化农历月日，便于单测覆盖初一 / 初十 / 二十 / 廿一 / 三十 / 闰月边界。 */
    internal fun formatLunarMonthDay(
        monthIndex: Int,
        isLeapMonth: Boolean,
        dayOfMonth: Int
    ): String {
        if (monthIndex !in LUNAR_MONTHS.indices || dayOfMonth !in 1..30) return ""
        val monthText = (if (isLeapMonth) "闰" else "") + LUNAR_MONTHS[monthIndex]
        val dayText = when {
            dayOfMonth <= 10 -> "初" + LUNAR_DIGITS[dayOfMonth]
            dayOfMonth < 20 -> "十" + LUNAR_DIGITS[dayOfMonth - 10]
            dayOfMonth == 20 -> "二十"
            dayOfMonth < 30 -> "廿" + LUNAR_DIGITS[dayOfMonth - 20]
            else -> "三十"
        }
        return monthText + dayText
    }

    /** 从 [OverviewDigest] 提取第 1 条合法头条（总览已保证 Breaking 置顶）。 */
    fun extractLeadStory(digest: OverviewDigest?): WidgetLeadStory? {
        val entry = digest?.items?.firstOrNull {
            it.title.trim().isNotEmpty() && it.url.trim().isNotEmpty()
        } ?: return null
        return WidgetLeadStory(
            source = entry.source.trim(),
            title = entry.title.trim(),
            url = entry.url.trim(),
            comment = entry.comment.trim(),
            breaking = entry.breaking
        )
    }

    /** 序列化 [OverviewDigest] 轻量缓存 JSON（仅存第 1 条头版所需字段）。 */
    fun encodeDigestJson(digest: OverviewDigest): String {
        val root = JSONObject()
        root.put("generatedAt", digest.generatedAt)
        root.put("dataFetchedAt", digest.dataFetchedAt)
        val arr = JSONArray()
        digest.items.firstOrNull { it.title.isNotBlank() && it.url.isNotBlank() }?.let { item ->
            arr.put(
                JSONObject()
                    .put("source", item.source)
                    .put("title", item.title)
                    .put("url", item.url)
                    .put("comment", item.comment)
                    .put("breaking", item.breaking)
            )
        }
        root.put("items", arr)
        return root.toString()
    }

    /** 反序列化小组件本地缓存的 [OverviewDigest]；损坏或无有效条目返回 null。 */
    fun decodeDigestJson(raw: String?): OverviewDigest? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("items") ?: return null
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                    val url = obj.optString("url", "").trim()
                    if (title.isEmpty() || url.isEmpty()) continue
                    add(
                        OverviewEntry(
                            source = obj.optString("source", ""),
                            title = title,
                            url = url,
                            metrics = obj.optString("metrics", ""),
                            comment = obj.optString("comment", ""),
                            breaking = obj.optBoolean("breaking", false)
                        )
                    )
                }
            }
            if (items.isEmpty()) return null
            OverviewDigest(
                items = items,
                generatedAt = root.optLong("generatedAt", 0L),
                dataFetchedAt = root.optLong("dataFetchedAt", 0L),
                digest = "",
                missingSources = emptyList()
            )
        }.getOrNull()
    }

    private fun toMondayBasedWeekday(calendarDayOfWeek: Int): Int = when (calendarDayOfWeek) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        else -> 6
    }
}
