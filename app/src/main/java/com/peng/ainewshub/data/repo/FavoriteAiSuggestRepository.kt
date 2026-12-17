package com.peng.ainewshub.data.repo

import android.content.Context
import com.peng.ainewshub.data.AppException
import com.peng.ainewshub.data.HtmlUtil
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.db.ArticleSnapshotDao
import com.peng.ainewshub.data.db.ArticleSummaryDao
import com.peng.ainewshub.data.net.AiChatClient
import com.peng.ainewshub.data.prefs.AiConfig
import com.peng.ainewshub.data.prefs.AiUsageStore
import com.peng.ainewshub.ui.webview.ReaderArticleCache
import com.peng.ainewshub.ui.webview.cleanShareUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 收藏归类 AI 建议结果：
 * - [groupName] 为建议分组名（null 表示维持现状 / 不推荐新分组）；
 * - [isNewGroup] 为 true 表示该分组不在用户已有分组中，采纳时需先创建；
 * - [tags] 为规范化、去重并剔除已选标签后的候选标签列表。
 */
data class FavoriteAiSuggestion(
    val groupName: String?,
    val isNewGroup: Boolean,
    val tags: List<String>
) {
    val isEmpty: Boolean
        get() = groupName.isNullOrBlank() && tags.isEmpty()
}

/**
 * 收藏归类 AI 建议仓库 —— 复用 [AiChatClient] 与本地既有摘要 / 快照 / 阅读缓存，
 * 按需为收藏文章推荐最贴合的分组与 2-4 个标签（零额外网页抓取、关闭思考模式确保秒级返回）。
 */
