package com.peng.ainewshub.data.repo

import android.content.Context
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.db.ArticleExcerptDao
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.db.ArticleSummaryDao
import com.peng.ainewshub.data.db.ArticleSummaryEntity
import com.peng.ainewshub.data.db.FavoriteDao
import com.peng.ainewshub.data.db.FavoriteEntity
import com.peng.ainewshub.data.db.ReadLaterDao
import com.peng.ainewshub.data.db.ReadLaterEntity
import com.peng.ainewshub.data.db.SearchItemEntity
import com.peng.ainewshub.ui.webview.cleanShareUrl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** 收藏命中条目（附带所属分组名与标签列表，供搜索卡片展示与高亮）。 */
data class FavoriteSearchHit(
    val entity: FavoriteEntity,
    val groupName: String?,
    val tags: List<String>
)

/** AI 摘要命中条目（附带二次纯文本校验后摘取的展示片段）。 */
data class SummarySearchHit(
    val entity: ArticleSummaryEntity,
    val matchedSnippet: String
)

/** 个人资产聚合命中项（在「全部」视图的「我的内容」段中按时间倒序混排）。 */
sealed interface PersonalSearchHit {
    val sortTime: Long
    val stableKey: String

    data class Favorite(val hit: FavoriteSearchHit) : PersonalSearchHit {
        override val sortTime: Long get() = hit.entity.savedAt
        override val stableKey: String get() = "fav:${hit.entity.url}"
    }

    data class ReadLater(val entity: ReadLaterEntity) : PersonalSearchHit {
        override val sortTime: Long get() = entity.addedAt
        override val stableKey: String get() = "rl:${entity.url}"
    }

    data class Excerpt(val entity: ArticleExcerptEntity) : PersonalSearchHit {
        override val sortTime: Long get() = entity.createdAt
        override val stableKey: String get() = "exc:${entity.id}"
    }

    data class Summary(val hit: SummarySearchHit) : PersonalSearchHit {
        override val sortTime: Long get() = hit.entity.generatedAt
        override val stableKey: String get() = "sum:${hit.entity.cleanUrl}:${hit.entity.lang}"
    }
}

/** 本地统一检索聚合结果（涵盖 4 类个人资产与 8 源资讯归档）。 */
data class LocalSearchResults(
    val favorites: List<FavoriteSearchHit> = emptyList(),
    val readLater: List<ReadLaterEntity> = emptyList(),
    val excerpts: List<ArticleExcerptEntity> = emptyList(),
    val summaries: List<SummarySearchHit> = emptyList(),
    val news: List<SearchItemEntity> = emptyList()
) {
    /** 「我的内容」聚合列表：4 类个人资产按各自时间倒序混排。 */
    val personalHits: List<PersonalSearchHit> by lazy {
        buildList(favorites.size + readLater.size + excerpts.size + summaries.size) {
            favorites.forEach { add(PersonalSearchHit.Favorite(it)) }
            readLater.forEach { add(PersonalSearchHit.ReadLater(it)) }
            excerpts.forEach { add(PersonalSearchHit.Excerpt(it)) }
            summaries.forEach { add(PersonalSearchHit.Summary(it)) }
        }.sortedWith(
            compareByDescending<PersonalSearchHit> { it.sortTime }
                .thenBy { it.stableKey }
        )
    }

    /**
     * 「全部」视图下的资讯归档列表：过滤掉已命中上方「收藏」或「稍后读」的同文条目
     * （按 [cleanShareUrl] 归一化比对），避免同一篇文章在屏上重复出现两张标题卡；
     * 切换到「资讯」单类筛选时仍使用完整 [news]。
     */
    val dedupedNewsForAll: List<SearchItemEntity> by lazy {
        deduplicateNewsAgainstOwned(news, favorites, readLater)
    }

    val totalCountForAll: Int
        get() = personalHits.size + dedupedNewsForAll.size

    val isEmpty: Boolean
        get() = favorites.isEmpty() &&
            readLater.isEmpty() &&
            excerpts.isEmpty() &&
            summaries.isEmpty() &&
            news.isEmpty()
}

/** 本地搜索筛选范围（单层胶囊切换）。 */
enum class LocalSearchScope {
    ALL,
    FAVORITES,
    READ_LATER,
    EXCERPTS,
    SUMMARIES,
    NEWS
}

/** 拼装 SQL LIKE 通配模式并转义 `%` / `_` / `\`（配合 SQL `ESCAPE '\'`）。 */
internal fun escapeLikePattern(raw: String): String {
    val normalized = raw.trim().lowercase()
    val escaped = normalized
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")
    return "%$escaped%"
}

/**
 * 对 SQL 粗筛命中的 [ArticleSummaryEntity] 解包 JSON 数组做二次纯文本校验，并按优先级提取展示片段：
 * 1) 过滤仅因命中 JSON 语法字符（如 `["` / `","`）产生的假阳性；
 * 2) 不检索 `reasoningContent`；
 * 3) 片段优先级：`tldr`（若命中）→ 命中的 `keyPoints` → 命中的 `contextNotes` →
 *    `fallbackText`（若命中）→ 仅标题/域名命中时回退展示 `tldr` / 首条要点 / `fallbackText`。
 */
