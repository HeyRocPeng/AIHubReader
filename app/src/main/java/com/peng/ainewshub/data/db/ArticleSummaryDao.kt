package com.peng.ainewshub.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 网页 AI 总结数据访问。
 *
 * 所有列表查询按 [ArticleSummaryEntity.generatedAt] 倒序，最近总结的在最前。
 */
@Dao
interface ArticleSummaryDao {

    /** 分页列表（按生成时间倒序），取前 [limit] 条。 */
    @Query("SELECT * FROM article_summaries ORDER BY generatedAt DESC LIMIT :limit")
    fun observePage(limit: Int): Flow<List<ArticleSummaryEntity>>

    /** 全部总结记录流（按生成时间倒序，供稍后读等列表联动展示「已有 AI 总结」）。 */
    @Query("SELECT * FROM article_summaries ORDER BY generatedAt DESC")
    fun observeAll(): Flow<List<ArticleSummaryEntity>>

    /** 一次性读取全部总结记录（按生成时间倒序，供数据备份导出与导入合并使用）。 */
    @Query("SELECT * FROM article_summaries ORDER BY generatedAt DESC")
    suspend fun getAll(): List<ArticleSummaryEntity>

    /**
     * 本地全局搜索粗筛：匹配标题、TL;DR、要点/背景注记 JSON、回退正文、域名或来源（不搜 reasoningContent）。
     * 调用方须对 JSON 数组解包后做二次纯文本校验，过滤命中 JSON 语法字符的假阳性。
     * [pattern] 由调用方统一转义 `%` / `_` / `\` 并小写后传入（配 `ESCAPE '\'`）。
     */
    @Query(
        """
        SELECT * FROM article_summaries
        WHERE LOWER(title) LIKE :pattern ESCAPE '\'
           OR LOWER(tldr) LIKE :pattern ESCAPE '\'
           OR LOWER(keyPointsJson) LIKE :pattern ESCAPE '\'
           OR LOWER(contextNotesJson) LIKE :pattern ESCAPE '\'
           OR LOWER(fallbackText) LIKE :pattern ESCAPE '\'
           OR LOWER(host) LIKE :pattern ESCAPE '\'
           OR LOWER(COALESCE(source, '')) LIKE :pattern ESCAPE '\'
        ORDER BY generatedAt DESC
        LIMIT :limit
        """
    )
    fun search(pattern: String, limit: Int): Flow<List<ArticleSummaryEntity>>

    /** 按复合主键查单条缓存。 */
    @Query("SELECT * FROM article_summaries WHERE cleanUrl = :cleanUrl AND lang = :lang LIMIT 1")
    suspend fun get(cleanUrl: String, lang: String): ArticleSummaryEntity?

    /** 插入或覆盖（重新生成 / 撤销恢复）。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ArticleSummaryEntity)

    /** 删除单条。 */
    @Query("DELETE FROM article_summaries WHERE cleanUrl = :cleanUrl AND lang = :lang")
    suspend fun delete(cleanUrl: String, lang: String)

    /** 清空全部。 */
    @Query("DELETE FROM article_summaries")
    suspend fun clearAll()

    /** 总数流（hasMore 判断 / 清空按钮显隐）。 */
    @Query("SELECT COUNT(*) FROM article_summaries")
    fun observeCount(): Flow<Int>
}
