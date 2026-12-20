package com.peng.ainewshub.ui.webview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.peng.ainewshub.R
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.repo.MAX_EXCERPT_NOTE_CHARS
import com.peng.ainewshub.ui.components.AppBottomSheet
import com.peng.ainewshub.ui.components.HairlineDivider
import com.peng.ainewshub.ui.components.functionalCardColor
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 单条摘录详情与批注编辑底部弹层 —— WebView 高亮点击、保存后补写想法、摘录列表页共用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExcerptDetailSheet(
    excerpt: ArticleExcerptEntity,
    onDismiss: () -> Unit,
    onSaveNote: (String) -> Unit,
    onShareCard: () -> Unit,
    onCopyQuote: () -> Unit,
    onOpenOriginal: (() -> Unit)? = null,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var noteDraft by rememberSaveable(excerpt.id, excerpt.note) { mutableStateOf(excerpt.note) }
    val noteChanged = noteDraft.trim() != excerpt.note.trim()

    AppBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text(
                text = stringResource(R.string.excerpt_sheet_title),
                style = AppText.titleSection,
                color = cs.onSurface
            )
            Spacer(Modifier.height(12.dp))

            // 纸墨风引用块
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .clip(MaterialTheme.shapes.medium)
                    .background(functionalCardColor())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(cs.primary.copy(alpha = AppAlpha.primaryEmphasis))
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = excerpt.quote,
                        style = AppText.body,
                        color = cs.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    val meta = buildString {
                        append(excerpt.title)
                        val hostOrSource = excerpt.source?.takeIf { it.isNotBlank() } ?: excerpt.host
                        if (hostOrSource.isNotBlank()) {
                            append(" · ")
                            append(hostOrSource)
                        }
                    }
                    Text(
                        text = meta,
                        style = AppText.caption,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 可选想法输入框
            OutlinedTextField(
                value = noteDraft,
                onValueChange = { if (it.length <= MAX_EXCERPT_NOTE_CHARS) noteDraft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.excerpt_note_label)) },
                placeholder = { Text(stringResource(R.string.excerpt_note_placeholder)) },
                minLines = 2,
                maxLines = 5,
                shape = MaterialTheme.shapes.medium,
                supportingText = if (noteDraft.length >= MAX_EXCERPT_NOTE_CHARS - 100) {
                    {
                        Text(
                            text = "${noteDraft.length}/$MAX_EXCERPT_NOTE_CHARS",
                            style = AppText.caption,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = androidx.compose.ui.text.style.TextAlign.End
                        )
                    }
                } else {
                    null
                }
            )

            if (noteChanged) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = { onSaveNote(noteDraft) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.excerpt_note_save),
                            style = AppText.titleCompact
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HairlineDivider()
            Spacer(Modifier.height(12.dp))

            // 快捷操作栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ExcerptActionPill(
                    icon = Icons.Outlined.Share,
                    label = stringResource(R.string.webview_selection_quote_card),
                    onClick = onShareCard,
                    modifier = Modifier.weight(1f)
                )
                ExcerptActionPill(
                    icon = Icons.Outlined.ContentCopy,
                    label = stringResource(R.string.webview_selection_copy_quote),
                    onClick = onCopyQuote,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onOpenOriginal != null) {
                    ExcerptActionPill(
                        icon = Icons.Outlined.OpenInBrowser,
                        label = stringResource(R.string.excerpt_action_open_original),
                        onClick = onOpenOriginal,
                        modifier = Modifier.weight(1f)
                    )
                }
                ExcerptActionPill(
                    icon = Icons.Outlined.DeleteOutline,
                    label = stringResource(R.string.excerpt_action_delete),
                    tint = cs.error,
                    onClick = onDelete,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ExcerptActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = functionalCardColor(),
        border = BorderStroke(0.6.dp, cs.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = AppText.titleCompact,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * WebView 顶栏「本文摘录 (N)」底部列表弹层：点击单条可定位正文或展开编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageExcerptsSheet(
    excerpts: List<ArticleExcerptEntity>,
    onDismiss: () -> Unit,
    onSelectExcerpt: (ArticleExcerptEntity) -> Unit,
    onLocateExcerpt: (ArticleExcerptEntity) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp)
        ) {
            Text(
                text = stringResource(R.string.webview_menu_page_excerpts, excerpts.size),
                style = AppText.titleSection,
                color = cs.onSurface
            )
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(excerpts, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelectExcerpt(item) },
                        shape = MaterialTheme.shapes.medium,
                        color = functionalCardColor(),
                        border = BorderStroke(0.6.dp, cs.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier.height(IntrinsicSize.Min)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(vertical = 2.dp)
                                        .width(2.5.dp)
                                        .fillMaxHeight()
                                        .clip(CircleShape)
                                        .background(cs.primary.copy(alpha = AppAlpha.primaryEmphasis))
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = item.quote,
                                    style = AppText.body,
                                    color = cs.onSurface,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (item.note.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = item.note,
                                    style = AppText.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 12.dp)
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = fmt.format(Date(item.createdAt)),
                                    style = AppText.caption,
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    text = stringResource(R.string.excerpt_action_locate),
                                    style = AppText.caption,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.primary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { onLocateExcerpt(item) }
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