internal fun matchSummaryEntity(
    entity: ArticleSummaryEntity,
    queryLower: String
): SummarySearchHit? {
    if (queryLower.isEmpty()) return null
    val summary = entity.toArticleSummary(fromCache = true)
    val titleHit = entity.title.lowercase().contains(queryLower)
    val hostHit = entity.host.lowercase().contains(queryLower)
    val sourceHit = entity.source?.lowercase()?.contains(queryLower) == true
    val tldrHit = summary.tldr.lowercase().contains(queryLower)
    val matchedKeyPoint = summary.keyPoints.firstOrNull { it.lowercase().contains(queryLower) }
    val matchedContextNote = summary.contextNotes.firstOrNull { it.lowercase().contains(queryLower) }
    val fallbackHit = summary.fallbackText.lowercase().contains(queryLower)

    val anyHit = titleHit || hostHit || sourceHit || tldrHit ||
        matchedKeyPoint != null || matchedContextNote != null || fallbackHit
    if (!anyHit) return null

    val snippet = when {
        tldrHit -> summary.tldr
        matchedKeyPoint != null -> matchedKeyPoint
        matchedContextNote != null -> matchedContextNote
        fallbackHit -> summary.fallbackText
        else -> summary.tldr
            .ifBlank { summary.keyPoints.firstOrNull().orEmpty() }
            .ifBlank { summary.fallbackText }
    }
    return SummarySearchHit(entity = entity, matchedSnippet = snippet)
}

/**
 * 去除「全部」视图中与已命中收藏 / 稍后读同 URL（清洗追踪参数后等价）的资讯归档条目。
 */
internal fun deduplicateNewsAgainstOwned(
    news: List<SearchItemEntity>,
    favorites: List<FavoriteSearchHit>,
    readLater: List<ReadLaterEntity>
): List<SearchItemEntity> {
    if (news.isEmpty() || (favorites.isEmpty() && readLater.isEmpty())) return news
    val ownedCleanUrls = HashSet<String>(favorites.size + readLater.size)
    favorites.forEach { hit ->
        val clean = cleanShareUrl(hit.entity.url)
        if (clean.isNotEmpty()) ownedCleanUrls += clean
    }
    readLater.forEach { entity ->
        val clean = cleanShareUrl(entity.url)
        if (clean.isNotEmpty()) ownedCleanUrls += clean
    }
    if (ownedCleanUrls.isEmpty()) return news
    return news.filter { item ->
        val clean = cleanShareUrl(item.url)
        clean.isEmpty() || clean !in ownedCleanUrls
    }
}

/**
 * 本地统一搜索仓库 —— 聚合 4 类个人资产（收藏 / 稍后读 / 摘录 / AI 摘要）与
 * 8 源资讯归档（[SearchIndexRepository]），全部经 Room [Flow] 响应式输出。
 */
class LocalSearchRepository(
    private val favoriteDao: FavoriteDao,
    private val readLaterDao: ReadLaterDao,
    private val excerptDao: ArticleExcerptDao,
    private val summaryDao: ArticleSummaryDao,
    private val newsSearch: (String) -> Flow<List<SearchItemEntity>> = SearchIndexRepository::search
) {
    constructor(context: Context) : this(AppDatabase.get(context))

    private constructor(db: AppDatabase) : this(
        favoriteDao = db.favoriteDao(),
        readLaterDao = db.readLaterDao(),
        excerptDao = db.articleExcerptDao(),
        summaryDao = db.articleSummaryDao()
    )

    /**
     * 统一本地检索：少于 [MIN_QUERY_LENGTH] 字符直接返回空结果流；
     * 任一底层表增删改（如在搜索页弹层编辑/删除摘录）自动重新发射最新结果。
     */
    fun search(query: String): Flow<LocalSearchResults> {
        val trimmed = query.trim()
        if (trimmed.length < MIN_QUERY_LENGTH) return flowOf(LocalSearchResults())

        val queryLower = trimmed.lowercase()
        val pattern = escapeLikePattern(trimmed)

        val favoritesFlow = combine(
            favoriteDao.search(pattern, ASSET_RESULT_LIMIT),
            favoriteDao.observeGroupsWithCount(),
            favoriteDao.observeAllTagEntries()
        ) { matched, groups, tagEntries ->
            if (matched.isEmpty()) return@combine emptyList()
            val groupNameById = groups.associate { it.id to it.name }
            val tagsByUrl = tagEntries.groupBy({ it.favoriteUrl }, { it.tag })
            matched.map { fav ->
                FavoriteSearchHit(
                    entity = fav,
                    groupName = fav.groupId?.let { groupNameById[it] },
                    tags = tagsByUrl[fav.url].orEmpty()
                )
            }
        }

        val readLaterFlow = readLaterDao.search(pattern, ASSET_RESULT_LIMIT)
        val excerptsFlow = excerptDao.search(pattern, ASSET_RESULT_LIMIT)
        val summariesFlow = summaryDao.search(pattern, SUMMARY_RAW_LIMIT).map { rows ->
            rows.mapNotNull { matchSummaryEntity(it, queryLower) }
                .take(ASSET_RESULT_LIMIT)
        }
        val newsFlow = newsSearch(trimmed)

        return combine(
            favoritesFlow,
            readLaterFlow,
            excerptsFlow,
            summariesFlow,
            newsFlow
        ) { favorites, readLater, excerpts, summaries, news ->
            LocalSearchResults(
                favorites = favorites,
                readLater = readLater,
                excerpts = excerpts,
                summaries = summaries,
                news = news
            )
        }
    }

    companion object {
        /** 最小触发搜索长度（统一全库，防止单字击穿导致列表抖动）。 */
        const val MIN_QUERY_LENGTH = 2

        /** 每类个人资产单次检索返回上限。 */
        private const val ASSET_RESULT_LIMIT = 50

        /** AI 摘要 SQL 粗筛上限（略大于展示上限，为 JSON 假阳性二次过滤留余量）。 */
        private const val SUMMARY_RAW_LIMIT = 80
    }
}
