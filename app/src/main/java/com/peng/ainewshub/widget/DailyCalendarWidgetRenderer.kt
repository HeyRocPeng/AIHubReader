package com.peng.ainewshub.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peng.ainewshub.MainActivity
import com.peng.ainewshub.R
import com.peng.ainewshub.data.source.SourceKeys
import com.peng.ainewshub.ui.i18n.localized
import com.peng.ainewshub.ui.nav.AppShortcut
import com.peng.ainewshub.ui.nav.AppShortcuts
import java.util.Locale

/**
 * 方案 3（单向历极简留白书页 + 4×4 迷你月历）RemoteViews 渲染器。
 *
 * 视觉与国际化纪律：
 *  - 所有文案经 [Context.localized] 动态回写，彻底避免系统语言与 App 内语言不同步时中英混排；
 *  - 周六 / 周日大号日期与星期自动切为报纸红（`widget_primary`）；
 *  - 只保留今日第 1 条头版（离线退化为本地划词摘录）与底栏极轻稍后读入口。
 */
internal object DailyCalendarWidgetRenderer {

    fun build(
        context: Context,
        appWidgetId: Int,
        mode: WidgetLayoutMode,
        snapshot: DailyCalendarSnapshot
    ): RemoteViews {
        val localized = context.localized()
        val layoutRes = when (mode) {
            WidgetLayoutMode.COMPACT_2X2 -> R.layout.widget_daily_calendar_2x2
            WidgetLayoutMode.WIDE_4X2 -> R.layout.widget_daily_calendar_4x2
            WidgetLayoutMode.FULL_4X4 -> R.layout.widget_daily_calendar_4x4
        }
        val views = RemoteViews(context.packageName, layoutRes)

        bindDateAndHeader(localized, views, mode, snapshot.dateInfo)
        bindReadLaterEntry(localized, views, snapshot.readLaterCount)
        if (mode != WidgetLayoutMode.COMPACT_2X2) {
            bindLeadStory(context, localized, views, mode, snapshot, appWidgetId)
        }
        if (mode == WidgetLayoutMode.FULL_4X4) {
            val grid = DailyCalendarLogic.buildMonthGrid(
                year = snapshot.dateInfo.year,
                monthIndex = snapshot.dateInfo.monthIndex,
                todayDay = snapshot.dateInfo.dayOfMonth
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val lightBmp = DailyCalendarMonthGridRenderer.renderForNightMode(localized, grid, nightMode = false)
                val darkBmp = DailyCalendarMonthGridRenderer.renderForNightMode(localized, grid, nightMode = true)
                views.setIcon(
                    R.id.widget_month_grid,
                    "setImageIcon",
                    Icon.createWithBitmap(lightBmp),
                    Icon.createWithBitmap(darkBmp)
                )
            } else {
                val bitmap = DailyCalendarMonthGridRenderer.render(localized, grid)
                views.setImageViewBitmap(R.id.widget_month_grid, bitmap)
            }
        }
        bindCommonIntents(context, views, mode, appWidgetId)
        return views
    }

