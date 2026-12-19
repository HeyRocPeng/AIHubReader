package com.peng.ainewshub.ui.overview

import org.junit.Assert.assertEquals
import org.junit.Test

class OverviewDigestSplitTest {

    @Test
    fun `respects explicit newlines without further splitting sentences`() {
        val text = "第一段第一句。第一段第二句。\n\n  第二段内容。\r\n第三段内容。"
        assertEquals(
            listOf("第一段第一句。第一段第二句。", "第二段内容。", "第三段内容。"),
            splitDigestParagraphs(text)
        )
    }

    @Test
    fun `splits multi sentence digest into one paragraph per sentence`() {
        val text = "第一句交代主线。第二句补充开源动态！第三句收尾？"
        assertEquals(
            listOf("第一句交代主线。", "第二句补充开源动态！", "第三句收尾？"),
            splitDigestParagraphs(text)
        )
    }

    @Test
    fun `does not split on ascii dots in versions decimals or extensions`() {
        val text = "GPT-6.3 在榜单升至第 2，前代 6.2 仅列第 13，可返回 .pptx 文件。算力估算约 12.6 万块。"
        assertEquals(
            listOf(
                "GPT-6.3 在榜单升至第 2，前代 6.2 仅列第 13，可返回 .pptx 文件。",
                "算力估算约 12.6 万块。"
            ),
            splitDigestParagraphs(text)
        )
    }

    @Test
    fun `ignores terminators inside quotes or parens and attaches trailing closing quotes`() {
        val text = "官方称“模型已就绪。”（详见报告！）但未给时间表。另一条主线「真的变天了吗？」已成焦点。后续跟进。"
        assertEquals(
            listOf(
                "官方称“模型已就绪。”（详见报告！）但未给时间表。",
                "另一条主线「真的变天了吗？」已成焦点。",
                "后续跟进。"
            ),
            splitDigestParagraphs(text)
        )
    }

    @Test
    fun `handles single sentence no terminator and blank input`() {
        assertEquals(emptyList<String>(), splitDigestParagraphs("   \n  "))
        assertEquals(listOf("只有一句话。"), splitDigestParagraphs("只有一句话。"))
        assertEquals(listOf("没有句号的一段话"), splitDigestParagraphs("没有句号的一段话"))
    }

    @Test
    fun `collapsed preview appends second paragraph only when lead is short`() {
        val shortLead = listOf(
            "编码 agent 的工程约束正从「生成更多」转向「少写、少占」。",
            "ponytail 在生成前压住改动范围。"
        )
        assertEquals(
            "编码 agent 的工程约束正从「生成更多」转向「少写、少占」。ponytail 在生成前压住改动范围。",
            collapsedDigestPreview(shortLead)
        )

        val normalLead = listOf(
            "今天最重的一条是 OpenAI 发布 GPT-Live-1.2，ChatGPT 与 API 同步上线全双工视频，实时交互从单向识别转为双向对话。",
            "模型侧同日还有 Google 的 Gemini Helium 全球推送。"
        )
        assertEquals(normalLead[0], collapsedDigestPreview(normalLead))
        assertEquals("", collapsedDigestPreview(emptyList()))
    }
}
