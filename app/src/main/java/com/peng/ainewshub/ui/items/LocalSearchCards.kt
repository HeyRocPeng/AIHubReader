package com.peng.ainewshub.ui.items

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.peng.ainewshub.R
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.db.ReadLaterEntity
import com.peng.ainewshub.data.db.SearchItemEntity
import com.peng.ainewshub.data.repo.FavoriteSearchHit
import com.peng.ainewshub.data.repo.SummarySearchHit
import com.peng.ainewshub.data.source.DEFAULT_SOURCE_ORDER
import com.peng.ainewshub.ui.components.AppCard
import com.peng.ainewshub.ui.more.sourceMeta
import com.peng.ainewshub.ui.summary.sourceAccentOf
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText

/** 源 key → 本地化标题；非 8 源 key（外部分享或媒体名）原样返回。 */
@Composable
internal fun localSourceLabel(source: String): String =
    if (source in DEFAULT_SOURCE_ORDER) sourceMeta(source).title else source

/** 将文本中不区分大小写命中的 [query] 段标为 [highlightColor] + SemiBold。 */
internal fun highlightKeyword(
    text: String,
    query: String,
    highlightColor: Color
): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var start = 0
        while (start < text.length) {
            val idx = text.indexOf(q, start, ignoreCase = true)
            if (idx < 0) {
                append(text.substring(start))
                break
            }
            if (idx > start) append(text.substring(start, idx))
            val end = (idx + q.length).coerceAtMost(text.length)
            withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.SemiBold)) {
                append(text.substring(idx, end))
            }
            start = end
        }
    }
}

/**
 * 资讯归档搜索结果行 —— 支持命中关键词 [query] 的 primary 强调高亮与来源色点。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LocalSearchNewsCard(
    entity: SearchItemEntity,
    query: String,
    sourceLabel: String,
    isRead: Boolean,
    cardColor: Color,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val highlightColor = cs.primary
    val titleText = remember(entity.title, query, highlightColor) {
        highlightKeyword(entity.title, query, highlightColor)
    }
    val summaryText = remember(entity.summary, query, highlightColor) {
        highlightKeyword(entity.summary, query, highlightColor)
    }
    val accent = if (entity.source in DEFAULT_SOURCE_ORDER) {
        sourceAccentOf(entity.source)
    } else cs.onSurfaceVariant

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        containerColor = cardColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick,
                    onLongClick = onLongClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                text = titleText,
                style = AppText.titleCompact,
                fontWeight = FontWeight.SemiBold,
                color = if (isRead) cs.onSurface.copy(alpha = AppAlpha.readDim) else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (entity.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = summaryText,
                    style = AppText.bodySmall,
                    color = if (isRead) cs.onSurfaceVariant.copy(alpha = AppAlpha.readDim) else cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = sourceLabel,
                    style = AppText.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 收藏命中卡片 —— 展示标题高亮、所属分组、命中/关联 `#标签` 与来源域名。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalSearchFavoriteCard(
    hit: FavoriteSearchHit,
    query: String,
    cardColor: Color,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val highlightColor = cs.primary
    val entity = hit.entity
    val titleText = remember(entity.title, query, highlightColor) {
        highlightKeyword(entity.title, query, highlightColor)
    }
    val metaText = remember(entity.source, entity.host, query, highlightColor) {
        val raw = buildMetaLine(entity.source, entity.host)
        highlightKeyword(raw, query, highlightColor)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        containerColor = cardColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            AssetKindMetaRow(
                badgeText = stringResource(R.string.favorites_title),
                badgeColor = cs.primary,
                trailingText = metaText
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = titleText,
                style = AppText.titleCompact,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!hit.groupName.isNullOrBlank() || hit.tags.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    hit.groupName?.takeIf { it.isNotBlank() }?.let { group ->
                        val groupText = remember(group, query, highlightColor) {
                            highlightKeyword(group, query, highlightColor)
                        }
                        SmallTagPill(
                            text = groupText,
                            background = cs.primary.copy(alpha = AppAlpha.badgeOverlay),
                            border = cs.primary.copy(alpha = AppAlpha.badgeOutline),
                            textColor = cs.onSurface
                        )
                    }
                    hit.tags.take(MAX_VISIBLE_TAGS).forEach { tag ->
                        val tagText = remember(tag, query, highlightColor) {
                            highlightKeyword("#$tag", query, highlightColor)
                        }
                        SmallTagPill(
                            text = tagText,
                            background = cs.surfaceContainerLow,
                            border = cs.outlineVariant,
                            textColor = cs.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * 稍后读命中卡片 —— 展示标题高亮、域名/来源与已读弱化态。
 */
