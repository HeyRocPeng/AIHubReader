package com.peng.ainewshub.ui.nav

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.peng.ainewshub.R
import com.peng.ainewshub.data.prefs.AiConfig
import com.peng.ainewshub.data.prefs.AiConfigStore
import com.peng.ainewshub.data.prefs.AiUsageStore
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.repo.ArticleExcerptRepository
import com.peng.ainewshub.data.repo.ArticleSnapshotRepository
import com.peng.ainewshub.data.repo.ArticleSummaryRepository
import com.peng.ainewshub.data.repo.BrowseHistoryRepository
import com.peng.ainewshub.data.repo.FavoritesRepository
import com.peng.ainewshub.data.repo.ReadLaterRepository
import com.peng.ainewshub.data.source.ArchiveHttpClient
import com.peng.ainewshub.ui.anim.LocalAnimatedVisibilityScope
import com.peng.ainewshub.ui.anim.LocalSharedTransitionScope
import com.peng.ainewshub.ui.anim.Motion
import com.peng.ainewshub.ui.anim.pageTransition
import com.peng.ainewshub.ui.anim.predictivePopTransition
import com.peng.ainewshub.ui.anim.searchContainerTransition
import com.peng.ainewshub.ui.components.FeedItemQuickActionSheet
import com.peng.ainewshub.ui.components.FeedQuickActionItem
import com.peng.ainewshub.ui.components.LocalFeedQuickAction
import com.peng.ainewshub.ui.components.NoticePillHost
import com.peng.ainewshub.ui.components.copyToClipboard
import com.peng.ainewshub.ui.components.rememberHaptics
import com.peng.ainewshub.ui.components.rememberNoticePillState
import com.peng.ainewshub.data.prefs.AppLanguage
import com.peng.ainewshub.ui.i18n.AppLocale
import com.peng.ainewshub.ui.RefreshNotices
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.theme.AiNewsHubTheme
import com.peng.ainewshub.ui.webview.OffscreenReaderExtractor
import com.peng.ainewshub.ui.webview.WebViewWarmup
import com.peng.ainewshub.ui.webview.cleanShareUrl
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.peng.ainewshub.data.prefs.FontScale
import com.peng.ainewshub.data.prefs.SettingsStore
import com.peng.ainewshub.data.prefs.ThemeMode
import com.peng.ainewshub.widget.DailyCalendarWidgetUpdater
import com.peng.ainewshub.widget.WidgetWebLaunch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first

/** 浅色系统栏 scrim(与 AndroidX enableEdgeToEdge 默认值一致)。ARGB 32 位带符号整数。 */

/** 深色系统栏 scrim(与 AndroidX enableEdgeToEdge 默认值一致)。ARGB 32 位带符号整数。 */
private val DARK_SCRIM = 0x801B1B1B.toInt()

/** 「已是最新批次」轻提示自动消失时长:一眼即过的确认型信息,比原 Snackbar Short(4s)更短促。 */
private const val BATCH_NOTICE_DURATION_MS = 2_500L

/** 带动作的轻提示(撤销等)自动消失时长:给用户留出看清并点动作的反应时间。 */
private const val ACTION_NOTICE_DURATION_MS = 6_000L

/** 离线兜底提示自动消失时长:状态类信息需多留几秒读完整句,但仍短于原 Snackbar Long(10s)。 */
private const val OFFLINE_NOTICE_DURATION_MS = 5_000L

/** 离线提示的 tag:恢复在线时据此识别并提前淡出当前离线胶囊。 */
private const val OFFLINE_NOTICE_TAG = "offline"

/** 宽屏(平板 / 折叠屏展开)下列表与阅读页的最大专栏宽度:手机上无感知,大屏居中呈现纸墨报刊版面。 */
private val READABLE_CONTENT_MAX_WIDTH = 760.dp

/** 宽屏 List-Detail 双栏启用阈值(对齐 Material 3 Expanded 宽度断点 840dp)。 */
private val SPLIT_PANE_MIN_WIDTH = 840.dp

/** 双栏模式下左侧列表栏的最小与最大宽度边界。 */
private val SPLIT_LEFT_PANE_MIN_WIDTH = 340.dp
private val SPLIT_LEFT_PANE_MAX_WIDTH = 460.dp

