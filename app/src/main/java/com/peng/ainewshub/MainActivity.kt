package com.peng.ainewshub

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.peng.ainewshub.data.backup.FullBackupManager
import com.peng.ainewshub.data.net.UpdateDownloadService
import com.peng.ainewshub.data.net.UpdateDownloadState
import com.peng.ainewshub.data.net.UpdateDownloader
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.i18n.AppLocale
import com.peng.ainewshub.ui.nav.AiNewsHubApp
import com.peng.ainewshub.ui.nav.AppShortcuts
import com.peng.ainewshub.ui.nav.Page
import com.peng.ainewshub.ui.nav.SharedLink
import com.peng.ainewshub.ui.nav.extractSharedLink
import com.peng.ainewshub.widget.WidgetWebLaunch

class MainActivity : ComponentActivity() {

    companion object {
        /** Intent extra:为 true 时启动后自动进入「AI 服务」页(系统选中翻译的「去设置」入口)。 */
        const val EXTRA_OPEN_AI_SERVICE = "com.peng.ainewshub.extra.OPEN_AI_SERVICE"

        /**
         * Intent extra:更新「下载完成,点击安装」通知的 contentIntent 直连本 Activity
         * (Android 12+ 禁止通知经 service/receiver trampoline 拉起 Activity),见
         * [installPendingUpdate]。
         */
        const val EXTRA_INSTALL_UPDATE = "com.peng.ainewshub.extra.INSTALL_UPDATE"

        /** Intent extra:桌面小组件点击日期区 / 「展开全部」回到「今天」根页。 */
        const val EXTRA_WIDGET_OPEN_TODAY = "com.peng.ainewshub.extra.WIDGET_OPEN_TODAY"

        /** Intent extra:桌面小组件离线态点击划词摘录卡片，直达摘录页。 */
        const val EXTRA_WIDGET_OPEN_EXCERPTS = "com.peng.ainewshub.extra.WIDGET_OPEN_EXCERPTS"

        /** Intent extra:桌面小组件点击热点行，在内置 WebView 中打开文章。 */
        const val EXTRA_WIDGET_OPEN_URL = "com.peng.ainewshub.extra.WIDGET_OPEN_URL"
        const val EXTRA_WIDGET_OPEN_TITLE = "com.peng.ainewshub.extra.WIDGET_OPEN_TITLE"
        const val EXTRA_WIDGET_OPEN_SOURCE = "com.peng.ainewshub.extra.WIDGET_OPEN_SOURCE"
    }

    /** 待确认的外部链接分享请求(Compose 状态:onCreate/onNewIntent 写入,弹窗确认/取消后清空)。 */
    private var pendingSharedLink by mutableStateOf<SharedLink?>(null)

    /** 待消费的「直达 AI 服务」请求(系统选词翻译「去设置」入口)。 */
    private var openAiServiceRequest by mutableStateOf(false)

    /** 待消费的桌面快捷方式目标页(长按图标直达稍后读 / 收藏 / AI 总结)。 */
    private var pendingShortcutPage by mutableStateOf<Page?>(null)

    /** 待消费的桌面小组件文章直达请求(点击热点行打开内置 WebView)。 */
    private var pendingWidgetWebLaunch by mutableStateOf<WidgetWebLaunch?>(null)

    /** 待消费的桌面小组件回根页请求(点击日期区 / 展开全部)。 */
    private var pendingWidgetOpenToday by mutableStateOf(false)

    /**
     * 前台回切获焦计数：仅在冷启动首次或经历 `onStop → onStart` 从后台返回前台且窗口获焦时递增，
     * 用于驱动可选的「剪贴板链接检测」（Android 10+ 须窗口获焦后才可读剪贴板；App 内关闭弹层 /
     * 下拉通知栏不经过 onStop，不会误触发）。
     */
    private var windowFocusTick by mutableIntStateOf(0)

    /** 是否待在下次窗口获焦时执行一次前台剪贴板检测（冷启动首次或 onStop 后置 true）。 */
    private var pendingClipboardCheck = false

