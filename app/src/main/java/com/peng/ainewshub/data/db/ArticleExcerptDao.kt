package com.peng.ainewshub.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 文章摘录数据访问。
 *
 * 默认按 [ArticleExcerptEntity.createdAt] 倒序，最近保存的摘录排在最前。
 */
@Dao
interface ArticleExcerptDao {

    /** 分页摘录列表（按创建时间倒序），取前 [limit] 条。 */
    @Query("SELECT * FROM article_excerpts ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observePage(limit: Int): Flow<List<ArticleExcerptEntity>>

    /** 观察指定文章（兼容入口 URL 与重定向后 URL）的全部摘录，按创建时间正序便于正文恢复高亮。 */
    @Query("SELECT * FROM article_excerpts WHERE cleanUrl IN (:cleanUrls) ORDER BY createdAt ASC, id ASC")
    fun observeByCleanUrls(cleanUrls: List<String>): Flow<List<ArticleExcerptEntity>>

    /** 一次性读取指定 cleanUrl 下的全部摘录（用于保存去重）。 */
    @Query("SELECT * FROM article_excerpts WHERE cleanUrl = :cleanUrl ORDER BY createdAt ASC, id ASC")
    suspend fun getByCleanUrl(cleanUrl: String): List<ArticleExcerptEntity>

    /** 按 ID 查询单条摘录。 */
    @Query("SELECT * FROM article_excerpts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ArticleExcerptEntity?

    /** 一次性读取全部摘录（按创建时间倒序，供数据备份导出与导入合并使用）。 */
    @Query("SELECT * FROM article_excerpts ORDER BY createdAt DESC, id DESC")
    suspend fun getAll(): List<ArticleExcerptEntity>

    /**
     * 本地全局搜索：匹配摘录正文、个人想法、文章标题、域名或来源（按创建时间倒序）。
     * [pattern] 由调用方统一转义 `%` / `_` / `\` 并小写后传入（配 `ESCAPE '\'`）。
     */
    @Query(
        """
        SELECT * FROM article_excerpts
        WHERE LOWER(quote) LIKE :pattern ESCAPE '\'
           OR LOWER(note) LIKE :pattern ESCAPE '\'
           OR LOWER(title) LIKE :pattern ESCAPE '\'
           OR LOWER(host) LIKE :pattern ESCAPE '\'
           OR LOWER(COALESCE(source, '')) LIKE :pattern ESCAPE '\'
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """
    )
    fun search(pattern: String, limit: Int): Flow<List<ArticleExcerptEntity>>

    /** 插入单条摘录，返回自增 ID。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ArticleExcerptEntity): Long

    /** 更新单条摘录的想法与更新时间。 */
    @Query("UPDATE article_excerpts SET note = :note, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateNote(id: Long, note: String, updatedAt: Long)

    /** 补全或更新锚点前后文（兼容旧记录或无锚点导入记录）。 */
    @Query("UPDATE article_excerpts SET prefix = :prefix, suffix = :suffix, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateAnchor(id: Long, prefix: String, suffix: String, updatedAt: Long)

    /** 删除单条摘录。 */
    @Query("DELETE FROM article_excerpts WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 清空全部摘录。 */
    @Query("DELETE FROM article_excerpts")
    suspend fun clearAll()

    /** 摘录总数流。 */
    @Query("SELECT COUNT(*) FROM article_excerpts")
    fun observeCount(): Flow<Int>

    /** 读取最新一条摘录（桌面小组件离线兜底展示用）。 */
    @Query("SELECT * FROM article_excerpts ORDER BY createdAt DESC, id DESC LIMIT 1")
    suspend fun getLatest(): ArticleExcerptEntity?
}
