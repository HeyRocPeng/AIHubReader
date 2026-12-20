package com.peng.ainewshub.ui.webview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.peng.ainewshub.R
import com.peng.ainewshub.ui.components.AppBottomSheet
import com.peng.ainewshub.ui.theme.AppText

/** 划词 AI 解释弹层状态。 */
internal sealed interface AiExplainUiState {
    data class Streaming(val partialText: String = "") : AiExplainUiState
    data class Success(val text: String) : AiExplainUiState
    data class Error(val message: String) : AiExplainUiState
}

/**
 * 划词 AI 解释底部弹层 —— 轻量解读选中术语/长难句，平时完全隐形，不占阅读页空间。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiExplainSheet(
    selectedText: String,
    state: AiExplainUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        AiExplainPanelBody(
            selectedText = selectedText,
            state = state,
            showCloseButton = false,
            onClose = onDismiss,
            onRetry = onRetry,
            onCopy = onCopy,
            onCancel = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        )
    }
}

/**
 * 宽屏右侧停靠面板版划词 AI 解释 —— 与 [AiExplainSheet] 共用正文与流式逻辑，
 * 贴靠在 WebView 右侧方便边看原文边读解释。
 */
@Composable
internal fun AiExplainSidePanel(
    selectedText: String,
    state: AiExplainUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    AiExplainPanelBody(
        selectedText = selectedText,
        state = state,
        showCloseButton = true,
        onClose = onDismiss,
        onRetry = onRetry,
        onCopy = onCopy,
        onCancel = onCancel,
        modifier = modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    )
}

@Composable
private fun AiExplainPanelBody(
    selectedText: String,
    state: AiExplainUiState,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()
    Column(modifier = modifier) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "✦",
                        style = AppText.titleItem,
                        color = cs.primary
                    )
                    Text(
                        text = stringResource(R.string.webview_explain_sheet_title),
                        style = AppText.titleItem,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state is AiExplainUiState.Streaming) {
                    Text(
                        text = stringResource(R.string.common_cancel),
                        style = AppText.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                if (state is AiExplainUiState.Success) {
                    Text(
                        text = stringResource(R.string.webview_summary_action_copy),
                        style = AppText.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onCopy(state.text) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                if (showCloseButton) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.webview_side_panel_close),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onClose)
                            .padding(6.dp)
                            .size(18.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 选中原文引用块
            Text(
                text = selectedText,
                style = AppText.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(cs.surfaceContainerLow)
                    .border(0.5.dp, cs.outlineVariant, MaterialTheme.shapes.small)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
            Spacer(Modifier.height(14.dp))

            when (state) {
                is AiExplainUiState.Streaming, is AiExplainUiState.Success -> {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 200.dp)
                                .verticalScroll(scrollState),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            when (state) {
                                is AiExplainUiState.Streaming -> {
                                    if (state.partialText.isNotBlank()) {
                                        Text(
                                            text = renderStreamingInlineBold(state.partialText),
                                            style = AppText.body,
                                            color = cs.onSurface
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = cs.primary
                                        )
                                        Text(
                                            text = stringResource(R.string.webview_explain_loading),
                                            style = AppText.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                is AiExplainUiState.Success -> {
                                    Text(
                                        text = renderInlineBold(state.text),
                                        style = AppText.body,
                                        color = cs.onSurface
                                    )
                                }
                                is AiExplainUiState.Error -> Unit
                            }
                        }
                    }
                }
                is AiExplainUiState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = state.message,
                            style = AppText.body,
                            color = cs.onSurfaceVariant
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
            }
        }
}

/** 构造划词 AI 解释的 system / user prompt。 */
internal fun buildExplainPrompts(
    selectedText: String,
    paragraphContext: String,
    pageTitle: String,
    isEnglish: Boolean
): Pair<String, String> {
    val system = if (isEnglish) {
        "You are a concise technical reading assistant. Explain the selected term, concept, or sentence clearly in plain English based on the article context. Keep it direct, accurate, and under 180 words. No filler."
    } else {
        "你是一位简洁的技术阅读助手。请结合文章上下文，用清晰直白的中文解释用户选中的术语、概念或句子（如有必要可简述背景或作用）。控制在 220 字以内，不要客套。"
    }
    val user = buildString {
        if (pageTitle.isNotBlank()) {
            append(if (isEnglish) "Article: " else "文章标题：")
            appendLine(pageTitle.take(120))
        }
        if (paragraphContext.isNotBlank() && paragraphContext != selectedText) {
            append(if (isEnglish) "Context: " else "所在段落：")
            appendLine(paragraphContext.take(500))
        }
        append(if (isEnglish) "Explain this selection: " else "请解释选中内容：")
        append(selectedText.take(400))
    }
    return system to user
}
