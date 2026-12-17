package com.peng.ainewshub.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [extractClipboardLink]、[isPublicWebHost] 与 [shouldReadClipboardPayload] 契约单测 ——
 * 钉住被动剪贴板链接检测的元数据零提示预检、公网域名过滤、防脏标题清洗与追踪参数归一化语义。
 */
class ClipboardLinkDetectorTest {

    @Test
    fun `元数据预检拦截空剪贴板、非文本、内部复制与未变化时间戳`() {
        val externalFresh = ClipboardMetadata(
            hasPrimaryClip = true,
            isTextLike = true,
            isInternalCopy = false,
            timestamp = 1_700_000_000_000L
        )
        assertTrue(shouldReadClipboardPayload(externalFresh, lastCheckedTimestamp = 0L))
        assertTrue(shouldReadClipboardPayload(externalFresh, lastCheckedTimestamp = 1_699_999_999_999L))
        // 相同时间戳表示剪贴板未变：跳过读取避免 Android 12+ 重复弹系统粘贴提示
        assertFalse(shouldReadClipboardPayload(externalFresh, lastCheckedTimestamp = 1_700_000_000_000L))
        // API < 26 时间戳为 0 时放行，交由后续 URL 去重处理
        assertTrue(shouldReadClipboardPayload(externalFresh.copy(timestamp = 0L), lastCheckedTimestamp = 0L))
        // 本 App 内部写入必须跳过，防止自检自弹窗
        assertFalse(shouldReadClipboardPayload(externalFresh.copy(isInternalCopy = true), lastCheckedTimestamp = 0L))
        // 图片/文件等非文本 MIME 直接跳过
        assertFalse(shouldReadClipboardPayload(externalFresh.copy(isTextLike = false), lastCheckedTimestamp = 0L))
        // 空剪贴板直接跳过
        assertFalse(shouldReadClipboardPayload(externalFresh.copy(hasPrimaryClip = false), lastCheckedTimestamp = 0L))
    }

    @Test
    fun `提取公网链接并剥离追踪参数，保留简洁标题`() {
        val link = extractClipboardLink(
            "Anthropic Engineering Blog https://www.anthropic.com/news/model?utm_source=twitter&id=42"
        )
        assertEquals("https://www.anthropic.com/news/model?id=42", link?.url)
        assertEquals("Anthropic Engineering Blog", link?.title)
    }

    @Test
    fun `过滤本机、私网 IP 与无点号内网主机名`() {
        assertFalse(isPublicWebHost("localhost"))
        assertFalse(isPublicWebHost("api.localhost"))
        assertFalse(isPublicWebHost("nas.local"))
        assertFalse(isPublicWebHost("intranet"))
        assertFalse(isPublicWebHost("127.0.0.1"))
        assertFalse(isPublicWebHost("10.0.0.5"))
        assertFalse(isPublicWebHost("192.168.1.10"))
        assertFalse(isPublicWebHost("172.16.0.1"))
        assertFalse(isPublicWebHost("172.31.255.255"))
        assertFalse(isPublicWebHost("169.254.1.1"))
        assertFalse(isPublicWebHost("[::1]"))
        assertFalse(isPublicWebHost("[fe80::1]"))

        assertTrue(isPublicWebHost("example.com"))
        assertTrue(isPublicWebHost("172.32.0.1"))
        assertTrue(isPublicWebHost("8.8.8.8"))

        assertNull(extractClipboardLink("http://localhost:8080/api/health"))
        assertNull(extractClipboardLink("http://192.168.1.1/admin"))
        assertNull(extractClipboardLink("http://intranet/wiki"))
    }

    @Test
    fun `超长文本与多行日志直接忽略，避免误报`() {
        val tooLong = "https://example.com/a " + "x".repeat(MAX_CLIPBOARD_TEXT_LENGTH)
        assertNull(extractClipboardLink(tooLong))

        val tooManyLines = (1..6).joinToString("\n") { "line $it" } + "\nhttps://example.com/a"
        assertNull(extractClipboardLink(tooManyLines))
    }

    @Test
    fun `代码命令或三行混排文案清空标题，防止脏文案阻断后台抓标题`() {
        val curlCmd = extractClipboardLink("curl -H 'Accept: application/json' https://example.com/post")
        assertEquals("https://example.com/post", curlCmd?.url)
        assertEquals("", curlCmd?.title)

        val threeLines = extractClipboardLink("第一行讨论\n第二行补充\nhttps://example.com/post")
        assertEquals("https://example.com/post", threeLines?.url)
        assertEquals("", threeLines?.title)

        val multiUrl = extractClipboardLink("对比 https://first.example.com/a 和 https://second.example.com/b")
        assertEquals("https://first.example.com/a", multiUrl?.url)
        assertEquals("", multiUrl?.title)
    }
}
