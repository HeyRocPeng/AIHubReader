package com.peng.ainewshub.data.repo

import android.content.Context
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.db.ArticleExcerptDao
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.ui.webview.cleanShareUrl
import com.peng.ainewshub.ui.webview.extractDisplayHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map

/** 单条摘录正文字符上限，防止误全选整篇文章导致超大文本落库。 */
internal const val MAX_EXCERPT_QUOTE_CHARS = 4000

/** 选区前后文锚点最大长度（W3C TextQuoteSelector 风格）。 */
internal const val MAX_EXCERPT_ANCHOR_CHARS = 48

/** 个人想法最大长度。 */
internal const val MAX_EXCERPT_NOTE_CHARS = 1000

private val EXCERPT_WHITESPACE_REGEX = Regex("\\s+")
private val EXCERPT_MULTI_NEWLINE_REGEX = Regex("\\n{3,}")

/**
 * 归一化摘录文本用于去重比较：合并任意连续空白为单空格并裁剪首尾。
 */
internal fun normalizeExcerptKey(text: String): String =
    text.trim().replace(EXCERPT_WHITESPACE_REGEX, " ")

/**
 * 清洗待保存的摘录正文：规范换行符、压缩超过两行的空行、裁剪首尾并做长度护栏。
 */
internal fun sanitizeExcerptQuote(raw: String): String {
    val normalized = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(EXCERPT_MULTI_NEWLINE_REGEX, "\n\n")
        .trim()
    return if (normalized.length <= MAX_EXCERPT_QUOTE_CHARS) {
        normalized
    } else {
        normalized.take(MAX_EXCERPT_QUOTE_CHARS).trimEnd()
    }
}

/** 清洗前后文锚点（压缩空白并截断至合理长度）。 */
internal fun sanitizeExcerptAnchor(raw: String, keepEnd: Boolean): String {
    val compact = raw.replace(EXCERPT_WHITESPACE_REGEX, " ").trim()
    if (compact.length <= MAX_EXCERPT_ANCHOR_CHARS) return compact
    return if (keepEnd) {
        compact.takeLast(MAX_EXCERPT_ANCHOR_CHARS).trimStart()
    } else {
        compact.take(MAX_EXCERPT_ANCHOR_CHARS).trimEnd()
    }
}

/** 保存摘录结果：[created] 为 false 表示同文同句已存在，直接返回已有记录。 */
data class SaveExcerptResult(
    val entity: ArticleExcerptEntity,
    val created: Boolean
)

/**
 * 文章摘录 Repository —— 封装保存去重、批注编辑、按文章观察与全库分页。
 */
class ArticleExcerptRepository(
    private val dao: ArticleExcerptDao,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    constructor(context: Context) : this(AppDatabase.get(context).articleExcerptDao())

    private val asyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 分页摘录列表（按创建时间倒序）。 */
    fun observePage(limit: Int): Flow<List<ArticleExcerptEntity>> = dao.observePage(limit)

    /** 全库搜索摘录（匹配正文 / 想法 / 标题 / 域名 / 来源）。 */
    fun search(query: String, limit: Int): Flow<List<ArticleExcerptEntity>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return dao.observePage(limit)
        return dao.search(escapeLikePattern(trimmed), limit)
    }

    /** 摘录总数流。 */
    fun observeCount(): Flow<Int> = dao.observeCount()

    /** 观察某篇文章（支持同时传入入口 URL 与重定向后当前 URL）的全部摘录。 */
    fun observeForUrls(urls: Collection<String>): Flow<List<ArticleExcerptEntity>> {
        val cleanUrls = urls
            .map { cleanShareUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
        if (cleanUrls.isEmpty()) return flowOf(emptyList())
        return dao.observeByCleanUrls(cleanUrls)
    }

    /**
     * 保存一条新摘录；若同一 [cleanUrl] 下已存在归一化内容一致的摘录则不重复落库。
     * 返回 null 表示入参 URL 或摘录内容为空。
     */
    suspend fun save(
        url: String,
        title: String,
        source: String?,
        quote: String,
        prefix: String = "",
        suffix: String = "",
        note: String = ""
    ): SaveExcerptResult? {
        val rawUrl = url.trim()
        val cleanUrl = cleanShareUrl(rawUrl)
        val cleanQuote = sanitizeExcerptQuote(quote)
        if (cleanUrl.isBlank() || cleanQuote.isBlank()) return null

        val cleanPrefix = sanitizeExcerptAnchor(prefix, keepEnd = true)
        val cleanSuffix = sanitizeExcerptAnchor(suffix, keepEnd = false)
        val cleanNote = note.trim().take(MAX_EXCERPT_NOTE_CHARS)
        val normalizedTarget = normalizeExcerptKey(cleanQuote)

        val existing = dao.getByCleanUrl(cleanUrl).firstOrNull {
            normalizeExcerptKey(it.quote) == normalizedTarget
        }
        if (existing != null) {
            // 若旧记录缺少锚点且本次采集到了锚点，顺手补全以便正文高亮恢复
            val shouldBackfillAnchor =
                (existing.prefix.isBlank() && cleanPrefix.isNotBlank()) ||
                    (existing.suffix.isBlank() && cleanSuffix.isNotBlank())
            if (shouldBackfillAnchor) {
                val now = clock()
                val mergedPrefix = existing.prefix.ifBlank { cleanPrefix }
                val mergedSuffix = existing.suffix.ifBlank { cleanSuffix }
                dao.updateAnchor(existing.id, mergedPrefix, mergedSuffix, now)
                return SaveExcerptResult(
                    entity = existing.copy(
                        prefix = mergedPrefix,
                        suffix = mergedSuffix,
                        updatedAt = now
                    ),
                    created = false
                )
            }
            return SaveExcerptResult(entity = existing, created = false)
        }

        val now = clock()
        val host = extractDisplayHost(cleanUrl)
        val safeTitle = title.trim().ifBlank { host.ifBlank { cleanUrl } }
        val cleanSource = source?.trim()?.takeIf { it.isNotEmpty() }
        val entity = ArticleExcerptEntity(
            cleanUrl = cleanUrl,
            url = rawUrl,
            title = safeTitle,
            host = host,
            source = cleanSource,
            quote = cleanQuote,
            prefix = cleanPrefix,
            suffix = cleanSuffix,
            note = cleanNote,
            createdAt = now,
            updatedAt = now
        )
        val id = dao.insert(entity)
        return SaveExcerptResult(entity = entity.copy(id = id), created = true)
    }

    /** 更新单条摘录的个人想法。 */
    suspend fun updateNote(id: Long, note: String) {
        val cleanNote = note.trim().take(MAX_EXCERPT_NOTE_CHARS)
        dao.updateNote(id = id, note = cleanNote, updatedAt = clock())
    }

    /** 删除单条摘录。 */
    suspend fun delete(id: Long) {
        dao.deleteById(id)
    }

    /** 恢复单条摘录（供左滑删除撤销使用）。 */
    suspend fun restore(entity: ArticleExcerptEntity): Long = dao.insert(entity)

    /** 跨页面安全的异步恢复（退出 WebView 后点顶部撤销仍可完成）。 */
    fun restoreAsync(entity: ArticleExcerptEntity) {
        asyncScope.launch { runCatching { dao.insert(entity) } }
    }

    /** 清空全部摘录。 */
    suspend fun clearAll() {
        dao.clearAll()
    }

    /** 读取全部摘录（供备份导出使用）。 */
    suspend fun getAll(): List<ArticleExcerptEntity> = dao.getAll()
}