/**
 * App 顶层路由 —— 单根页 + 单栈导航。
 *
 * 模型(详见 [AppNavState]):
 *  - 唯一根页「今天」(报头左耳「周刊」、右耳「更多」;右下角浮动块 = 搜索 + 回顶)
 *  - pages: 一条二级页栈(栈空 = 处于根)
 *
 * 行为:
 *  - 进二级页:push 到栈(前进方向)
 *  - 返回:pop 栈顶;栈空时交系统默认退出 App
 *  - 二级页整屏替换根容器,结构上不含任何常驻导航件(2026-11-29 去底栏)
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun AiNewsHubApp(
    /** 「直达 AI 服务」(系统选中翻译「去设置」入口)。 */
    openAiServiceOnLaunch: Boolean = false,
    onAiServiceConsumed: () -> Unit = {},
    /** 桌面快捷方式直达目标页(稍后读 / 收藏 / AI 总结):非 null 时清空旧栈直达并消费。 */
    pendingShortcutPage: Page? = null,
    onShortcutPageConsumed: () -> Unit = {},
    /** 桌面小组件点击热点直达内置 WebView:非 null 时记录已读并直达该文章。 */
    pendingWidgetWebLaunch: WidgetWebLaunch? = null,
    onWidgetWebLaunchConsumed: () -> Unit = {},
    /** 桌面小组件点击日期区回到「今天」根页。 */
    pendingWidgetOpenToday: Boolean = false,
    onWidgetOpenTodayConsumed: () -> Unit = {},
    /** 外部链接分享待确认请求(`ACTION_SEND` + `text/plain`):非 null 时弹确认框,操作或取消后清空。 */
    pendingSharedLink: SharedLink? = null,
    onPendingSharedLinkDismissed: () -> Unit = {},
    /** 窗口获焦计数：设置页开启「自动检测剪贴板链接」时触发前台检测。 */
    windowFocusTick: Int = 0
) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // 偏好存储(进程级单例):显示偏好(主题/字体) + AI 服务配置,均基于 DataStore 持久化。
    val settingsStore = remember { SettingsStore(appContext) }
    val configStore = remember { AiConfigStore(appContext) }
    // AI 用量统计(与 AiConfigStore 同一 DataStore):设置页「用量与费用」区块数据源。
    val usageStore = remember { AiUsageStore(appContext) }

    // 浏览历史仓库(进程级单例):基于 Room,记录所有通过 openUrl 打开的网页。
    val browseHistoryRepo = remember {
        BrowseHistoryRepository(AppDatabase.get(appContext).browseHistoryDao())
    }
    // 阅读模式正文存档仓库(进程级单例):承载收藏与稍后读的防删正文快照,无引用时自动清理。
    val articleSnapshotRepo = remember {
        val db = AppDatabase.get(appContext)
        val extractor = OffscreenReaderExtractor(appContext)
        ArticleSnapshotRepository(
            snapshotDao = db.articleSnapshotDao(),
            favoriteDao = db.favoriteDao(),
            readLaterDao = db.readLaterDao(),
            extractor = extractor::extract,
            onTitleResolved = { u, extractedTitle ->
                val rl = db.readLaterDao().get(u)
                if (rl != null && (rl.title.isBlank() || rl.title == u)) {
                    db.readLaterDao().updateTitle(u, extractedTitle)
                }
                val fav = db.favoriteDao().get(u)
                if (fav != null && (fav.title.isBlank() || fav.title == u)) {
                    db.favoriteDao().updateTitle(u, extractedTitle)
                }
            },
            onVacuum = db::vacuum,
            imageStore = com.peng.ainewshub.data.repo.SnapshotImageStore.get(appContext)
        )
    }
    // 收藏仓库(进程级单例):同一 Room 库,WebView 顶栏星标读写。
    val favoritesRepo = remember {
        FavoritesRepository(AppDatabase.get(appContext).favoriteDao(), articleSnapshotRepo)
    }
    // 稍后读仓库(进程级单例):待读队列（外部分享链接 + WebView 更多菜单加入）。
    val readLaterRepo = remember {
        ReadLaterRepository(AppDatabase.get(appContext).readLaterDao(), articleSnapshotRepo)
    }
    // AI 总结仓库(进程级单例):持久化于 Room article_summaries 表。
    val articleSummaryRepo = remember {
        ArticleSummaryRepository(appContext, AppDatabase.get(appContext).articleSummaryDao())
    }
    // 文章摘录仓库(进程级单例):持久化于 Room article_excerpts 表。
    val articleExcerptRepo = remember {
        ArticleExcerptRepository(AppDatabase.get(appContext).articleExcerptDao())
    }

    // 主题模式 + 字号档位:订阅持久化 Flow。Flow 首帧前用默认值(System),
    // 读到持久化值后自动切换。设置页改值时写入 store,Flow 回推新值刷新。
    val displayPrefs by settingsStore.prefsFlow.collectAsStateWithLifecycle(
        initialValue = SettingsStore.DisplayPrefs()
    )
    val themeMode = displayPrefs.themeMode
    val fontScale = displayPrefs.fontScale
    // AI 服务全局配置:除设置页外,WebView 整页翻译也读取(开关/就绪态判定)
    val aiConfig by configStore.configFlow.collectAsStateWithLifecycle(
        initialValue = AiConfig()
    )
    val onSelectTheme: (ThemeMode) -> Unit = { scope.launch { settingsStore.updateTheme(it) } }
    val onSelectFontScale: (FontScale) -> Unit = { scope.launch { settingsStore.updateFontScale(it) } }
    // 应用内语言:持久化 + 重建 Activity 生效。
    // recreate 会销毁组合并取消 rememberCoroutineScope,故 select 包 NonCancellable ——
    // 否则 DataStore 写入大概率被中途取消,语言切换丢失
    val activity = LocalContext.current as? Activity
    val onSelectLanguage: (AppLanguage) -> Unit = { lang ->
        scope.launch {
            withContext(NonCancellable) {
                activity?.let { AppLocale.select(it, settingsStore, lang) }
            }
        }
    }

    // 缓存占用统计与清理:状态已下沉到 SettingsScreen —— 全 cacheDir 递归 walk 是
    // 重活,随冷启动白做(多数用户根本不进设置页),改为首次进入设置页时才计算。

    val darkTheme = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    // 系统栏(状态栏/导航栏)外观跟随 App 实际暗色态(用户 ThemeMode 或系统暗色),
    // 而非 enableEdgeToEdge() 默认依据的系统 uiMode —— 否则用户强制浅色 / 深色时,
    // scrim 色与图标明暗会与界面背景错配(深色 App 配深色状态栏图标)。key 驱动,
    // darkTheme 变化时重发。三点(实测 API 35 定制):
    //  - scrim 透明:状态栏区域直接透出内容底色,半透明 scrim 在 35+ 被忽略且
    //    叠加观感脏;
    //  - 显式 setDecorFitsSystemWindows(false):Activity.recreate()(应用内切语言)
    //    后窗口会回退非 edge-to-edge,状态栏露出底色白条;
    //  - 直写图标明暗:enableEdgeToEdge 的样式设置经其内部 insetsController 路径,
    //    在部分窗口状态下不落盘;直写一遍覆盖兜底。
    val systemBarsHost = LocalContext.current as ComponentActivity
    DisposableEffect(darkTheme) {
        WindowCompat.setDecorFitsSystemWindows(systemBarsHost.window, false)
        // API 35 强制 edge-to-edge 下 setDecorFitsSystemWindows 是空操作,但
        // Activity.recreate()(应用内切语言)后框架的内容 inset 应用器仍会把
        // 系统栏 padding 加回 android:id/content(机制:窗口 relaunch 复用期间
        // sDefaultContentInsetsApplier 生效)→ 内容退到状态栏之下,状态栏区域透出
        // windowBackground(按系统明暗解析,与 App 主题可错配,深色 App 配奶油底)。
        // 解法:decor 上设 legacy 布局标志 —— 该应用器开头就检查
        // SYSTEM_UI_LAYOUT_FLAGS,非零即不加 padding(deprecated 但 API 35 仍生效,
        // 正是强制 edge-to-edge 之前的老式全屏方案);再重派 insets 触发重算。
        @Suppress("DEPRECATION")
        systemBarsHost.window.decorView.systemUiVisibility =
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        systemBarsHost.window.decorView.requestApplyInsets()
        systemBarsHost.enableEdgeToEdge(
            statusBarStyle = if (darkTheme) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, DARK_SCRIM),
            navigationBarStyle = if (darkTheme) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, DARK_SCRIM)
        )
        WindowCompat.getInsetsController(systemBarsHost.window, systemBarsHost.window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
        onDispose { }
    }

    // 后台预热 Chromium WebView 引擎:首屏空闲后异步启动,避免首次打开文章时
    // 同步初始化卡住推入转场;预热后低优清理孤儿存档并接续上次未抓完的 PENDING 任务。
    LaunchedEffect(Unit) {
        WebViewWarmup.scheduleOnIdle(appContext)
        delay(2_500L)
        articleSnapshotRepo.resumePendingCaptures()
    }

    // 导航状态机:页栈 + 转场方向,统一收编于 AppNavState(默认根页「今天」);
    // rememberSaveable 持久化,转屏/进程被杀后仍可恢复。
    // Web 页占位标题(common_loading):恢复导航栈时 Web 页缺 title 的兜底取词,随语言生效
    val webLoadingTitle = stringResource(R.string.common_loading)
    val nav = rememberAppNavState(webLoadingTitle)
    // 预测返回手势状态:收到首个手势事件后置 true,transitionSpec 切换为
    // predictivePopTransition(LinearEasing,动画进度与手指 1:1);
    // backSwipeEdge 记录手势起始边缘,决定退出页滑出方向。
    var seekMode by remember { mutableStateOf(false) }
    var backSwipeEdge by remember { mutableStateOf(BackEventCompat.EDGE_LEFT) }

    val isRoot: Boolean = nav.isRoot

    // 统一"打开内置 WebView"。
    //
    // 记录浏览历史:在此唯一入口拦截,全 App 覆盖。source 为来源标签
    // ("GitHub Trending"/"日报"/"AI HOT"…),由各调用点显式传入,可空。
    val wideDetailHostRef = remember { object { var active: Boolean = false } }
    val openUrl: (String, String, String?) -> Unit = { url, title, source ->
        if (nav.push(Page.Web(url, title, source))) {
            scope.launch { browseHistoryRepo.record(url, title, source) }
        }
    }
    val openExternalUrl: (String, String, String?, Boolean) -> Unit = { url, title, source, replaceTopInSplit ->
        val target = Page.Web(url, title, source)
        val navigated = if (replaceTopInSplit) {
            nav.replaceTop(target, ignoreTransitionGuard = true)
        } else {
            nav.push(target, ignoreTransitionGuard = true)
        }
        if (navigated) {
            scope.launch { browseHistoryRepo.record(url, title, source) }
        }
    }

    // 网页标题回写:WebView 加载完成后拿到真实标题,更新历史记录(而非占位"加载中…")。
    // 不更新 visitedAt,避免回写把条目顶到最前。同一 URL 已收藏/稍后读时同步更新标题。
    val onTitleResolved: (String, String) -> Unit = { url, resolvedTitle ->
        scope.launch {
            browseHistoryRepo.updateTitle(url, resolvedTitle)
            favoritesRepo.updateTitle(url, resolvedTitle)
            readLaterRepo.updateTitle(url, resolvedTitle)
        }
    }

    // 剪贴板链接检测（设置页显式开启，默认关闭）：仅在冷启动或从后台切回前台获焦时触发一次。
    // 先读 primaryClipDescription 元数据过滤非文本 / 本 App 自写 / 未变化时间戳（Android 12+ 零系统 Toast），
    // 再用严格解析提取公网链接，并按归一化 URL 持久化去重、跳过当前正在阅读 / 已在稍后读 / 已收藏的链接。
    var onboardingVisible by remember { mutableStateOf(false) }
    var lastDetectedClipboardUrl by remember { mutableStateOf<String?>(null) }
    var pendingClipboardLink by remember { mutableStateOf<SharedLink?>(null) }
    LaunchedEffect(windowFocusTick) {
        if (windowFocusTick <= 0) return@LaunchedEffect
        if (pendingSharedLink != null || pendingClipboardLink != null || onboardingVisible) return@LaunchedEffect
        if (!settingsStore.clipboardLinkDetectFlow.first()) return@LaunchedEffect

        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@LaunchedEffect
        val meta = readClipboardMetadata(cm)
        val persistedTs = settingsStore.getLastClipboardTimestamp()
        if (!shouldReadClipboardPayload(meta, persistedTs)) return@LaunchedEffect

        if (meta.timestamp > 0L) {
            settingsStore.setLastClipboardTimestamp(meta.timestamp)
        }

        val text = readClipboardPlainText(cm)
        val link = extractClipboardLink(text) ?: return@LaunchedEffect
        val normalizedUrl = cleanShareUrl(link.url).ifBlank { link.url }
        if (normalizedUrl == lastDetectedClipboardUrl) return@LaunchedEffect
        val persistedUrl = settingsStore.getLastClipboardUrl()?.let { cleanShareUrl(it).ifBlank { it } }
        if (normalizedUrl == persistedUrl) {
            lastDetectedClipboardUrl = normalizedUrl
            return@LaunchedEffect
        }
        lastDetectedClipboardUrl = normalizedUrl
        settingsStore.setLastClipboardUrl(normalizedUrl)

        val activeWebUrl = (nav.entries.lastOrNull()?.page as? Page.Web)?.url
            ?.let { cleanShareUrl(it).ifBlank { it } }
        if (activeWebUrl == normalizedUrl) return@LaunchedEffect
        if (readLaterRepo.contains(normalizedUrl) || favoritesRepo.contains(normalizedUrl)) {
            return@LaunchedEffect
        }
        pendingClipboardLink = link
    }

    // 外部入口要求直达 AI 服务页(系统选中翻译的「去设置」入口)
    LaunchedEffect(openAiServiceOnLaunch) {
        if (openAiServiceOnLaunch) {
            nav.push(Page.AiService, ignoreTransitionGuard = true)
            onAiServiceConsumed()
        }
    }

    // 桌面快捷方式直达目标页:清空既有二级页栈后直达，按一次返回即回到「今天」
    LaunchedEffect(pendingShortcutPage) {
        val target = pendingShortcutPage ?: return@LaunchedEffect
        nav.replaceWith(target)
        onShortcutPageConsumed()
    }

    // 桌面小组件点击热点行:清空旧栈并走内置 WebView 打开文章，同步记录浏览历史
    LaunchedEffect(pendingWidgetWebLaunch) {
        val req = pendingWidgetWebLaunch ?: return@LaunchedEffect
        nav.replaceWith(Page.Web(req.url, req.title, req.source))
        scope.launch { browseHistoryRepo.record(req.url, req.title, req.source) }
        onWidgetWebLaunchConsumed()
    }

    // 桌面小组件点击日期区 / 展开全部:回到「今天」根页
    LaunchedEffect(pendingWidgetOpenToday) {
        if (pendingWidgetOpenToday) {
            nav.popToRoot()
            onWidgetOpenTodayConsumed()
        }
    }

    // 稍后读数量变动时同步刷新桌面小组件胶囊数字（跳过首帧，避免无谓重绘）
    LaunchedEffect(readLaterRepo) {
        readLaterRepo.observeCount().drop(1).collect {
            DailyCalendarWidgetUpdater.notifyDataChanged(appContext)
        }
    }

    // 全局轻提示顶部胶囊(「已是最新批次」/ 离线兜底的宿主,样式见 NoticePill):
    // 替代原 Material 默认 Snackbar —— 与项目的悬浮玻璃药丸家族同款视觉。
    val noticeState = rememberNoticePillState()

    // 离线兜底提示:归档取数落到盘上旧数据时弹一次(每次离线事件只提示一次,
    // 任一请求网络成功后状态复位,下次再离线会重新提示);恢复在线且前台仍是
    // 离线胶囊时提前淡出。不做常驻横幅 —— 会盖住各页顶栏的返回导航;数据新旧
    // 由列表页自带的「数据更新时间」头体现。
    val offlineMode by ArchiveHttpClient.offlineMode.collectAsStateWithLifecycle()
    val offlineBannerText = stringResource(R.string.offline_banner)
    LaunchedEffect(Unit) {
        snapshotFlow { offlineMode }.collect { offline ->
            if (offline) {
                noticeState.show(
                    offlineBannerText,
                    OFFLINE_NOTICE_DURATION_MS,
                    tag = OFFLINE_NOTICE_TAG
                )
            } else {
                noticeState.clearIfTag(OFFLINE_NOTICE_TAG)
            }
        }
    }

    // 「已是最新一期」轻提示:用户下拉强刷成功但批次指纹未变时,各页 ViewModel 经
    // RefreshNotices 发事件(归档每日定时更新,刷新大概率无新内容;完整播放刷新动画
    // 却纹丝不动会被误读为「App 坏了」,这里主动说清「这期的都看过了」)。
    // 与离线提示共用胶囊宿主;2 秒节流防多页连刷排队连弹。
    // 时间戳缺失(0)时退化为不带时间的短文案。
    val noNewBatchText = stringResource(R.string.refresh_no_new_batch)
    val noNewBatchPlain = stringResource(R.string.refresh_no_new_batch_plain)
    val noNewBatchTimeFmt = stringResource(R.string.date_fmt_month_day_time_dash)
    LaunchedEffect(Unit) {
        var lastShownAt = 0L
        RefreshNotices.noNewBatch.collect { dataAtMs ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastShownAt >= 2_000L) {
                lastShownAt = now
                val message = if (dataAtMs > 0) {
                    val time = SimpleDateFormat(noNewBatchTimeFmt, Locale.getDefault()).format(Date(dataAtMs))
                    String.format(noNewBatchText, time)
                } else {
                    // 时间戳缺失:退化为不带时间的短文案
                    noNewBatchPlain
                }
                noticeState.show(message, BATCH_NOTICE_DURATION_MS)
            }
        }
    }

    // 全局轻提示(UiToasts):系统 Toast 的应用内替代。下载/复制/安装提示等
    // 任意调用点经单例通道发文字,这里统一弹顶部胶囊(与上面两条提示同宿主,
    // 同 [BATCH_NOTICE_DURATION_MS] 时长;文字已由调用方拼装完成)。
    // 带动作的提示(滑删「撤销」)留 6 秒反应时间,纯文字仍 2.5 秒。
    LaunchedEffect(Unit) {
        UiToasts.events.collect { event ->
            if (event.actionLabel != null && event.onAction != null) {
                noticeState.show(
                    event.text,
                    ACTION_NOTICE_DURATION_MS,
                    actionLabel = event.actionLabel,
                    onAction = event.onAction
                )
            } else {
                noticeState.show(event.text, BATCH_NOTICE_DURATION_MS)
            }
        }
    }

    // 当前屏幕:根页 或 二级页。用作转场的 currentState/targetState。
    val screen: Screen = nav.screen

    // 可寻址转场:普通导航 animateTo 补间;预测返回手势期间按进度 seekTo。
    val navTransitionState = remember { SeekableTransitionState(screen) }
    val navTransition = rememberTransition(navTransitionState, label = "nav")

    // 宽屏双栏下的「一键全屏精读」开关:离开详情页时自动复位。
    var splitDetailFullscreen by rememberSaveable { mutableStateOf(false) }
    val topEntry = nav.entries.lastOrNull()
    val isDetailOnTop = topEntry?.page?.isSplitDetail == true
    LaunchedEffect(isDetailOnTop) {
        if (!isDetailOnTop) splitDetailFullscreen = false
    }

    // 左右槽各自持有独立的 SaveableStateHolder，物理隔离互不干扰:
    //  - leftStateHolder: 专供左侧常驻 AnimatedContent(单屏全量页面 + 双栏左栏前驱列表)
    //  - rightStateHolder: 专供宽屏右侧详情槽(WebView / HN 评论，双栏与一键全屏复用同一槽位零重建)
    // 彻底避免跨槽同帧切换(如 HN 评论从右栏退入左栏、或折叠屏跨越 840dp 开合)触发
    // SaveableStateHolderImpl "Key X was used multiple times" 崩溃。
    val leftStateHolder = rememberSaveableStateHolder()
    val rightStateHolder = rememberSaveableStateHolder()
    val knownEntryIds = remember { mutableSetOf<Long>() }

    // 二级页共用环境 + 显示偏好控制:构造一次分组下传 PageView,
    // 取代原先 40+ 个散参数的层层穿线。
    val pageEnv = PageEnv(
        settingsStore = settingsStore,
        configStore = configStore,
        usageStore = usageStore,
        aiConfig = aiConfig,
        browseHistoryRepo = browseHistoryRepo,
        favoritesRepo = favoritesRepo,
        readLaterRepo = readLaterRepo,
        articleSummaryRepo = articleSummaryRepo,
        articleSnapshotRepo = articleSnapshotRepo,
        articleExcerptRepo = articleExcerptRepo
    )
    val displayControls = DisplayControls(
        prefs = displayPrefs,
        onSelectTheme = onSelectTheme,
        onSelectFontScale = onSelectFontScale,
        onSelectLanguage = onSelectLanguage
    )
    // 宽屏双栏左栏专用:点新文章原地替换右侧详情页不叠栈;进其他二级页替换右栏退出双栏。
    val openUrlInSplit: (String, String, String?) -> Unit = { url, title, source ->
        if (nav.replaceTop(Page.Web(url, title, source), ignoreTransitionGuard = true)) {
            scope.launch { browseHistoryRepo.record(url, title, source) }
        }
    }
    val pushFromSplitLeft: (Page) -> Unit = { page ->
        nav.replaceTop(page, ignoreTransitionGuard = true)
    }
    val pushNormal: (Page) -> Unit = { page ->
        nav.push(page)
    }

    AiNewsHubTheme(
        darkTheme = darkTheme,
        fontScale = fontScale.scale
    ) {
        // 外层 AnimatedContent 只区分根容器(RootShell = 今天页)与二级页,二级页整屏
        // 替换根容器(2026-11-29 去底栏:根容器内层的 tab 切换转场与页脚条底栏已退场);
        // 转场规格见 pageTransition()/predictivePopTransition()。
        Surface {
            val haptics = rememberHaptics()
            var quickActionItem by remember { mutableStateOf<FeedQuickActionItem?>(null) }
            val onFeedQuickAction: (String, String, String) -> Unit = { url, title, source ->
                if (url.isNotBlank()) {
                    haptics.confirm()
                    quickActionItem = FeedQuickActionItem(url = url, title = title, source = source)
                }
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    // 横屏/平板统一避让左右挖孔(displayCutout)与侧边导航栏,外层 Surface 保持全屏延伸底色;
                    // 仅消费 Horizontal,不干扰各页顶栏 statusBars 与底栏 navigationBars 的既有消费链。
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            ) {
                val isExpandedWidth = maxWidth >= SPLIT_PANE_MIN_WIDTH
                val useWideDetailHost = isExpandedWidth && isDetailOnTop
                wideDetailHostRef.active = useWideDetailHost
                val showSplitPane = useWideDetailHost && !splitDetailFullscreen
                val activeDetailEntry = if (isDetailOnTop) topEntry else null
                val leftScreen: Screen = if (nav.entries.size >= 2) {
                    val prev = nav.entries[nav.entries.lastIndex - 1]
                    Screen.Secondary(prev.page, prev.id)
                } else {
                    Screen.RootShell
                }

                // 同步单屏转场状态机:
                // - 单屏模式:补间动画到目标 screen;
                // - 宽屏详情宿主模式:后台把 navTransitionState 预先对齐到前驱页 leftScreen,
                //   这样用户关闭右栏(nav.pop() 后 screen == leftScreen)退回单屏的第一帧即直接命中
                //   leftScreen,常驻左槽原位展开回单屏且不闪一帧全屏 Web。
                val desiredTransitionTarget = if (useWideDetailHost) leftScreen else screen
                // 转场期拦截用户侧重复 push:仅单屏 AnimatedContent 补间期间或预测返回拖动中拦截;
                // 宽屏详情宿主无整屏补间,放行右栏内部 push(如 HN 评论进原文 WebView、未配 AI 跳设置页)。
                nav.isTransitioningProvider = {
                    (!useWideDetailHost && (
                        navTransitionState.currentState != desiredTransitionTarget ||
                            navTransitionState.currentState != navTransitionState.targetState
                        )) || seekMode
                }
                LaunchedEffect(desiredTransitionTarget, useWideDetailHost) {
                    if (useWideDetailHost) {
                        if (navTransitionState.currentState != desiredTransitionTarget ||
                            navTransitionState.targetState != desiredTransitionTarget
                        ) {
                            navTransitionState.snapTo(desiredTransitionTarget)
                        }
                    } else if (navTransitionState.currentState != desiredTransitionTarget &&
                        navTransitionState.targetState != desiredTransitionTarget
                    ) {
                        navTransitionState.animateTo(desiredTransitionTarget)
                    }
                }

                // 仅在转场彻底落位到目标页后清理已出栈条目在左右两个 SaveableStateHolder 中的残留状态,
                // 避免窄屏 pop 离场动画尚未播完时提前移除离场页状态。
                LaunchedEffect(
                    nav.entries,
                    navTransition.currentState,
                    navTransition.targetState,
                    desiredTransitionTarget
                ) {
                    val alive = nav.entries.mapTo(mutableSetOf()) { it.id }
                    knownEntryIds.addAll(alive)
                    if (navTransition.currentState == navTransition.targetState &&
                        navTransition.currentState == desiredTransitionTarget
                    ) {
                        val stale = knownEntryIds.filter { it !in alive }
                        stale.forEach { id ->
                            leftStateHolder.removeState(id)
                            rightStateHolder.removeState(id)
                            knownEntryIds.remove(id)
                        }
                    }
                }

                // 宽屏详情宿主模式下系统返回直接关闭右侧详情(若 WebView 内有历史或侧边面板,内层 BackHandler 优先处理)。
                BackHandler(enabled = useWideDetailHost) {
                    nav.pop()
                }

                // 单屏模式系统返回 + 预测返回手势(WebView 内层 BackHandler 后组合、优先级更高):
                // 当宽屏从非双栏页(如 AI 服务设置)退回双栏详情页时,改用普通 BackHandler 避免
                // 在 leftStateHolder 内临时 seekTo 挂载一个废弃全屏 WebView。
                val prevPageForBack = if (nav.entries.size > 1) nav.entries[nav.entries.lastIndex - 1].page else null
                val skipPredictiveToSplit = isExpandedWidth && !useWideDetailHost && prevPageForBack?.isSplitDetail == true
                BackHandler(enabled = !isRoot && !useWideDetailHost && skipPredictiveToSplit) {
                    nav.pop()
                }
                PredictiveBackHandler(enabled = !isRoot && !useWideDetailHost && !skipPredictiveToSplit) { progress ->
                    val from = screen
                    val to: Screen = if (nav.entries.size > 1) {
                        val prev = nav.entries[nav.entries.lastIndex - 1]
                        Screen.Secondary(prev.page, prev.id)
                    } else {
                        Screen.RootShell
                    }
                    nav.isNavigatingBack = true
                    try {
                        progress.collect { event ->
                            seekMode = true
                            backSwipeEdge = event.swipeEdge
                            navTransitionState.seekTo(event.progress, to)
                        }
                        navTransitionState.animateTo(
                            targetState = to,
                            animationSpec = tween(Motion.MEDIUM, easing = Motion.EmphasizedDecel)
                        )
                        nav.pop()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        withContext(NonCancellable) {
                            navTransitionState.animateTo(
                                targetState = from,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Motion.SPRING_STIFFNESS
                                )
                            )
                        }
                        throw e
                    } finally {
                        seekMode = false
                    }
                }

                SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        // 预测返回拖动与取消回弹期间关闭共享容器,让整页(含搜索栏)1:1 跟手剥离,
                        // 避免搜索框脱离缩小的页面浮空乱飞。
                        LocalSharedTransitionScope provides if (seekMode || useWideDetailHost) null else this,
                        LocalFeedQuickAction provides onFeedQuickAction
                    ) {
                        val leftPaneWidth = (maxWidth * 0.40f)
                            .coerceIn(SPLIT_LEFT_PANE_MIN_WIDTH, SPLIT_LEFT_PANE_MAX_WIDTH)
                        val showLeftSlot = !useWideDetailHost || showSplitPane

                        // 单一常驻 Row 宿主(不再在双栏/单屏间销毁重建整棵 AnimatedContent):
                        // - 左侧主槽:单屏时占满 weight(1f),双栏时收缩为 leftPaneWidth(340–460dp),
                        //   仅宽屏一键全屏时隐去;内部始终走 leftStateHolder,列表原位无感缩放。
                        // - 右侧详情槽:仅宽屏且栈顶为详情页(WebView / HN 评论)时出现,走独立 rightStateHolder,
                        //   切换「全屏阅读 / 恢复分栏」时右槽原位不动、WebView 零重建。
                        Row(modifier = Modifier.fillMaxSize()) {
                            if (showLeftSlot) {
                                Box(
                                    modifier = if (showSplitPane) {
                                        Modifier
                                            .width(leftPaneWidth)
                                            .fillMaxHeight()
                                    } else {
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    }
                                ) {
                                    navTransition.AnimatedContent(
                                        transitionSpec = {
                                            // 转场策略由页面自身声明的 navStyle + 导航方向驱动,集中配置于
                                            // pageTransition()/predictivePopTransition()/searchContainerTransition()。
                                            // 预测返回手势期间(seekMode)切换为跟手的 predictive 规格;
                                            // 根页 ↔ 本地搜索直连转场改用容器伴随淡化,避免整页 PUSH 横推与共享搜索框打架。
                                            when {
                                                seekMode -> predictivePopTransition(
                                                    enter = targetState.navStyle,
                                                    exit = initialState.navStyle,
                                                    swipeEdge = backSwipeEdge
                                                )
                                                isRootSearchTransition(initialState, targetState) ->
                                                    searchContainerTransition(back = nav.isNavigatingBack)
                                                else -> pageTransition(
                                                    enter = targetState.navStyle,
                                                    exit = initialState.navStyle,
                                                    back = nav.isNavigatingBack
                                                )
                                            }
                                        },
                                        contentAlignment = Alignment.TopCenter,
                                        modifier = Modifier.fillMaxSize()
                                    ) { s ->
                                        CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                            leftStateHolder.SaveableStateProvider(s.stateKey) {
                                                // 单屏宽视口下对非全宽页面居中限宽 760dp;双栏左栏本身已限 340–460dp 直接铺满
                                                Box(
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentAlignment = Alignment.TopCenter
                                                ) {
                                                    Box(
                                                        modifier = if (s.usesFullWidth || showSplitPane) {
                                                            Modifier.fillMaxSize()
                                                        } else {
                                                            Modifier
                                                                .widthIn(max = READABLE_CONTENT_MAX_WIDTH)
                                                                .fillMaxSize()
                                                        }
                                                    ) {
                                                        val leftOpenUrl = if (showSplitPane) openUrlInSplit else openUrl
                                                        val leftPush = if (showSplitPane) pushFromSplitLeft else pushNormal
                                                        when (s) {
                                                            // 根容器 = 唯一根页「今天」;二级页结构上不含常驻导航件
                                                            is Screen.RootShell -> TodayRoot(
                                                                nav = nav,
                                                                readLaterRepo = readLaterRepo,
                                                                onOpenUrl = leftOpenUrl,
                                                                onPush = leftPush
                                                            )
                                                            is Screen.Secondary -> PageView(
                                                                page = s.page,
                                                                nav = nav,
                                                                onOpenUrl = leftOpenUrl,
                                                                onTitleResolved = onTitleResolved,
                                                                env = pageEnv,
                                                                display = displayControls,
                                                                darkTheme = darkTheme,
                                                                enterSettled = showSplitPane ||
                                                                    transition.currentState == EnterExitState.Visible,
                                                                onBackOverride = if (showSplitPane) {
                                                                    { nav.popSplitList() }
                                                                } else null,
                                                                onPush = leftPush
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (showSplitPane) {
                                VerticalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }

                            if (useWideDetailHost && activeDetailEntry != null) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    Box(
                                        modifier = if (activeDetailEntry.page.usesFullWidth || showSplitPane) {
                                            Modifier.fillMaxSize()
                                        } else {
                                            Modifier
                                                .widthIn(max = READABLE_CONTENT_MAX_WIDTH)
                                                .fillMaxSize()
                                        }
                                    ) {
                                        key(activeDetailEntry.id) {
                                            rightStateHolder.SaveableStateProvider(activeDetailEntry.id) {
                                                PageView(
                                                    page = activeDetailEntry.page,
                                                    nav = nav,
                                                    onOpenUrl = openUrl,
                                                    onTitleResolved = onTitleResolved,
                                                    env = pageEnv,
                                                    display = displayControls,
                                                    darkTheme = darkTheme,
                                                    enterSettled = true,
                                                    isSplitPane = showSplitPane,
                                                    isSplitFullscreen = splitDetailFullscreen,
                                                    onToggleSplitFullscreen = {
                                                        splitDetailFullscreen = !splitDetailFullscreen
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 剪贴板链接检测非模态轻提示浮条：浮于底部、不阻断浏览，8 秒未操作自动淡出。
                val clipboardSavedMsg = stringResource(R.string.share_link_saved)
                val clipboardAlreadySavedMsg = stringResource(R.string.share_link_already_saved)
                val clipboardSourceLabel = stringResource(R.string.read_later_source_external)
                val replaceOnExternalOpen = useWideDetailHost && topEntry?.page is Page.Web
                val clipboardBannerBottomExtra = if (topEntry?.page is Page.Web) 62.dp else 0.dp
                ClipboardLinkBanner(
                    link = if (pendingSharedLink == null) pendingClipboardLink else null,
                    onOpen = { link ->
                        pendingClipboardLink = null
                        openExternalUrl(link.url, link.title, clipboardSourceLabel, replaceOnExternalOpen)
                    },
                    onSave = { link ->
                        pendingClipboardLink = null
                        scope.launch {
                            val added = readLaterRepo.add(link.url, link.title, clipboardSourceLabel)
                            noticeState.show(
                                if (added) clipboardSavedMsg else clipboardAlreadySavedMsg,
                                BATCH_NOTICE_DURATION_MS
                            )
                        }
                    },
                    onDismiss = { pendingClipboardLink = null },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = clipboardBannerBottomExtra)
                )

                // 全局轻提示胶囊宿主:「已是最新批次」/ 离线兜底 / UiToasts 都从这里浮现，
                // 内部通过独立顶层无焦点窗口渲染，确保悬浮于页面与各类对话框/弹层之上。
                NoticePillHost(state = noticeState)
            }

            // 全局信息流条目长按轻量动作弹层（加入稍后读 / 复制链接），覆盖今天、过刊、周刊、搜索、热词与 8 源二级页
            quickActionItem?.let { item ->
                val savedMsg = stringResource(R.string.share_link_saved)
                val alreadySavedMsg = stringResource(R.string.share_link_already_saved)
                val copiedMsg = stringResource(R.string.feed_toast_link_copied)
                FeedItemQuickActionSheet(
                    title = item.title,
                    onDismiss = { quickActionItem = null },
                    onAddReadLater = {
                        quickActionItem = null
                        scope.launch {
                            val added = readLaterRepo.add(
                                item.url,
                                item.title,
                                item.source.ifBlank { null }
                            )
                            UiToasts.show(if (added) savedMsg else alreadySavedMsg)
                        }
                    },
                    onCopyLink = {
                        quickActionItem = null
                        copyToClipboard(appContext, cleanShareUrl(item.url), copiedMsg)
                    }
                )
            }

            // 外部链接分享确认弹窗（仅服务系统 ACTION_SEND 主动分享）:挂在 AiNewsHubTheme 内以继承当前浅/深色主题。
            pendingSharedLink?.let { link ->
                val savedMsg = stringResource(R.string.share_link_saved)
                val alreadySavedMsg = stringResource(R.string.share_link_already_saved)
                val externalSourceLabel = stringResource(R.string.read_later_source_external)
                SharedLinkConfirmDialog(
                    link = link,
                    onOpen = {
                        onPendingSharedLinkDismissed()
                        openExternalUrl(link.url, link.title, externalSourceLabel, wideDetailHostRef.active && topEntry?.page is Page.Web)
                    },
                    onSave = {
                        onPendingSharedLinkDismissed()
                        scope.launch {
                            val added = readLaterRepo.add(link.url, link.title, externalSourceLabel)
                            noticeState.show(
                                if (added) savedMsg else alreadySavedMsg,
                                BATCH_NOTICE_DURATION_MS
                            )
                        }
                    },
                    onDismiss = onPendingSharedLinkDismissed
                )
            }

            // 首次启动引导:一次性 BottomSheet,悬浮于任意页面 / 二级页之上。须挂在
            // AiNewsHubTheme 内 —— ModalBottomSheet 沿调用处 CompositionLocal 取主题色,
            // 放主题外深色模式会退化成默认浅色。
            // (冷启动新数据弹窗 NewDataPrompt 已随 v1.4.0 日刊化移除:每日通知 +
            //  首屏 Hero 已覆盖其职能,冷启动不再叠加第二张 sheet。)
            OnboardingHost(
                settingsStore = settingsStore,
                onVisibilityChange = { onboardingVisible = it }
            )

            // 远程配置同步(app_config.json → 批次时刻表):无 UI,每次进程启动
            // 拉一次并应用到 PipelineSchedule,失败静默回退内置默认表
            AppConfigSyncHost()
        }
    }
}

/**
 * 判断本次顶层换页是否为「根页(今天) ↔ 本地搜索」直连转场。
 * 仅此直连路径存在共享搜索容器([com.peng.ainewshub.ui.anim.sharedSearchBounds]),
 * 其余入口(热词 / 词云 → 本地搜索、本地搜索 → WebView)仍走标准 PUSH 转场。
 */
internal fun isRootSearchTransition(initial: Screen, target: Screen): Boolean =
    (initial is Screen.RootShell && target is Screen.Secondary && target.page is Page.LocalSearch) ||
        (target is Screen.RootShell && initial is Screen.Secondary && initial.page is Page.LocalSearch)