class FavoriteAiSuggestRepository(
    private val chatClient: AiChatClient = AiChatClient(),
    private val contextProvider: suspend (url: String, preferredLang: String) -> String = { _, _ -> "" },
    private val onUsageRecorded: (suspend (model: String, promptTokens: Int, completionTokens: Int) -> Unit)? = null
) {

    constructor(context: Context) : this(
        chatClient = AiChatClient(),
        contextProvider = { url, preferredLang ->
            loadLocalArticleContext(context.applicationContext, url, preferredLang)
        },
        onUsageRecorded = { model, promptTokens, completionTokens ->
            AiUsageStore(context.applicationContext).record(
                model = model,
                promptTokens = promptTokens,
                completionTokens = completionTokens
            )
        }
    )

    /**
     * 读取指定文章的内存缓存建议（用于关闭并再次打开同一归类弹层时免重复扣费）。
     */
    fun getCached(
        url: String,
        lang: String,
        existingGroups: List<String>,
        existingTags: List<String>,
        activeTags: List<String>
    ): FavoriteAiSuggestion? {
        val key = cacheKey(url, lang) ?: return null
        val cached = synchronized(cacheLock) { memoryCache[key] } ?: return null
        return reconcileSuggestionWithVocabulary(cached, existingGroups, existingTags, activeTags)
    }

    /**
     * 为指定收藏文章生成分组与标签建议。
     *
     * @param url 文章 URL
     * @param title 文章标题
     * @param source 可选来源名
     * @param lang 当前界面语言（`"zh"` / `"en"`）
     * @param existingGroups 用户已有分组名列表
     * @param existingTags 用户已有高频标签名列表
     * @param activeTags 该文章当前已绑定的标签
     * @param config 用户 AI 配置
     * @param forceRefresh 是否跳过内存缓存强制重新请求
     */
    suspend fun suggest(
        url: String,
        title: String,
        source: String?,
        lang: String,
        existingGroups: List<String>,
        existingTags: List<String>,
        activeTags: List<String>,
        config: AiConfig,
        forceRefresh: Boolean = false
    ): Result<FavoriteAiSuggestion> {
        if (!config.isReady) return Result.failure(AppException.AiAuth())
        val normLang = normalizeSummaryLang(lang)
        val key = cacheKey(url, normLang)
        if (!forceRefresh && key != null) {
            val cached = synchronized(cacheLock) { memoryCache[key] }
            if (cached != null) {
                val reconciled = reconcileSuggestionWithVocabulary(
                    suggestion = cached,
                    existingGroups = existingGroups,
                    existingTags = existingTags,
                    activeTags = activeTags
                )
                if (!reconciled.isEmpty) return Result.success(reconciled)
            }
        }

        val isEnglish = normLang.startsWith("en")
        val localSnippet = try {
            withContext(Dispatchers.IO) { contextProvider(url, normLang) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            ""
        }

        val systemPrompt = buildFavoriteSuggestSystemPrompt(isEnglish)
        val userPrompt = buildFavoriteSuggestUserPrompt(
            title = title,
            host = hostOf(url),
            source = source,
            contextSnippet = localSnippet,
            existingGroups = existingGroups,
            existingTags = existingTags,
            activeTags = activeTags,
            isEnglish = isEnglish
        )

        val chatResult = chatClient.chat(
            config = config,
            system = systemPrompt,
            user = userPrompt,
            temperature = 0.2,
            longOutput = false,
            thinking = AiChatClient.ThinkingOption.Disabled
        ).getOrElse { e ->
            return Result.failure(e)
        }

        onUsageRecorded?.invoke(config.model, chatResult.promptTokens, chatResult.completionTokens)

        val parsed = parseFavoriteSuggestResponse(
            raw = chatResult.content,
            existingGroups = existingGroups,
            existingTags = existingTags,
            activeTags = activeTags
        ) ?: return Result.failure(AppException.AiService())

        if (key != null) {
            synchronized(cacheLock) {
                memoryCache.remove(key)
                memoryCache[key] = parsed
                while (memoryCache.size > MAX_MEMORY_CACHE) {
                    val oldestKey = memoryCache.entries.firstOrNull()?.key ?: break
                    memoryCache.remove(oldestKey)
                }
            }
        }
        return Result.success(parsed)
    }

    companion object {
        internal const val MAX_CONTEXT_CHARS = 1_500
        internal const val MAX_VOCAB_ITEMS = 30
        internal const val MAX_SUGGESTED_TAGS = 4
        private const val MAX_MEMORY_CACHE = 16

        private val cacheLock = Any()
        private val memoryCache = LinkedHashMap<String, FavoriteAiSuggestion>(MAX_MEMORY_CACHE + 1, 0.75f, true)

        internal fun clearCache() {
            synchronized(cacheLock) { memoryCache.clear() }
        }

        private fun cacheKey(url: String, lang: String): String? {
            val clean = cleanShareUrl(url)
            if (clean.isEmpty()) return null
            return "$clean|${normalizeSummaryLang(lang)}"
        }
    }
}

/**
 * 按优先级从本地加载文章上下文，不发起额外网页请求：
 * 1. 已保存的 AI 总结（信息密度最高、最省 token）；
 * 2. 收藏 / 稍后读离线快照正文节选；
 * 3. 14 天阅读模式磁盘缓存正文节选；
 * 4. 均未命中返回空串（退化为仅用标题 / 域名 / 来源推断）。
 */
private suspend fun loadLocalArticleContext(
    context: Context,
    url: String,
    preferredLang: String
): String {
    val clean = cleanShareUrl(url)
    if (clean.isEmpty()) return ""
    val db = AppDatabase.get(context)

    val summaryText = loadCachedSummarySnippet(db.articleSummaryDao(), clean, preferredLang)
    if (summaryText.isNotEmpty()) return summaryText

    val snapshotText = loadSnapshotSnippet(db.articleSnapshotDao(), clean)
    if (snapshotText.isNotEmpty()) return snapshotText

    val cachedArticle = ReaderArticleCache(context).get(url)
    if (cachedArticle != null && cachedArticle.contentHtml.isNotBlank()) {
        return cleanExcerpt(HtmlUtil.stripHtml(cachedArticle.contentHtml))
    }
    return ""
}

private suspend fun loadCachedSummarySnippet(
    dao: ArticleSummaryDao,
    cleanUrl: String,
    preferredLang: String
): String {
    val primary = normalizeSummaryLang(preferredLang)
    val fallback = if (primary == "zh") "en" else "zh"
    val entity = dao.get(cleanUrl, primary) ?: dao.get(cleanUrl, fallback) ?: return ""
    val summary = entity.toArticleSummary(fromCache = true)
    val text = buildString {
        if (summary.tldr.isNotBlank()) {
            append(summary.tldr)
        }
        if (summary.keyPoints.isNotEmpty()) {
            if (isNotEmpty()) append("\n")
            summary.keyPoints.take(4).forEach { point ->
                append("- ")
                append(point)
                append("\n")
            }
        }
        if (isEmpty() && summary.fallbackText.isNotBlank()) {
            append(summary.fallbackText)
        }
    }
    return cleanExcerpt(text)
}

private suspend fun loadSnapshotSnippet(
    dao: ArticleSnapshotDao,
    cleanUrl: String
): String {
    val entity = dao.getReady(cleanUrl) ?: return ""
    if (entity.contentHtml.isBlank()) return ""
    return cleanExcerpt(HtmlUtil.stripHtml(entity.contentHtml))
}

private fun cleanExcerpt(raw: String): String =
    raw.replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .map { it.trim().replace(Regex("[ \\t]+"), " ") }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .take(FavoriteAiSuggestRepository.MAX_CONTEXT_CHARS)
        .trim()

internal fun buildFavoriteSuggestSystemPrompt(isEnglish: Boolean): String = if (isEnglish) {
    """
    You organize technical bookmarks into one concise group and 2-4 crisp flat tags.
    Output strictly a single valid JSON object with no extra text or Markdown code fences:
    {
      "group": "best matching existing group name, or a concise new group name (1-3 words), or null",
      "tags": ["tag1", "tag2", "tag3"]
    }
    Rules:
    1. Strongly prefer picking an exact name from the user's existing groups. Only suggest a new concise group if none fits or the user has no groups yet. Never return generic placeholders like "Ungrouped", "Other", or "General".
    2. Return 2-4 concise tags without leading "#" (prefer reusing the user's existing tags verbatim; add 1-2 specific new tags only when useful).
    3. Do not repeat any tag already assigned to the article.
    """.trimIndent()
} else {
    """
    你是一位严谨的个人知识整理助手，负责为收藏的技术文章推荐 1 个最合适的分组和 2-4 个精炼扁平标签。
    严格输出一个合法的 JSON 对象，不要包含任何多余说明或 Markdown 代码块围栏：
    {
      "group": "最匹配的已有分组原名，或 2-8 字简洁新分组名，无法归类则为 null",
      "tags": ["tag1", "tag2", "tag3"]
    }
    要求：
    1. 分组强烈优先从「已有分组」中精确选用原名；仅当所有已有分组都明显不贴合或用户尚无分组时，才建议 1 个简洁新分组名。严禁输出「未分组」「其他」「综合」等泛称。
    2. 标签返回 2-4 个，不含前导「#」，短小精准（如 llm、agent、compose、架构、性能优化），优先复用「已有标签」词表中的原名，必要时补充 1-2 个高信息量新标签。
    3. 不要重复推荐「已选标签」。
    """.trimIndent()
}

internal fun buildFavoriteSuggestUserPrompt(
    title: String,
    host: String,
    source: String?,
    contextSnippet: String,
    existingGroups: List<String>,
    existingTags: List<String>,
    activeTags: List<String>,
    isEnglish: Boolean
): String = buildString {
    val cleanTitle = title.trim()
    val cleanHost = host.trim()
    val cleanSource = source?.trim().orEmpty()
    val cleanSnippet = cleanExcerpt(contextSnippet)
    val groups = existingGroups.map { it.trim() }.filter { it.isNotEmpty() }
        .take(FavoriteAiSuggestRepository.MAX_VOCAB_ITEMS)
    val tags = existingTags.map { it.trim() }.filter { it.isNotEmpty() }
        .take(FavoriteAiSuggestRepository.MAX_VOCAB_ITEMS)
    val active = activeTags.map { it.trim() }.filter { it.isNotEmpty() }

    if (isEnglish) {
        if (cleanTitle.isNotEmpty()) appendLine("Title: $cleanTitle")
        if (cleanHost.isNotEmpty()) appendLine("Domain: $cleanHost")
        if (cleanSource.isNotEmpty()) appendLine("Source: $cleanSource")
        if (cleanSnippet.isNotEmpty()) {
            appendLine("\nSummary / excerpt:")
            appendLine(cleanSnippet)
        }
        appendLine()
        appendLine("Existing groups: ${if (groups.isEmpty()) "(none)" else groups.joinToString(", ")}")
        appendLine("Existing tags: ${if (tags.isEmpty()) "(none)" else tags.joinToString(", ")}")
        if (active.isNotEmpty()) {
            appendLine("Already assigned tags: ${active.joinToString(", ")}")
        }
    } else {
        if (cleanTitle.isNotEmpty()) appendLine("标题：$cleanTitle")
        if (cleanHost.isNotEmpty()) appendLine("域名：$cleanHost")
        if (cleanSource.isNotEmpty()) appendLine("来源：$cleanSource")
        if (cleanSnippet.isNotEmpty()) {
            appendLine("\n摘要 / 节选：")
            appendLine(cleanSnippet)
        }
        appendLine()
        appendLine("已有分组：${if (groups.isEmpty()) "（无）" else groups.joinToString("、")}")
        appendLine("已有标签：${if (tags.isEmpty()) "（无）" else tags.joinToString("、")}")
        if (active.isNotEmpty()) {
            appendLine("已选标签：${active.joinToString("、")}")
        }
    }
}.trim()

private val PLACEHOLDER_GROUP_NAMES = setOf(
    "null", "none", "n/a", "ungrouped", "other", "others", "general", "misc",
    "未分组", "其他", "其它", "综合", "默认", "无"
)

/**
 * 解析并规范化 AI 返回的收藏归类建议：
 * - 容错剥离 Markdown 代码围栏与前后杂文；
 * - 忽略大小写对齐已有分组与已有标签的原写法，防止词表分裂；
 * - 剔除泛称占位分组、重复标签与当前文章已选标签；
 * - 两者皆空或非合法 JSON 时返回 null。
 */
internal fun parseFavoriteSuggestResponse(
    raw: String,
    existingGroups: List<String>,
    existingTags: List<String>,
    activeTags: List<String>
): FavoriteAiSuggestion? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val unwrapped = Regex("^```(?:json)?\\s*\\n([\\s\\S]*?)\\n```$", RegexOption.IGNORE_CASE)
        .find(trimmed)?.groupValues?.get(1)?.trim() ?: trimmed
    val start = unwrapped.indexOf('{')
    val end = unwrapped.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val obj = runCatching { JSONObject(unwrapped.substring(start, end + 1)) }.getOrNull() ?: return null

    val rawGroup = if (obj.isNull("group")) "" else obj.optString("group")
    val rawTags = buildList {
        val arr = obj.optJSONArray("tags")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val value = arr.optString(i)
                if (value.isNotBlank()) add(value)
            }
        }
    }

    val normalized = reconcileSuggestionWithVocabulary(
        suggestion = FavoriteAiSuggestion(
            groupName = rawGroup.takeIf { it.isNotBlank() },
            isNewGroup = true,
            tags = rawTags
        ),
        existingGroups = existingGroups,
        existingTags = existingTags,
        activeTags = activeTags
    )
    return normalized.takeIf { !it.isEmpty }
}

