package com.peng.ainewshub.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.repo.OverviewDigest
import com.peng.ainewshub.data.repo.OverviewRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 方案 3「纸墨台历」桌面小组件 Provider（极简留白书页 + 4×4 迷你月历）。
 *
 * 更新策略（严格遵守零后台保活红线）：
 *  - 系统 `updatePeriodMillis` 定时更新 + 日期 / 时区变更广播自动翻日；
 *  - App 前台拉取 `today.json`、稍后读数量变动、切换语言时经 [DailyCalendarWidgetUpdater] 顺带刷新；
 *  - 轻点顶栏可手动触发一次同步。
 */
class DailyCalendarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        runAsync {
            DailyCalendarWidgetUpdater.refreshWidgets(
                context = context.applicationContext,
                appWidgetIds = appWidgetIds,
                fetchNetwork = true,
                forceNetwork = false
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        runAsync {
            DailyCalendarWidgetUpdater.refreshWidgets(
                context = context.applicationContext,
                appWidgetIds = intArrayOf(appWidgetId),
                fetchNetwork = false,
                forceNetwork = false
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                runAsync {
                    DailyCalendarWidgetUpdater.refreshAll(
                        context = context.applicationContext,
                        fetchNetwork = true,
                        forceNetwork = true
                    )
                }
            }
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED -> {
                runAsync {
                    DailyCalendarWidgetUpdater.refreshAll(
                        context = context.applicationContext,
                        fetchNetwork = false,
                        forceNetwork = false
                    )
                }
            }
        }
    }

    private fun runAsync(block: suspend () -> Unit) {
        val pending = goAsync()
        widgetScope.launch {
            try {
                block()
            } catch (e: Throwable) {
                Log.w(TAG, "桌面小组件更新失败: ${e.message}", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "DailyCalendarWidget"
        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        const val ACTION_REFRESH = "com.peng.ainewshub.widget.ACTION_REFRESH"
        const val ACTION_OPEN_TODAY = "com.peng.ainewshub.widget.ACTION_OPEN_TODAY"
        const val ACTION_OPEN_STORY = "com.peng.ainewshub.widget.ACTION_OPEN_STORY"
    }
}

/**
 * 供 App 内各处（总览拉取成功、稍后读数量变化、语言切换）触发小组件同步的轻量入口。
 * 若桌面未放置任何本小组件，早退零开销。
 */
internal object DailyCalendarWidgetUpdater {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun notifyDataChanged(context: Context, digest: OverviewDigest? = null) {
        val appContext = context.applicationContext
        val ids = activeWidgetIds(appContext)
        if (ids.isEmpty()) return
        scope.launch {
            runCatching {
                if (digest != null && digest.items.isNotEmpty()) {
                    DailyCalendarWidgetStore(appContext).saveDigest(digest)
                }
                refreshWidgets(
                    context = appContext,
                    appWidgetIds = ids,
                    fetchNetwork = false,
                    forceNetwork = false
                )
            }
        }
    }

    suspend fun refreshAll(
        context: Context,
        fetchNetwork: Boolean,
        forceNetwork: Boolean
    ) {
        val ids = activeWidgetIds(context)
        if (ids.isEmpty()) return
        refreshWidgets(context, ids, fetchNetwork = fetchNetwork, forceNetwork = forceNetwork)
    }

    suspend fun refreshWidgets(
        context: Context,
        appWidgetIds: IntArray,
        fetchNetwork: Boolean,
        forceNetwork: Boolean
    ) {
        val manager = AppWidgetManager.getInstance(context)
        val store = DailyCalendarWidgetStore(context)

        // 先用本地缓存立刻渲染一帧，避免冷启动或弱网时停留在 XML 占位文案
        val cachedDigest = store.loadDigest()
        val initialSnapshot = buildSnapshot(context, cachedDigest)
        renderWidgets(context, manager, appWidgetIds, initialSnapshot)

        if (!fetchNetwork) return
        val freshDigest = OverviewRepository().loadDigest(force = forceNetwork).getOrNull()
        if (freshDigest != null && freshDigest.items.isNotEmpty()) {
            store.saveDigest(freshDigest)
            val freshSnapshot = buildSnapshot(context, freshDigest)
            renderWidgets(context, manager, appWidgetIds, freshSnapshot)
        }
    }

    private suspend fun buildSnapshot(
        context: Context,
        digest: OverviewDigest?
    ): DailyCalendarSnapshot {
        val dateInfo = DailyCalendarLogic.buildDateInfo(System.currentTimeMillis())
        val leadStory = DailyCalendarLogic.extractLeadStory(digest)
        val db = AppDatabase.get(context)
        val readLaterCount = runCatching { db.readLaterDao().count() }.getOrDefault(0)
        val latestExcerpt = if (leadStory == null) {
            runCatching { db.articleExcerptDao().getLatest() }.getOrNull()
        } else {
            null
        }
        return DailyCalendarSnapshot(
            dateInfo = dateInfo,
            leadStory = leadStory,
            readLaterCount = readLaterCount,
            fallbackQuote = latestExcerpt?.quote.orEmpty(),
            fallbackQuoteSource = latestExcerpt?.title.orEmpty()
        )
    }

    private fun renderWidgets(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
        snapshot: DailyCalendarSnapshot
    ) {
        for (id in appWidgetIds) {
            val mode = resolveLayoutMode(manager, id)
            val views = DailyCalendarWidgetRenderer.build(
                context = context,
                appWidgetId = id,
                mode = mode,
                snapshot = snapshot
            )
            manager.updateAppWidget(id, views)
        }
    }

    private fun resolveLayoutMode(manager: AppWidgetManager, appWidgetId: Int): WidgetLayoutMode {
        val options = runCatching { manager.getAppWidgetOptions(appWidgetId) }.getOrNull()
        val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        return WidgetLayoutMode.resolve(minW, minH)
    }

    private fun activeWidgetIds(context: Context): IntArray =
        runCatching {
            AppWidgetManager.getInstance(context)
                .getAppWidgetIds(ComponentName(context, DailyCalendarWidgetProvider::class.java))
        }.getOrDefault(IntArray(0))
}
