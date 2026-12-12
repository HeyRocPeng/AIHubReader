package com.peng.ainewshub.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 文章划词摘录单条 —— 用户精读时主动保存的句段与可选个人想法。
 *
 * 与收藏（`favorites`）解耦，单篇文章允许保存多条摘录，通过 [cleanUrl] 软关联。
 * [prefix] 与 [suffix] 保存选区前后各约 32 字符的上下文锚点（W3C TextQuoteSelector 思路），
 * 用于阅读模式及原网页恢复正文高亮，不依赖脆弱的 XPath。
 *
 * 属于用户主动产生的高价值资产，缓存清理的任何开关都不触碰本表。
 */
@Entity(
    tableName = "article_excerpts",
    indices = [
        Index(value = ["cleanUrl"]),
        Index(value = ["createdAt"])
    ]
)
data class ArticleExcerptEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val cleanUrl: String,
    val url: String,
    val title: String,
    val host: String,
    val source: String?,
    val quote: String,
    val prefix: String = "",
    val suffix: String = "",
    val note: String = "",
    val createdAt: Long,
    val updatedAt: Long
)
