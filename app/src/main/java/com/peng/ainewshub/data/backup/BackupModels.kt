package com.peng.ainewshub.data.backup

/** 导出产物格式：JSON 供备份与增量恢复，Markdown 供外部笔记库阅读归档。 */
enum class BackupFormat {
    JSON,
    MARKDOWN
}

/** 导出内容勾选集合。 */
data class BackupSelection(
    val includeReadLater: Boolean = true,
    val includeFavorites: Boolean = true,
    val includeExcerpts: Boolean = true,
    val includeAiSummaries: Boolean = true
) {
    val hasAny: Boolean
        get() = includeReadLater || includeFavorites || includeExcerpts || includeAiSummaries
}

/** 当前设备上四类核心资产的实时条数。 */
data class BackupAssetCounts(
    val readLater: Int = 0,
    val favorites: Int = 0,
    val excerpts: Int = 0,
    val aiSummaries: Int = 0
) {
    val total: Int
        get() = readLater + favorites + excerpts + aiSummaries
}

/** 稍后读备份条目。 */
data class BackupReadLaterItem(
    val url: String,
    val title: String,
    val host: String,
    val source: String?,
    val addedAt: Long
)

/** 收藏自定义分组备份条目。 */
data class BackupFavoriteGroup(
    val id: String,
    val name: String,
    val createdAt: Long
)

/** 收藏备份条目（内联扁平标签列表，避免跨表悬空引用）。 */
data class BackupFavoriteItem(
    val url: String,
    val title: String,
    val host: String,
    val source: String?,
    val savedAt: Long,
    val groupId: String?,
    val tags: List<String> = emptyList()
)

/** AI 总结备份条目（结构化要点与洞察直接存为强类型列表）。 */
data class BackupAiSummaryItem(
    val cleanUrl: String,
    val lang: String,
    val url: String,
    val title: String,
    val host: String,
    val source: String?,
    val tldr: String,
    val keyPoints: List<String> = emptyList(),
    val contextNotes: List<String> = emptyList(),
    val fallbackText: String = "",
    val reasoningContent: String = "",
    val model: String = "",
    val thinkingEnabled: Boolean = false,
    val reasoningEffort: String? = null,
    val truncated: Boolean = false,
    val generatedAt: Long = 0L
)

/** 文章摘录备份条目（含上下文锚点与可选想法）。 */
data class BackupExcerptItem(
    val cleanUrl: String,
    val url: String,
    val title: String,
    val host: String,
    val source: String? = null,
    val quote: String,
    val prefix: String = "",
    val suffix: String = "",
    val note: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 完整备份文档载荷（版本化，供本地导出/恢复及后续云存储同步共用）。 */
data class BackupDocument(
    val app: String = APP_ID,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val appVersion: String = "",
    val exportedAt: Long,
    val readLater: List<BackupReadLaterItem> = emptyList(),
    val favoriteGroups: List<BackupFavoriteGroup> = emptyList(),
    val favorites: List<BackupFavoriteItem> = emptyList(),
    val excerpts: List<BackupExcerptItem> = emptyList(),
    val aiSummaries: List<BackupAiSummaryItem> = emptyList()
) {
    val totalItems: Int
        get() = readLater.size + favorites.size + excerpts.size + aiSummaries.size

    companion object {
        /** 固定使用正式包名作为应用标识，保证 debug 与 release 包之间备份无缝互通。 */
        const val APP_ID = "com.peng.ainewshub"
        const val CURRENT_SCHEMA_VERSION = 2
    }
}

/** 导入合并统计结果。 */
data class BackupImportSummary(
    val readLaterAdded: Int = 0,
    val readLaterUpdated: Int = 0,
    val readLaterSkipped: Int = 0,
    val favoritesAdded: Int = 0,
    val favoritesMerged: Int = 0,
    val favoritesSkipped: Int = 0,
    val groupsAdded: Int = 0,
    val excerptsAdded: Int = 0,
    val excerptsMerged: Int = 0,
    val excerptsSkipped: Int = 0,
    val aiSummariesAdded: Int = 0,
    val aiSummariesUpdated: Int = 0,
    val aiSummariesSkipped: Int = 0
) {
    val totalAdded: Int
        get() = readLaterAdded + favoritesAdded + groupsAdded + excerptsAdded + aiSummariesAdded

    val totalUpdated: Int
        get() = readLaterUpdated + favoritesMerged + excerptsMerged + aiSummariesUpdated

    val totalSkipped: Int
        get() = readLaterSkipped + favoritesSkipped + excerptsSkipped + aiSummariesSkipped
}

/** 备份解析与校验异常（区分体积超限、格式非法与版本过高，便于 UI 给出明确提示）。 */
sealed class BackupException(message: String) : Exception(message) {
    class FileTooLarge(val maxBytes: Int) : BackupException("Backup file exceeds $maxBytes bytes")
    class InvalidFormat(detail: String) : BackupException(detail)
    class UnsupportedSchemaVersion(val version: Int) :
        BackupException("Unsupported backup schema version: $version")
}