    private fun bindDateAndHeader(
        localized: Context,
        views: RemoteViews,
        mode: WidgetLayoutMode,
        date: CalendarDateInfo
    ) {
        val weekdaysFull = localized.resources.getStringArray(R.array.widget_weekdays_full)
        val weekdayFull = weekdaysFull.getOrElse(date.weekdayIndex) { "" }
        val weekdaysEn = localized.resources.getStringArray(R.array.widget_weekdays_en_upper)
        val weekdayEn = weekdaysEn.getOrElse(date.weekdayIndex) { "" }
        val monthsShort = localized.resources.getStringArray(R.array.widget_months_short)
        val monthShort = monthsShort.getOrElse(date.monthIndex) { "" }
        val monthsFull = localized.resources.getStringArray(R.array.widget_months_full_upper)
        val monthFull = monthsFull.getOrElse(date.monthIndex) { "" }
        val edition = localized.getString(R.string.widget_edition_no, date.dayOfYear)
        val monthTwoDigit = String.format(Locale.US, "%02d", date.monthIndex + 1)

        val dayColorRes = if (date.isWeekend) R.color.widget_primary else R.color.widget_ink
        val weekdayColorRes = if (date.isWeekend) R.color.widget_primary else R.color.widget_ink_variant
        val weekdayStrongColorRes = if (date.isWeekend) R.color.widget_primary else R.color.widget_ink
        val weekdayColor = ContextCompat.getColor(localized, weekdayColorRes)
        val goldColor = ContextCompat.getColor(localized, R.color.widget_gold)
        val showLunar = date.lunarLabel.isNotBlank() && isChineseLocale(localized)

        views.setTextViewText(R.id.widget_day_num, date.dayOfMonth.toString())
        setTextColorRes(views, R.id.widget_day_num, dayColorRes, localized)

        when (mode) {
            WidgetLayoutMode.WIDE_4X2 -> {
                views.setTextViewText(R.id.widget_month_line, "${date.year} · $monthShort")
                views.setTextViewText(R.id.widget_weekday_cn, weekdayFull)
                setTextColorRes(views, R.id.widget_weekday_cn, weekdayColorRes, localized)
                if (showLunar) {
                    views.setTextViewText(R.id.widget_lunar, date.lunarLabel)
                    views.setViewVisibility(R.id.widget_lunar, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_lunar, View.GONE)
                }
                views.setTextViewText(R.id.widget_top_right, edition)
            }
            WidgetLayoutMode.COMPACT_2X2 -> {
                views.setTextViewText(R.id.widget_top_left, "${date.year}.$monthTwoDigit")
                views.setTextViewText(
                    R.id.widget_date_sub,
                    buildWeekdayLunarSpan(weekdayFull, date.lunarLabel.takeIf { showLunar }, weekdayColor, goldColor)
                )
                views.setTextViewText(R.id.widget_year_pct, "${date.yearProgressPercent}%")
            }
            WidgetLayoutMode.FULL_4X4 -> {
                views.setTextViewText(R.id.widget_top_left, "${date.year} · $monthFull")
                views.setTextViewText(R.id.widget_top_right, edition)
                if (isChineseLocale(localized)) {
                    views.setTextViewText(R.id.widget_weekday_en, weekdayEn)
                    views.setViewVisibility(R.id.widget_weekday_en, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_weekday_en, View.GONE)
                }
                views.setTextViewText(R.id.widget_weekday_cn, weekdayFull)
                setTextColorRes(views, R.id.widget_weekday_cn, weekdayStrongColorRes, localized)
                val lunarPct = if (showLunar) {
                    "${localized.getString(R.string.widget_lunar_prefix, date.lunarLabel)} · ${date.yearProgressPercent}%"
                } else {
                    "${date.yearProgressPercent}%"
                }
                views.setTextViewText(R.id.widget_lunar_pct, lunarPct)
            }
        }
    }

