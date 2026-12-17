package com.peng.ainewshub.ui.nav

import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import com.peng.ainewshub.ui.components.EXTRA_INTERNAL_CLIPBOARD
import com.peng.ainewshub.ui.webview.cleanShareUrl
import java.net.URI

/** 被动剪贴板检测的文本上限，过滤整段文章、代码与日志。 */
internal const val MAX_CLIPBOARD_TEXT_LENGTH = 800

/** 被动剪贴板检测的非空行数上限，过滤多行代码、堆栈或聊天记录。 */
internal const val MAX_CLIPBOARD_LINES = 5

/** 被动剪贴板允许直接沿用为标题的最大长度；超出则清空交由后台抓真实网页标题。 */
private const val MAX_CLIPBOARD_TITLE_LENGTH = 80

/** 明显属于代码、命令或日志而非文章标题的字符/片段特征。 */
private val CODE_LIKE_TITLE_REGEX = Regex("""[{};`\t]|^\s*(curl|wget|git|adb|npm|pip|python|java|kotlin|error:|exception|at\s+\w+\.)""", RegexOption.IGNORE_CASE)

/** 剪贴板元数据快照（仅经 `primaryClipDescription` 获取，Android 12+ 不触发系统隐私 Toast）。 */
internal data class ClipboardMetadata(
    val hasPrimaryClip: Boolean,
    val isTextLike: Boolean,
    val isInternalCopy: Boolean,
    val timestamp: Long
)

/**
 * 读取剪贴板元数据而不读取正文（Android 12+ 零系统 Toast）。
 */
internal fun readClipboardMetadata(cm: ClipboardManager): ClipboardMetadata {
    if (!cm.hasPrimaryClip()) {
        return ClipboardMetadata(
            hasPrimaryClip = false,
            isTextLike = false,
            isInternalCopy = false,
            timestamp = 0L
        )
    }
    val desc = runCatching { cm.primaryClipDescription }.getOrNull()
        ?: return ClipboardMetadata(
            hasPrimaryClip = false,
            isTextLike = false,
            isInternalCopy = false,
            timestamp = 0L
        )
    val isTextLike = desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
        desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
    val isInternalCopy = desc.extras?.getBoolean(EXTRA_INTERNAL_CLIPBOARD, false) == true
    val timestamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) desc.timestamp else 0L
    return ClipboardMetadata(
        hasPrimaryClip = true,
        isTextLike = isTextLike,
        isInternalCopy = isInternalCopy,
        timestamp = timestamp
    )
}

/**
 * 根据剪贴板元数据判定是否值得调用 `primaryClip` 读取正文。
 *  - 无内容、非文本 MIME、本 App 自身写入均直接跳过；
 *  - API 26+ 时间戳与上次已检值一致时直接跳过（剪贴板未变，避免 Android 12+ 反复弹系统 Toast）。
 */
internal fun shouldReadClipboardPayload(
    meta: ClipboardMetadata,
    lastCheckedTimestamp: Long
): Boolean {
    if (!meta.hasPrimaryClip || !meta.isTextLike || meta.isInternalCopy) return false
    if (meta.timestamp > 0L && meta.timestamp == lastCheckedTimestamp) return false
    return true
}

/**
 * 安全读取剪贴板首条纯文本，避免对未知 `content://` URI 调用 `coerceToText` 触发主线程 I/O。
 */
internal fun readClipboardPlainText(cm: ClipboardManager): String? {
    val clip = runCatching { cm.primaryClip }.getOrNull() ?: return null
    if (clip.itemCount <= 0) return null
    val item = clip.getItemAt(0) ?: return null
    item.text?.toString()?.let { return it }
    val uri = item.uri
    if (uri != null) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            return uri.toString()
        }
    }
    return null
}

/**
 * 面向被动剪贴板检测的严格链接提取：
 *  1) 限制总长度与非空行数，直接忽略整段日志、代码或长文；
 *  2) 复用 [extractSharedLink] 提取首个 `http(s)` 链接，并拒绝本机 / 私网 / 无点号主机名；
 *  3) 归一化 URL（经 [cleanShareUrl] 剥离追踪参数）以统一去重口径；
 *  4) 多行杂文本或代码风格残余文案不作为文章标题，清空后由稍后读后台抓取真实网页标题。
 */
internal fun extractClipboardLink(text: String?): SharedLink? {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty() || raw.length > MAX_CLIPBOARD_TEXT_LENGTH) return null
    val nonBlankLines = raw.lineSequence().count { it.isNotBlank() }
    if (nonBlankLines > MAX_CLIPBOARD_LINES) return null

    val parsed = extractSharedLink(raw) ?: return null
    val host = runCatching { URI(parsed.url).host }.getOrNull().orEmpty()
    if (!isPublicWebHost(host)) return null

    val cleanUrl = cleanShareUrl(parsed.url).ifBlank { parsed.url }
    val safeTitle = sanitizeClipboardTitle(parsed.title, nonBlankLines)
    return SharedLink(url = cleanUrl, title = safeTitle)
}

/**
 * 判定 host 是否像公网网页域名（排除 localhost、无点号单段主机名、IPv4/IPv6 回环与私网地址）。
 */
internal fun isPublicWebHost(host: String): Boolean {
    val h = host.trim().trimEnd('.').lowercase()
    if (h.isEmpty()) return false
    if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return false

    // IPv6 字面量（URI.host 带方括号，如 [::1]）
    if (h.startsWith('[') && h.endsWith(']')) {
        val inner = h.substring(1, h.length - 1)
        if (inner == "::1" || inner == "::" || inner.startsWith("fe80:") ||
            inner.startsWith("fc") || inner.startsWith("fd")
        ) {
            return false
        }
        return inner.contains(':')
    }

    // 必须至少包含一个点号（拒绝 http://intranet 等单段主机名）
    if (!h.contains('.')) return false

    // IPv4 字面量过滤回环与 RFC1918 / 链路本地私网段
    val ipv4Parts = h.split('.')
    if (ipv4Parts.size == 4 && ipv4Parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
        val octets = ipv4Parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val (a, b) = octets[0] to octets[1]
        if (a == 0 || a == 10 || a == 127) return false
        if (a == 169 && b == 254) return false
        if (a == 192 && b == 168) return false
        if (a == 172 && b in 16..31) return false
        return true
    }

    return true
}

/** 仅保留简洁可信的分享标题；多行或代码/日志风格文案清空，避免污染稍后读标题。 */
private fun sanitizeClipboardTitle(candidate: String, nonBlankLines: Int): String {
    val trimmed = candidate.trim()
    if (trimmed.isEmpty()) return ""
    if (nonBlankLines > 2) return ""
    if (trimmed.length > MAX_CLIPBOARD_TITLE_LENGTH) return ""
    if (CODE_LIKE_TITLE_REGEX.containsMatchIn(trimmed)) return ""
    if (trimmed.contains("http://", ignoreCase = true) || trimmed.contains("https://", ignoreCase = true)) {
        return ""
    }
    return trimmed
}
