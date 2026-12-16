package com.peng.ainewshub.widget

import android.content.Context
import android.content.SharedPreferences
import com.peng.ainewshub.data.repo.OverviewDigest

/**
 * 纸墨台历小组件的轻量本地缓存（独立 `daily_calendar_widget` SharedPreferences）：
 * 仅持久化最近一次成功的今日第 1 条头版 JSON，供桌面冷渲染瞬间出图及断网兜底。
 */
internal class DailyCalendarWidgetStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveDigest(digest: OverviewDigest) {
        if (digest.items.isEmpty()) return
        prefs.edit()
            .putString(KEY_DIGEST_JSON, DailyCalendarLogic.encodeDigestJson(digest))
            .apply()
    }

    fun loadDigest(): OverviewDigest? =
        DailyCalendarLogic.decodeDigestJson(prefs.getString(KEY_DIGEST_JSON, null))

    companion object {
        private const val PREFS_NAME = "daily_calendar_widget"
        private const val KEY_DIGEST_JSON = "cached_digest_json"
    }
}
