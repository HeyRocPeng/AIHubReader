package com.peng.ainewshub.data.repo

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [SnapshotImageStore] 单元测试：
 *  - HTML 图片提取、相对路径解析、HTML 实体解码与去重；
 *  - 冗余 `srcset` 与 `<picture><source>` 清理；
 *  - 图片魔数嗅探（拒绝 HTML/JSON 假响应）；
 *  - MockWebServer 下载落盘、403 无 Referer 重试、本地查询与孤儿目录清理。
 */
class SnapshotImageStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var store: SnapshotImageStore

    private val samplePng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = SnapshotImageStore(
            permanentDir = tempFolder.newFolder("snapshot_images"),
            tempDir = tempFolder.newFolder("reader_cache_images"),
            httpClient = OkHttpClient(),
            enableCompression = false
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `extractImageUrls 正确解析绝对路径、相对路径、实体解码并去重`() {
        val html = """
            <article>
              <img src="https://cdn.example.com/a.png?token=1&amp;fmt=webp" />
              <img src='/assets/b.jpg' />
              <img src="https://cdn.example.com/a.png?token=1&amp;fmt=webp" />
              <img src="data:image/png;base64,AAAA" />
              <img src="javascript:void(0)" />
            </article>
        """.trimIndent()
        val urls = SnapshotImageStore.extractImageUrls(html, "https://blog.example.com/posts/1")
        assertEquals(
            listOf(
                "https://cdn.example.com/a.png?token=1&fmt=webp",
                "https://blog.example.com/assets/b.jpg"
            ),
            urls
        )
    }

    @Test
    fun `stripRedundantSrcset 剥离已具主 src 图片的 srcset 与 source 节点`() {
        val html = """
            <picture>
              <source srcset="https://cdn.example.com/small.webp 400w" type="image/webp">
              <img src="https://cdn.example.com/main.jpg" srcset="https://cdn.example.com/2x.jpg 2x" alt="demo">
            </picture>
        """.trimIndent()
        val cleaned = SnapshotImageStore.stripRedundantSrcset(html)
        assertFalse(cleaned.contains("<source"))
        assertFalse(cleaned.contains("srcset="))
        assertTrue(cleaned.contains("""src="https://cdn.example.com/main.jpg""""))
    }

    @Test
    fun `detectImageExtension 按魔数准确识别图片并拒绝 HTML 错误页`() {
        assertEquals("png", SnapshotImageStore.detectImageExtension(samplePng, null, "https://a/img"))
        assertEquals(
            "jpg",
            SnapshotImageStore.detectImageExtension(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()), null, "https://a/x")
        )
        assertEquals(
            "svg",
            SnapshotImageStore.detectImageExtension("<svg viewBox='0 0 10 10'></svg>".toByteArray(), "text/plain", "https://a/x")
        )
        assertNull(
            SnapshotImageStore.detectImageExtension("<!DOCTYPE html><html>403</html>".toByteArray(), "image/jpeg", "https://a/x.jpg")
        )
    }

    @Test
    fun `抓取图片支持 403 无 Referer 重试、本地检索命中及孤儿清理`() = runBlocking {
        val articleUrl = "https://news.example.com/article?utm_source=hn"
        val img1Url = server.url("/img/ok.png").toString()
        val img2Url = server.url("/img/no-ref.png").toString()
        val badUrl = server.url("/img/html-error.png").toString()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/img/ok.png" -> MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(samplePng))
                "/img/no-ref.png" -> {
                    if (request.getHeader("Referer") != null) {
                        MockResponse().setResponseCode(403)
                    } else {
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "image/png")
                            .setBody(Buffer().write(samplePng))
                    }
                }
                "/img/html-error.png" -> MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/html")
                    .setBody("<html>not an image</html>")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val html = """<p><img src="$img1Url"><img src="$img2Url"><img src="$badUrl"></p>"""
        val count = store.fetchArticleImages(articleUrl, html, permanent = true)
        assertEquals(2, count)
        assertTrue(store.hasPermanentImages("https://news.example.com/article"))

        val hit1 = store.findImageFile(listOf("https://news.example.com/article"), img1Url)
        assertNotNull(hit1)
        assertEquals("image/png", hit1!!.mimeType)
        assertArrayEquals(samplePng, hit1.file.readBytes())

        val hit2 = store.findImageFile(listOf(articleUrl), img2Url)
        assertNotNull(hit2)
        assertNull(store.findImageFile(listOf(articleUrl), badUrl))

        val stats = store.permanentStats()
        assertEquals(1, stats.articleCount)
        assertEquals(2, stats.imageCount)

        // 孤儿清理：保留列表为空时自动删除文章图片目录
        assertEquals(1, store.prunePermanentOrphans(emptySet()))
        assertFalse(store.hasPermanentImages(articleUrl))
        assertNull(store.findImageFile(listOf(articleUrl), img1Url))
    }
}