@Composable
internal fun LocalSearchReadLaterCard(
    entity: ReadLaterEntity,
    query: String,
    isRead: Boolean,
    cardColor: Color,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val highlightColor = cs.primary
    val titleText = remember(entity.title, query, highlightColor) {
        highlightKeyword(entity.title, query, highlightColor)
    }
    val metaText = remember(entity.source, entity.host, query, highlightColor) {
        highlightKeyword(buildMetaLine(entity.source, entity.host), query, highlightColor)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        containerColor = cardColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            AssetKindMetaRow(
                badgeText = stringResource(R.string.read_later_title),
                badgeColor = cs.tertiary,
                trailingText = metaText
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = titleText,
                style = AppText.titleCompact,
                fontWeight = FontWeight.SemiBold,
                color = if (isRead) cs.onSurface.copy(alpha = AppAlpha.readDim) else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 摘录命中卡片 —— 展示纸墨左引线摘录正文（高亮）、个人想法（若有）与所属文章标题，
 * 点击直接拉起 [com.peng.ainewshub.ui.webview.ExcerptDetailSheet] 复看/编辑。
 */
@Composable
internal fun LocalSearchExcerptCard(
    entity: ArticleExcerptEntity,
    query: String,
    cardColor: Color,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val highlightColor = cs.primary
    val quoteText = remember(entity.quote, query, highlightColor) {
        highlightKeyword(entity.quote, query, highlightColor)
    }
    val notePrefix = stringResource(R.string.local_search_excerpt_note_prefix)
    val noteText = remember(entity.note, notePrefix, query, highlightColor) {
        if (entity.note.isBlank()) null
        else highlightKeyword("$notePrefix${entity.note}", query, highlightColor)
    }
    val titleText = remember(entity.title, query, highlightColor) {
        highlightKeyword(entity.title.ifBlank { entity.host }, query, highlightColor)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        containerColor = cardColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            AssetKindMetaRow(
                badgeText = stringResource(R.string.excerpts_page_title),
                badgeColor = cs.secondary,
                trailingText = titleText
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(cs.primary.copy(alpha = AppAlpha.badgeOutline))
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = quoteText,
                    style = AppText.body,
                    color = cs.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (noteText != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = noteText,
                    style = AppText.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * AI 总结命中卡片 —— 展示文章标题高亮与命中的 TL;DR / 要点片段，
 * 点击直接拉起 [com.peng.ainewshub.ui.webview.AiSummarySheet] 复看。
 */
@Composable
internal fun LocalSearchSummaryCard(
    hit: SummarySearchHit,
    query: String,
    cardColor: Color,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val highlightColor = cs.primary
    val entity = hit.entity
    val titleText = remember(entity.title, query, highlightColor) {
        highlightKeyword(entity.title, query, highlightColor)
    }
    val snippetText = remember(hit.matchedSnippet, query, highlightColor) {
        highlightKeyword(hit.matchedSnippet, query, highlightColor)
    }
    val metaText = remember(entity.source, entity.host, query, highlightColor) {
        highlightKeyword(buildMetaLine(entity.source, entity.host), query, highlightColor)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        containerColor = cardColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            AssetKindMetaRow(
                badgeText = stringResource(R.string.ai_summaries_title),
                badgeColor = cs.primary,
                trailingText = metaText
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = titleText,
                style = AppText.titleCompact,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (hit.matchedSnippet.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = snippetText,
                    style = AppText.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AssetKindMetaRow(
    badgeText: String,
    badgeColor: Color,
    trailingText: AnnotatedString
) {
    val cs = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(badgeColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = badgeText,
            style = AppText.caption,
            fontWeight = FontWeight.SemiBold,
            color = badgeColor,
            maxLines = 1
        )
        if (trailingText.text.isNotBlank()) {
            Text(
                text = " · ",
                style = AppText.caption,
                color = cs.onSurfaceVariant
            )
            Text(
                text = trailingText,
                style = AppText.caption,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SmallTagPill(
    text: AnnotatedString,
    background: Color,
    border: Color,
    textColor: Color
) {
    Text(
        text = text,
        style = AppText.caption,
        color = textColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(CircleShape)
            .background(background)
            .border(0.6.dp, border, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

private fun buildMetaLine(source: String?, host: String): String {
    val src = source?.trim().orEmpty()
    val h = host.trim()
    return when {
        src.isNotEmpty() && h.isNotEmpty() && !src.equals(h, ignoreCase = true) -> "$src · $h"
        src.isNotEmpty() -> src
        else -> h
    }
}

private const val MAX_VISIBLE_TAGS = 4