    private fun bindReadLaterEntry(
        localized: Context,
        views: RemoteViews,
        readLaterCount: Int
    ) {
        if (readLaterCount <= 0) {
            views.setTextViewText(
                R.id.widget_read_later_entry,
                localized.getString(R.string.widget_read_later_empty)
            )
            return
        }
        val text = localized.getString(R.string.widget_read_later_count, readLaterCount)
        val countStr = readLaterCount.toString()
        val idx = text.indexOf(countStr)
        if (idx >= 0) {
            val primaryColor = ContextCompat.getColor(localized, R.color.widget_primary)
            val spannable = SpannableStringBuilder(text).apply {
                setSpan(
                    ForegroundColorSpan(primaryColor),
                    idx,
                    idx + countStr.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            views.setTextViewText(R.id.widget_read_later_entry, spannable)
        } else {
            views.setTextViewText(R.id.widget_read_later_entry, text)
        }
    }

    private fun bindLeadStory(
        context: Context,
        localized: Context,
        views: RemoteViews,
        mode: WidgetLayoutMode,
        snapshot: DailyCalendarSnapshot,
        appWidgetId: Int
    ) {
        val story = snapshot.leadStory

        if (story != null) {
            views.setViewVisibility(R.id.widget_lead_online, View.VISIBLE)
            views.setViewVisibility(R.id.widget_lead_offline, View.GONE)
            views.setTextViewText(R.id.widget_lead_title, story.title)
            val sourceTitle = resolveSourceTitle(localized, story.source)
            if (mode == WidgetLayoutMode.WIDE_4X2) {
                views.setViewVisibility(R.id.widget_lead_dot, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_lead_kicker,
                    localized.getString(R.string.widget_lead_kicker)
                )
                setTextColorRes(views, R.id.widget_lead_kicker, R.color.widget_primary, localized)
                val metaLine = when {
                    sourceTitle.isNotBlank() && story.comment.isNotBlank() -> "$sourceTitle · ${story.comment}"
                    story.comment.isNotBlank() -> story.comment
                    sourceTitle.isNotBlank() -> sourceTitle
                    else -> ""
                }
                views.setTextViewText(R.id.widget_lead_source, metaLine)
                views.setViewVisibility(
                    R.id.widget_lead_source,
                    if (metaLine.isNotBlank()) View.VISIBLE else View.GONE
                )
            } else {
                val kicker = if (sourceTitle.isNotBlank()) {
                    localized.getString(R.string.widget_lead_kicker_with_source, sourceTitle)
                } else {
                    localized.getString(R.string.widget_lead_kicker)
                }
                views.setTextViewText(R.id.widget_lead_source, kicker)
            }
            views.setOnClickPendingIntent(
                R.id.widget_lead_online,
                openStoryPendingIntent(context, localized, appWidgetId, story)
            )
        } else {
            views.setViewVisibility(R.id.widget_lead_online, View.GONE)
            views.setViewVisibility(R.id.widget_lead_offline, View.VISIBLE)
            if (mode == WidgetLayoutMode.WIDE_4X2) {
                views.setViewVisibility(R.id.widget_lead_dot, View.GONE)
                views.setTextViewText(
                    R.id.widget_lead_kicker,
                    localized.getString(R.string.widget_offline_excerpt_label)
                )
                setTextColorRes(views, R.id.widget_lead_kicker, R.color.widget_gold, localized)
            }
            val hasQuote = snapshot.fallbackQuote.isNotBlank()
            val quoteText = snapshot.fallbackQuote.trim().takeIf { it.isNotEmpty() }
                ?.let { "「$it」" }
                ?: localized.getString(R.string.widget_offline_empty)
            val subText = when {
                hasQuote && snapshot.fallbackQuoteSource.isNotBlank() ->
                    snapshot.fallbackQuoteSource
                hasQuote ->
                    localized.getString(R.string.widget_offline_excerpt_label)
                snapshot.readLaterCount > 0 ->
                    localized.getString(R.string.widget_offline_read_later_hint, snapshot.readLaterCount)
                else -> localized.getString(R.string.widget_offline_open_hint)
            }
            views.setTextViewText(R.id.widget_offline_quote, quoteText)
            views.setTextViewText(R.id.widget_offline_sub, subText)
            views.setOnClickPendingIntent(
                R.id.widget_lead_offline,
                when {
                    hasQuote -> openExcerptsPendingIntent(context, appWidgetId)
                    snapshot.readLaterCount > 0 -> readLaterPendingIntent(context, appWidgetId)
                    else -> openTodayPendingIntent(context, appWidgetId)
                }
            )
        }
    }

    private fun bindCommonIntents(
        context: Context,
        views: RemoteViews,
        mode: WidgetLayoutMode,
        appWidgetId: Int
    ) {
        val openToday = openTodayPendingIntent(context, appWidgetId)
        views.setOnClickPendingIntent(R.id.widget_root, openToday)
        views.setOnClickPendingIntent(R.id.widget_date_panel, openToday)
        views.setOnClickPendingIntent(R.id.widget_read_later_entry, readLaterPendingIntent(context, appWidgetId))
        views.setOnClickPendingIntent(R.id.widget_top_bar, refreshPendingIntent(context, appWidgetId))
        if (mode == WidgetLayoutMode.FULL_4X4) {
            views.setOnClickPendingIntent(R.id.widget_month_grid, openToday)
        }
    }

    private fun buildWeekdayLunarSpan(
        weekday: String,
        lunar: String?,
        weekdayColor: Int,
        goldColor: Int
    ): CharSequence {
        val sb = SpannableStringBuilder()
        sb.append(weekday)
        sb.setSpan(ForegroundColorSpan(weekdayColor), 0, weekday.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (!lunar.isNullOrBlank()) {
            sb.append(" · ")
            val start = sb.length
            sb.append(lunar)
            sb.setSpan(ForegroundColorSpan(goldColor), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun setTextColorRes(
        views: RemoteViews,
        viewId: Int,
        colorResId: Int,
        localized: Context
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColor(viewId, "setTextColor", colorResId)
        } else {
            views.setTextColor(viewId, ContextCompat.getColor(localized, colorResId))
        }
    }

    private fun openExcerptsPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "${DailyCalendarWidgetProvider.ACTION_OPEN_TODAY}.excerpts.$appWidgetId"
            putExtra(MainActivity.EXTRA_WIDGET_OPEN_EXCERPTS, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode(appWidgetId, 5),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openTodayPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = DailyCalendarWidgetProvider.ACTION_OPEN_TODAY
            putExtra(MainActivity.EXTRA_WIDGET_OPEN_TODAY, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode(appWidgetId, 1),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun readLaterPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(AppShortcuts.ACTION_OPEN_SHORTCUT)
            .setClass(context, MainActivity::class.java)
            .putExtra(AppShortcuts.EXTRA_SHORTCUT_TARGET, AppShortcut.READ_LATER.targetKey)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            requestCode(appWidgetId, 2),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openStoryPendingIntent(
        context: Context,
        localized: Context,
        appWidgetId: Int,
        story: WidgetLeadStory
    ): PendingIntent {
        val sourceLabel = resolveSourceTitle(localized, story.source).ifBlank { story.source }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "${DailyCalendarWidgetProvider.ACTION_OPEN_STORY}.$appWidgetId"
            putExtra(MainActivity.EXTRA_WIDGET_OPEN_URL, story.url)
            putExtra(MainActivity.EXTRA_WIDGET_OPEN_TITLE, story.title)
            putExtra(MainActivity.EXTRA_WIDGET_OPEN_SOURCE, sourceLabel.ifBlank { null })
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode(appWidgetId, 3),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun refreshPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, DailyCalendarWidgetProvider::class.java).apply {
            action = DailyCalendarWidgetProvider.ACTION_REFRESH
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(appWidgetId, 4),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun requestCode(appWidgetId: Int, channel: Int): Int = appWidgetId * 100 + channel

    private fun isChineseLocale(context: Context): Boolean {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        return locale.language.equals("zh", ignoreCase = true)
    }

    internal fun resolveSourceTitle(context: Context, sourceKey: String): String = when (sourceKey) {
        SourceKeys.HACKERNEWS -> context.getString(R.string.source_title_hackernews)
        SourceKeys.GITHUB_TRENDING -> context.getString(R.string.source_title_github_trending)
        SourceKeys.OPENAI_ANTHROPIC_NEWS -> context.getString(R.string.source_title_openai_anthropic)
        SourceKeys.HUGGINGFACE_PAPERS -> context.getString(R.string.source_title_huggingface)
        SourceKeys.PRODUCTHUNT -> context.getString(R.string.source_title_producthunt)
        SourceKeys.RUNDOWN_AI -> context.getString(R.string.source_title_rundown)
        SourceKeys.AIHOT_FEATURED -> context.getString(R.string.source_title_aihot_featured)
        SourceKeys.STORMZHANG_AI -> context.getString(R.string.source_title_stormzhang)
        else -> sourceKey
    }
}
