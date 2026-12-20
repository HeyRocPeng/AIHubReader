package com.peng.ainewshub.data.repo

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.ui.webview.encodeHighlightsPayload
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * [ArticleExcerptRepository] 与 `MIGRATION_8_9` 单元测试：
 *  - 钉住保存摘录、追踪参数清洗、同文同句空白归一化去重与锚点补全；
 *  - 钉住想法编辑、按文章 URL（含 utm 变体）观察、删除与撤销恢复；
 *  - 钉住正文高亮 payload JSON 编码与 v8 → v9 建表迁移无报错。
 */
@RunWith(RobolectricTestRunner::class)
class ArticleExcerptRepositoryTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: ArticleExcerptRepository
    private var fakeNow = 1_800_000_000_000L

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = ArticleExcerptRepository(db.articleExcerptDao(), clock = { fakeNow })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `保存摘录支持追踪参数清洗与同文同句去重并自动补全锚点`() = runBlocking {
        val first = repo.save(
            url = "https://example.com/post?utm_source=hn&id=1",
            title = "Deep Dive",
            source = "Hacker News",
            quote = "  Simplicity   is prerequisite\n\n\nfor reliability.  "
        )
        assertNotNull(first)
        assertTrue(first!!.created)
        assertEquals("https://example.com/post?id=1", first.entity.cleanUrl)
        assertEquals("example.com", first.entity.host)
        assertEquals("Simplicity   is prerequisite\n\nfor reliability.", first.entity.quote)

        // 相同 cleanUrl + 空白归一化等价的摘录不重复插行，但补全前后文锚点
        fakeNow += 5_000L
        val duplicate = repo.save(
            url = "https://example.com/post?id=1&utm_medium=share",
            title = "Deep Dive",
            source = "Hacker News",
            quote = "Simplicity is prerequisite for reliability.",
            prefix = "Dijkstra once wrote: ",
            suffix = " Keep systems small."
        )
        assertNotNull(duplicate)
        assertFalse(duplicate!!.created)
        assertEquals(first.entity.id, duplicate.entity.id)
        assertEquals("Dijkstra once wrote:", duplicate.entity.prefix)
        assertEquals("Keep systems small.", duplicate.entity.suffix)
        assertEquals(1, repo.observeCount().first())
    }

    @Test
    fun `空链接或空白摘录直接忽略返回 null`() = runBlocking {
        assertNull(repo.save(url = "   ", title = "t", source = null, quote = "valid"))
        assertNull(repo.save(url = "https://example.com/a", title = "t", source = null, quote = " \n\t "))
        assertEquals(0, repo.observeCount().first())
    }

    @Test
    fun `编辑想法与删除撤销恢复均正确持久化并可按 URL 观察`() = runBlocking {
        val saved = repo.save(
            url = "https://example.com/article?utm_source=x",
            title = "Article",
            source = null,
            quote = "Measure before optimizing.",
            prefix = "Rule 1: ",
            suffix = " Always profile."
        )!!

        fakeNow += 1_000L
        repo.updateNote(saved.entity.id, "  真机 profile 优先于猜测  ")

        val forPage = repo.observeForUrls(listOf("https://example.com/article")).first()
        assertEquals(1, forPage.size)
        assertEquals("真机 profile 优先于猜测", forPage[0].note)

        val payload = JSONArray(encodeHighlightsPayload(forPage))
        assertEquals(1, payload.length())
        assertEquals(saved.entity.id, payload.getJSONObject(0).getLong("id"))
        assertEquals("Measure before optimizing.", payload.getJSONObject(0).getString("quote"))

        val snapshot = forPage[0]
        repo.delete(snapshot.id)
        assertEquals(0, repo.observeCount().first())

        repo.restore(snapshot)
        assertEquals(1, repo.observeCount().first())
        assertEquals("真机 profile 优先于猜测", repo.getAll()[0].note)
    }

    @Test
    fun `MIGRATION_8_9 可在既有库上无损创建 article_excerpts 表与索引`() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // 模拟 v8 空库结构，仅验证 MIGRATION_8_9 建表与写入
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val rawDb = helper.writableDatabase
            AppDatabase.MIGRATION_8_9.migrate(rawDb)
            rawDb.execSQL(
                "INSERT INTO `article_excerpts` (`cleanUrl`,`url`,`title`,`host`,`source`,`quote`,`prefix`,`suffix`,`note`,`createdAt`,`updatedAt`) " +
                    "VALUES ('https://e.com/1','https://e.com/1','T','e.com',NULL,'Q','P','S','N',100,100)"
            )
            rawDb.query("SELECT COUNT(*) FROM `article_excerpts`").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `search 跨页检索全部摘录并转义 LIKE 通配符`() = runBlocking {
        repo.save(
            url = "https://example.com/a",
            title = "Alpha",
            source = "HN",
            quote = "DeepSeek 100% speed boost",
            note = "interesting"
        )
        repo.save(
            url = "https://example.com/b",
            title = "Beta",
            source = "HN",
            quote = "Compose layout tips",
            note = "bookmark"
        )

        val percentHits = repo.search("100%", limit = 10).first()
        assertEquals(1, percentHits.size)
        assertEquals("Alpha", percentHits.first().title)

        val noteHits = repo.search("bookmark", limit = 10).first()
        assertEquals(1, noteHits.size)
        assertEquals("Beta", noteHits.first().title)
    }
}
