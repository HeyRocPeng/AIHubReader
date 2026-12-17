package com.peng.ainewshub.data.repo

import com.peng.ainewshub.data.AppException
import com.peng.ainewshub.data.net.AiChatClient
import com.peng.ainewshub.data.prefs.AiConfig
import com.peng.ainewshub.data.prefs.AiProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [FavoriteAiSuggestRepository] 与纯函数解析/词表对齐回归。
 */
class FavoriteAiSuggestRepositoryTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        FavoriteAiSuggestRepository.clearCache()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        FavoriteAiSuggestRepository.clearCache()
    }

    private fun config(apiKey: String = "sk-test") = AiConfig(
        provider = AiProvider.DEEPSEEK,
        baseUrl = server.url("/v1").toString(),
        apiKey = apiKey,
        model = "deepseek-flash"
    )

    @Test
    fun `解析标准响应时忽略大小写对齐已有分组与标签并剔除已选标签`() {
        val raw = """
            ```json
            {
              "group": "ai 工程",
              "tags": ["#Agent", "LLM", "compose", "llm", "RAG", "extra-dropped"]
            }
            ```
        """.trimIndent()

        val parsed = parseFavoriteSuggestResponse(
            raw = raw,
            existingGroups = listOf("AI 工程", "Android"),
            existingTags = listOf("agent", "Compose"),
            activeTags = listOf("LLM")
        )

        assertNotNull(parsed)
        assertEquals("AI 工程", parsed!!.groupName)
        assertFalse(parsed.isNewGroup)
        // agent 与 Compose 还原为已有词表写法，LLM 已被过滤，重复 llm 去重，上限 4 个
        assertEquals(listOf("agent", "Compose", "RAG", "extra-dropped"), parsed.tags)
    }

    @Test
    fun `未命中已有分组时标记为新分组并过滤泛称占位词`() {
        val withNewGroup = parseFavoriteSuggestResponse(
            raw = """{"group": "推理优化", "tags": ["vllm", "kv-cache"]}""",
            existingGroups = listOf("Android", "前端"),
            existingTags = emptyList(),
            activeTags = emptyList()
        )
        assertNotNull(withNewGroup)
        assertEquals("推理优化", withNewGroup!!.groupName)
        assertTrue(withNewGroup.isNewGroup)
        assertEquals(listOf("vllm", "kv-cache"), withNewGroup.tags)

        val withPlaceholder = parseFavoriteSuggestResponse(
            raw = """{"group": "未分组", "tags": ["rust"]}""",
            existingGroups = listOf("Android"),
            existingTags = emptyList(),
            activeTags = emptyList()
        )
        assertNotNull(withPlaceholder)
        assertNull(withPlaceholder!!.groupName)
        assertFalse(withPlaceholder.isNewGroup)
        assertEquals(listOf("rust"), withPlaceholder.tags)

        // 分组与标签均为空或非 JSON 返回 null
        assertNull(
            parseFavoriteSuggestResponse(
                raw = """{"group": "Other", "tags": ["LLM"]}""",
                existingGroups = emptyList(),
                existingTags = emptyList(),
                activeTags = listOf("llm")
            )
        )
        assertNull(parseFavoriteSuggestResponse("直接输出纯文本而非 JSON", emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun `提示词组装截断超长正文并限制词表规模`() {
        val longSnippet = "A".repeat(FavoriteAiSuggestRepository.MAX_CONTEXT_CHARS + 500)
        val manyGroups = (1..40).map { "Group$it" }
        val manyTags = (1..40).map { "tag$it" }

        val prompt = buildFavoriteSuggestUserPrompt(
            title = "DeepSeek Architecture",
            host = "arxiv.org",
            source = "HuggingFace Papers",
            contextSnippet = longSnippet,
            existingGroups = manyGroups,
            existingTags = manyTags,
            activeTags = listOf("paper"),
            isEnglish = false
        )

        assertTrue(prompt.contains("标题：DeepSeek Architecture"))
        assertTrue(prompt.contains("域名：arxiv.org"))
        assertTrue(prompt.contains("来源：HuggingFace Papers"))
        assertTrue(prompt.contains("Group30"))
        assertFalse(prompt.contains("Group31"))
        assertTrue(prompt.contains("tag30"))
        assertFalse(prompt.contains("tag31"))
        assertTrue(prompt.contains("已选标签：paper"))
        assertFalse(prompt.contains("A".repeat(FavoriteAiSuggestRepository.MAX_CONTEXT_CHARS + 1)))
    }

    @Test
    fun `端到端请求关闭思考模式、记录用量并命中内存缓存`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{
                    "choices":[{"message":{"content":"{\"group\":\"AI 工程\",\"tags\":[\"agent\",\"eval\"]}"}}],
                    "usage":{"prompt_tokens":120,"completion_tokens":24}
                }"""
            )
        )
        var recordedTokens: Pair<Int, Int>? = null
        val repo = FavoriteAiSuggestRepository(
            chatClient = AiChatClient(),
            contextProvider = { _, _ -> "这篇文章讨论了 Agent 评测基准与工程实践。" },
            onUsageRecorded = { _, prompt, completion -> recordedTokens = prompt to completion }
        )

        val first = repo.suggest(
            url = "https://example.com/agent-eval?utm_source=hn",
            title = "Agent Eval Guide",
            source = "HackerNews",
            lang = "zh",
            existingGroups = listOf("AI 工程"),
            existingTags = listOf("agent"),
            activeTags = emptyList(),
            config = config()
        )

        assertTrue(first.isSuccess)
        val suggestion = first.getOrThrow()
        assertEquals("AI 工程", suggestion.groupName)
        assertFalse(suggestion.isNewGroup)
        assertEquals(listOf("agent", "eval"), suggestion.tags)
        assertEquals(120 to 24, recordedTokens)

        // 验证请求体关闭思考模式，确保低延迟低成本
        val reqBody = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("disabled", reqBody.getJSONObject("thinking").getString("type"))
        assertTrue(reqBody.getJSONArray("messages").getJSONObject(1).getString("content").contains("Agent 评测基准"))

        // 同 URL 再次请求命中内存缓存，不发第二次 HTTP 请求，且实时剔除最新已选标签
        val second = repo.suggest(
            url = "https://example.com/agent-eval",
            title = "Agent Eval Guide",
            source = "HackerNews",
            lang = "zh",
            existingGroups = listOf("AI 工程"),
            existingTags = listOf("agent"),
            activeTags = listOf("agent"),
            config = config()
        )
        assertTrue(second.isSuccess)
        assertEquals(listOf("eval"), second.getOrThrow().tags)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `未配置 API Key 时直接返回鉴权失败且不发网络请求`() = runBlocking {
        val repo = FavoriteAiSuggestRepository(chatClient = AiChatClient())
        val result = repo.suggest(
            url = "https://example.com/post",
            title = "Post",
            source = null,
            lang = "zh",
            existingGroups = emptyList(),
            existingTags = emptyList(),
            activeTags = emptyList(),
            config = config(apiKey = "")
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AppException.AiAuth)
        assertEquals(0, server.requestCount)
    }
}
