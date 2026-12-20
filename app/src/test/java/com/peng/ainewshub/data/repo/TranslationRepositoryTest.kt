package com.peng.ainewshub.data.repo

import com.peng.ainewshub.data.prefs.AiConfig
import com.peng.ainewshub.data.prefs.AiProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TranslationRepositoryTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `批量 deferPersist 翻译调用 flush 后应写入磁盘并在新实例命中缓存`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cacheFile = File(context.cacheDir, TRANSLATION_CACHE_FILE)
        cacheFile.delete()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [{"message": {"content": "你好，世界"}}],
                      "usage": {"prompt_tokens": 5, "completion_tokens": 4}
                    }
                    """.trimIndent()
                )
        )
        val config = AiConfig(
            provider = AiProvider.DEEPSEEK,
            baseUrl = server.url("/v1").toString(),
            model = "deepseek-flash",
            apiKey = "test-key"
        )

        val repo1 = TranslationRepository(context)
        val first = repo1.translate("Hello world from reader mode", config, deferPersist = true)
        assertEquals("你好，世界", first.getOrThrow())
        repo1.flush()

        assertTrue("Expected translation cache file to be persisted", cacheFile.exists())
        assertEquals(1, server.requestCount)

        // 新建实例从磁盘加载缓存，不应再发网络请求
        val repo2 = TranslationRepository(context)
        val second = repo2.translate("Hello world from reader mode", config, deferPersist = true)
        assertEquals("你好，世界", second.getOrThrow())
        assertEquals(1, server.requestCount)
    }
}