/**
 * 将原始/缓存建议与最新用户分组、标签词表及当前已选标签重新对齐：
 * 保证新建分组或增删标签后，待采纳状态始终准确。
 */
internal fun reconcileSuggestionWithVocabulary(
    suggestion: FavoriteAiSuggestion,
    existingGroups: List<String>,
    existingTags: List<String>,
    activeTags: List<String>
): FavoriteAiSuggestion {
    val existingGroupByLower = LinkedHashMap<String, String>()
    existingGroups.forEach { g ->
        val norm = FavoritesRepository.normalizeGroupName(g)
        if (norm.isNotEmpty()) existingGroupByLower.putIfAbsent(norm.lowercase(), norm)
    }

    val existingTagByLower = LinkedHashMap<String, String>()
    existingTags.forEach { t ->
        val norm = FavoritesRepository.normalizeTag(t)
        if (norm.isNotEmpty()) existingTagByLower.putIfAbsent(norm.lowercase(), norm)
    }

    val activeLower = activeTags
        .map { FavoritesRepository.normalizeTag(it).lowercase() }
        .filter { it.isNotEmpty() }
        .toSet()

    val normGroup = suggestion.groupName
        ?.let { FavoritesRepository.normalizeGroupName(it) }
        ?.takeIf { it.isNotEmpty() && it.lowercase() !in PLACEHOLDER_GROUP_NAMES }
    val matchedExistingGroup = normGroup?.let { existingGroupByLower[it.lowercase()] }
    val finalGroup = matchedExistingGroup ?: normGroup
    val isNewGroup = finalGroup != null && matchedExistingGroup == null

    val seenLower = HashSet<String>()
    val finalTags = ArrayList<String>(FavoriteAiSuggestRepository.MAX_SUGGESTED_TAGS)
    for (rawTag in suggestion.tags) {
        val norm = FavoritesRepository.normalizeTag(rawTag)
        if (norm.isEmpty()) continue
        val lower = norm.lowercase()
        if (lower in activeLower || !seenLower.add(lower)) continue
        finalTags.add(existingTagByLower[lower] ?: norm)
        if (finalTags.size >= FavoriteAiSuggestRepository.MAX_SUGGESTED_TAGS) break
    }

    return FavoriteAiSuggestion(
        groupName = finalGroup,
        isNewGroup = isNewGroup,
        tags = finalTags
    )
}
