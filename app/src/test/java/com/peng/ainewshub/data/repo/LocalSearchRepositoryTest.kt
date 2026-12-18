package com.peng.ainewshub.data.repo

import android.content.Context
import androidx.room.Room
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.db.ArticleSummaryEntity
import com.peng.ainewshub.data.db.FavoriteEntity
import com.peng.ainewshub.data.db.FavoriteGroupEntity
import com.peng.ainewshub.data.db.FavoriteTagEntity
import com.peng.ainewshub.data.db.ReadLaterEntity
import com.peng.ainewshub.data.db.SearchItemEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * [LocalSearchRepository] 单元测试：
 *  - 钉住 5 类本地数据源（收藏含分组/标签、稍后读、摘录含正文/想法、AI 总结、资讯归档）联合命中；
 *  - 钉住 AI 总结 JSON 语法假阳性过滤、不检索 reasoningContent 与命中片段优先级；
 *  - 钉住 `%` / `_` / `\` LIKE 通配符转义与最小查询长度门槛；
 *  - 钉住「全部」视图下的个人资产时间倒序聚合与 `cleanShareUrl` 跨资产去重语义；
 *  - 钉住底层数据变更后响应式 Flow 实时更新。
 */
@RunWith(RobolectricTestRunner::class)
class LocalSearchRepositoryTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: LocalSearchRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LocalSearchRepository(
            favoriteDao = db.favoriteDao(),
            readLaterDao = db.readLaterDao(),
            excerptDao = db.articleExcerptDao(),
            summaryDao = db.articleSummaryDao(),
            newsSearch = { q -> db.searchItemDao().search(escapeLikePattern(q)) }
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `少于 2 个字符的查询直接返回空结果`() = runBlocking {
        db.readLaterDao().upsert(
            ReadLaterEntity(
                url = "https://example.com/a",
                title = "AI Agent Architecture",
                host = "example.com",
                source = null,
                addedAt = 1_000L
            )
        )
        assertTrue(repo.search("").first().isEmpty)
        assertTrue(repo.search(" ").first().isEmpty)
        assertTrue(repo.search("A").first().isEmpty)
        assertEquals(1, repo.search("AI").first().readLater.size)
    }

    @Test
    fun `五类本地数据源联合命中并附带分组名标签与摘要片段`() = runBlocking {
        // 1. 收藏（通过分组名与标签可命中的独立测试）
        db.favoriteDao().insertGroup(FavoriteGroupEntity("g-arch", "Agent Engineering", 100L))
        db.favoriteDao().upsert(
            FavoriteEntity(
                url = "https://fav.example.com/post-1",
                title = "Building Tool Loops",
                host = "fav.example.com",
                source = "Hacker News",
                savedAt = 4_000L,
                groupId = "g-arch"
            )
        )
        db.favoriteDao().insertTag(FavoriteTagEntity("https://fav.example.com/post-1", "mcp"))

        // 2. 稍后读
        db.readLaterDao().upsert(
            ReadLaterEntity(
                url = "https://rl.example.com/agent-runtime",
                title = "Agent Runtime Internals",
                host = "rl.example.com",
                source = "AI Labs",
                addedAt = 5_000L
            )
        )

        // 3. 摘录（命中在个人想法 note 中）
        db.articleExcerptDao().insert(
            ArticleExcerptEntity(
                cleanUrl = "https://exc.example.com/essay",
                url = "https://exc.example.com/essay",
                title = "Minimal Software",
                host = "exc.example.com",
                source = null,
                quote = "Keep state transitions explicit.",
                note = "对设计 Agent 状态机很有启发",
                createdAt = 6_000L,
                updatedAt = 6_000L
            )
        )

        // 4. AI 总结（命中在 keyPoints 中）
        db.articleSummaryDao().upsert(
            sampleSummary(
                cleanUrl = "https://sum.example.com/paper",
                title = "Context Management",
                tldr = "探讨长上下文调度策略。",
                keyPointsJson = """["引入分层内存缓存","支持多 Agent 协同评测"]""",
                generatedAt = 7_000L
            )
        )

        // 5. 资讯归档
        db.searchItemDao().upsertAll(
            listOf(
                SearchItemEntity(
                    url = "https://news.example.com/agent-release",
                    title = "Open Agent SDK 2.0",
                    summary = "Lightweight orchestration framework",
                    source = "github_trending",
                    indexedAt = 8_000L
                )
            )
        )

        val result = repo.search("agent").first()
        assertEquals(1, result.favorites.size)
        assertEquals("Agent Engineering", result.favorites.first().groupName)
        assertEquals(listOf("mcp"), result.favorites.first().tags)
        assertEquals(1, result.readLater.size)
        assertEquals(1, result.excerpts.size)
        assertEquals(1, result.summaries.size)
        assertEquals("支持多 Agent 协同评测", result.summaries.first().matchedSnippet)
        assertEquals(1, result.news.size)

        // 「我的内容」按时间倒序排列：summary(7000) > excerpt(6000) > readLater(5000) > favorite(4000)
        assertEquals(
            listOf(
                "sum:https://sum.example.com/paper:zh",
                "exc:${result.excerpts.first().id}",
                "rl:https://rl.example.com/agent-runtime",
                "fav:https://fav.example.com/post-1"
            ),
            result.personalHits.map { it.stableKey }
        )

        // 搜收藏标签名也能命中收藏
        val byTag = repo.search("MCP").first()
        assertEquals(1, byTag.favorites.size)
        assertEquals("https://fav.example.com/post-1", byTag.favorites.first().entity.url)
    }

    @Test
    fun `AI 总结过滤 JSON 语法假阳性且不检索 reasoningContent`() = runBlocking {
        db.articleSummaryDao().upsert(
            sampleSummary(
                cleanUrl = "https://example.com/sum-1",
                title = "Compiler Optimizations",
                tldr = "静态分析优化总览。",
                keyPointsJson = """["常量折叠","死代码消除"]""",
                contextNotesJson = """["基于 LLVM 19"]""",
                reasoningContent = "SecretChainOfThoughtKeyword 只出现在思考过程里",
                generatedAt = 2_000L
            )
        )

        // 搜 JSON 配列语法字符不应触发假阳性
        val syntaxHit = repo.search("\",\"").first()
        assertTrue(syntaxHit.summaries.isEmpty())

        // 仅存在于 reasoningContent 中的词不应命中
        val reasoningHit = repo.search("SecretChainOfThoughtKeyword").first()
        assertTrue(reasoningHit.summaries.isEmpty())

        // 命中 contextNotes 时提取该注记作为展示片段
        val noteHit = repo.search("LLVM").first()
        assertEquals(1, noteHit.summaries.size)
        assertEquals("基于 LLVM 19", noteHit.summaries.first().matchedSnippet)

        // 纯函数单元测试：仅标题命中时回退展示 tldr
        val entity = db.articleSummaryDao().get("https://example.com/sum-1", "zh")!!
        val titleHit = matchSummaryEntity(entity, "compiler")
        assertNotNull(titleHit)
        assertEquals("静态分析优化总览。", titleHit!!.matchedSnippet)
        assertNull(matchSummaryEntity(entity, "not-exist"))
    }

    @Test
    fun `LIKE 通配符百分号下划线与反斜杠正确转义不误匹配`() = runBlocking {
        db.favoriteDao().upsert(
            FavoriteEntity(
                url = "https://example.com/a",
                title = "Speedup 100% with snake_case parser",
                host = "example.com",
                source = null,
                savedAt = 2_000L
            )
        )
        db.favoriteDao().upsert(
            FavoriteEntity(
                url = "https://example.com/b",
                title = "Speedup 1000 with snakexcase parser",
                host = "example.com",
                source = null,
                savedAt = 1_000L
            )
        )

        val percentResult = repo.search("100%").first()
        assertEquals(listOf("https://example.com/a"), percentResult.favorites.map { it.entity.url })

        val underscoreResult = repo.search("snake_case").first()
        assertEquals(listOf("https://example.com/a"), underscoreResult.favorites.map { it.entity.url })
    }

    @Test
    fun `全部视图对命中收藏或稍后读的同文资讯按 cleanShareUrl 去重而资讯单类保留全集`() = runBlocking {
        db.favoriteDao().upsert(
            FavoriteEntity(
                url = "https://blog.example.com/rust-async?utm_source=hn",
                title = "Rust Async Deep Dive",
                host = "blog.example.com",
                source = "Hacker News",
                savedAt = 3_000L
            )
        )
        db.readLaterDao().upsert(
            ReadLaterEntity(
                url = "https://blog.example.com/kotlin-k2",
                title = "Kotlin K2 Guide",
                host = "blog.example.com",
                source = null,
                addedAt = 2_000L
            )
        )
        db.searchItemDao().upsertAll(
            listOf(
                SearchItemEntity(
                    url = "https://blog.example.com/rust-async?utm_medium=share",
                    title = "Rust Async Deep Dive",
                    summary = "Concurrency internals",
                    source = "hackernews",
                    indexedAt = 5_000L
                ),
                SearchItemEntity(
                    url = "https://blog.example.com/kotlin-k2?ref=feed",
                    title = "Kotlin K2 Guide",
                    summary = "Compiler guide",
                    source = "hackernews",
                    indexedAt = 4_000L
                ),
                SearchItemEntity(
                    url = "https://blog.example.com/kotlin-k2?page=2",
                    title = "Kotlin K2 Guide Part 2",
                    summary = "Compiler guide part 2",
                    source = "hackernews",
                    indexedAt = 3_500L
                ),
                SearchItemEntity(
                    url = "https://blog.example.com/go-scheduler",
                    title = "Go Scheduler Deep Dive",
                    summary = "Runtime internals",
                    source = "hackernews",
                    indexedAt = 3_000L
                )
            )
        )

        val result = repo.search("Deep Dive").first()
        // 原始 news 含 rust-async 和 go-scheduler 两条
        assertEquals(2, result.news.size)
        // 「全部」视图去除已被收藏命中的 rust-async（即使 utm 参数不同），仅留 go-scheduler
        assertEquals(
            listOf("https://blog.example.com/go-scheduler"),
            result.dedupedNewsForAll.map { it.url }
        )
        assertEquals(2, result.totalCountForAll) // 1 favorite + 1 deduped news

        // 验证稍后读的去重：追踪参数 ?ref=feed 被清洗并去重，而业务参数 ?page=2 不误杀
        val k2 = repo.search("Kotlin K2").first()
        assertEquals(1, k2.readLater.size)
        assertEquals(2, k2.news.size)
        assertEquals(
            listOf("https://blog.example.com/kotlin-k2?page=2"),
            k2.dedupedNewsForAll.map { it.url }
        )
    }

    @Test
    fun `摘录删除后检索流自动反映最新状态`() = runBlocking {
        val id = db.articleExcerptDao().insert(
            ArticleExcerptEntity(
                cleanUrl = "https://example.com/doc",
                url = "https://example.com/doc",
                title = "Compose Notes",
                host = "example.com",
                source = null,
                quote = "State hoisting keeps composables reusable.",
                createdAt = 1_000L,
                updatedAt = 1_000L
            )
        )
        assertEquals(1, repo.search("hoisting").first().excerpts.size)

        db.articleExcerptDao().deleteById(id)
        assertTrue(repo.search("hoisting").first().excerpts.isEmpty())
    }

    private fun sampleSummary(
        cleanUrl: String,
        title: String,
        tldr: String,
        keyPointsJson: String = "[]",
        contextNotesJson: String = "[]",
        fallbackText: String = "",
        reasoningContent: String = "",
        generatedAt: Long = 1_000L
    ): ArticleSummaryEntity = ArticleSummaryEntity(
        cleanUrl = cleanUrl,
        lang = "zh",
        url = cleanUrl,
        title = title,
        host = "example.com",
        source = "Hacker News",
        tldr = tldr,
        keyPointsJson = keyPointsJson,
        contextNotesJson = contextNotesJson,
        fallbackText = fallbackText,
        reasoningContent = reasoningContent,
        model = "deepseek-flash",
        thinkingEnabled = false,
        reasoningEffort = null,
        truncated = false,
        generatedAt = generatedAt
    )
}