    /** 应用内语言(设置页「语言」):非「跟随系统」时按用户选择包裹配置。 */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 冷启动外部入口:仅在全新启动时消费,避免旋转重建后重复触发
        if (savedInstanceState == null) {
            pendingClipboardCheck = true
            FullBackupManager.consumeLastRestoreResult(this)?.let { restoreResult ->
                val msg = if (restoreResult.success) {
                    getString(R.string.backup_full_restore_done)
                } else {
                    getString(R.string.backup_full_restore_rolled_back)
                }
                UiToasts.show(msg)
            }
            if (intent.getBooleanExtra(EXTRA_OPEN_AI_SERVICE, false)) {
                openAiServiceRequest = true
            }
            applyShortcutTarget(intent)
            applyWidgetLaunch(intent)
            applySharedLink(intent)
            installPendingUpdate(intent)
        }
        setContent {
            AiNewsHubApp(
                openAiServiceOnLaunch = openAiServiceRequest,
                onAiServiceConsumed = { openAiServiceRequest = false },
                pendingShortcutPage = pendingShortcutPage,
                onShortcutPageConsumed = { pendingShortcutPage = null },
                pendingWidgetWebLaunch = pendingWidgetWebLaunch,
                onWidgetWebLaunchConsumed = { pendingWidgetWebLaunch = null },
                pendingWidgetOpenToday = pendingWidgetOpenToday,
                onWidgetOpenTodayConsumed = { pendingWidgetOpenToday = false },
                pendingSharedLink = pendingSharedLink,
                onPendingSharedLinkDismissed = { pendingSharedLink = null },
                windowFocusTick = windowFocusTick
            )
        }
    }

    /** 真正退到后台不可见时打标，待下次回到前台并获焦时触发一次剪贴板检测。 */
    override fun onStop() {
        super.onStop()
        pendingClipboardCheck = true
    }

    /** 窗口获焦时仅消费一次来自冷启动或后台回切的检测请求，避免 App 内关弹窗误触发。 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingClipboardCheck) {
            pendingClipboardCheck = false
            windowFocusTick++
        }
    }

    /** 热启动(singleTask,Activity 已在栈内):外部入口经此直达。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_AI_SERVICE, false)) {
            openAiServiceRequest = true
        }
        applyShortcutTarget(intent)
        applyWidgetLaunch(intent)
        applySharedLink(intent)
        installPendingUpdate(intent)
    }

    /** 解析桌面快捷方式 Intent，写入待消费目标页。 */
    private fun applyShortcutTarget(intent: Intent) {
        AppShortcuts.extractTargetPage(intent)?.let { pendingShortcutPage = it }
    }

    /** 解析桌面小组件点击 Intent（打开单篇文章或返回「今天」根页）。 */
    private fun applyWidgetLaunch(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_WIDGET_OPEN_URL)?.trim().orEmpty()
        if (url.isNotEmpty()) {
            val title = intent.getStringExtra(EXTRA_WIDGET_OPEN_TITLE)?.trim().orEmpty()
            val source = intent.getStringExtra(EXTRA_WIDGET_OPEN_SOURCE)?.trim()?.ifEmpty { null }
            pendingWidgetWebLaunch = WidgetWebLaunch(
                url = url,
                title = title.ifEmpty { url },
                source = source
            )
            return
        }
        if (intent.getBooleanExtra(EXTRA_WIDGET_OPEN_EXCERPTS, false)) {
            pendingShortcutPage = Page.Excerpts
            return
        }
        if (intent.getBooleanExtra(EXTRA_WIDGET_OPEN_TODAY, false)) {
            pendingWidgetOpenToday = true
        }
    }

    /**
     * 消费「更新下载完成,点击安装」通知([EXTRA_INSTALL_UPDATE],contentIntent 直连
     * 本 Activity):拉起系统安装器安装后台下载好的 APK。与关于页弹窗内点「安装」
     * 同一通路 —— 需「安装未知应用」授权时 Toast 提示并跳系统设置。
     *
     * APK 落 cacheDir 可能已被系统低存储回收:文件不在即复位下载状态并提示重下,
     * 不带着失效路径去拉安装器。
     */
    private fun installPendingUpdate(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_INSTALL_UPDATE, false)) return
        val apk = (UpdateDownloadService.state.value as? UpdateDownloadState.Done)?.apk
        if (apk == null) {
            UpdateDownloadService.invalidateDone()
            UiToasts.show(getString(R.string.about_update_download_invalidated))
            return
        }
        when (UpdateDownloader.install(this, apk)) {
            UpdateDownloader.InstallState.NeedPermission -> {
                UiToasts.show(getString(R.string.about_update_install_hint))
                UpdateDownloader.requestInstallPermission(this)
            }
            UpdateDownloader.InstallState.FileMissing -> {
                UpdateDownloadService.invalidateDone()
                UiToasts.show(getString(R.string.about_update_download_invalidated))
            }
            UpdateDownloader.InstallState.Unavailable -> {
                UiToasts.show(getString(R.string.about_update_install_unavailable))
            }
            UpdateDownloader.InstallState.Started -> Unit
        }
    }

    /**
     * 处理系统分享面板发来的 `ACTION_SEND` (`text/plain`):
     * 提取首个合法 http(s) 链接后交给 UI 层弹确认框;提取不到时轻提示并留在当前页。
     */
    private fun applySharedLink(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val link = extractSharedLink(
            text = intent.getStringExtra(Intent.EXTRA_TEXT),
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        )
        if (link != null) {
            pendingSharedLink = link
        } else {
            UiToasts.show(getString(R.string.share_link_not_found))
        }
    }
}
