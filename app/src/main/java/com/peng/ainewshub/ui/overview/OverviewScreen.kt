package com.peng.ainewshub.ui.overview

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.peng.ainewshub.R
import com.peng.ainewshub.data.repo.OverviewDigest
import com.peng.ainewshub.data.repo.OverviewEntry
import com.peng.ainewshub.data.repo.SummaryRepository
import com.peng.ainewshub.ui.anim.Motion
import com.peng.ainewshub.ui.components.HairlineDivider
import com.peng.ainewshub.ui.summary.sourceAccentOf
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import com.peng.ainewshub.ui.theme.TrackingWide
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 总览内容共享件 —— 「今天」根屏(TodayScreen)与「过刊」页(HistoryHubScreen)
 * 共用的现代报刊社论流渲染实现:
 *  - [OverviewLead]:去卡片化的左红线社论引文带(默认 3 行,溢出可展开);
 *  - [BreakingEditorialSection]:0.5dp 发丝线起头的头版焦区(首条大标题 + 次条紧凑副头条);
 *  - [TopEntryRow]:无框纸面编排条目行(眉行序号/源/指标 + 全宽 16sp 标题 + 2 行短评);
 *  - [OverviewFooter]:页脚落款。
 */

/**
 * 首屏 AI 今日综述 —— 去卡片化的报刊社论引文带(方案 A):
 * 整块可点 + 右上角弱化「展开全文 / 收起」开关 + 仅贴合正文的 2dp 报纸红竖线;
 * 优先尊重已有换行,无换行时按中文句末标点(引号/括号感知)逐句成段:
 *  - 折叠态优先展示完整首段(极短首句顺带衔接第 2 段,最多 [DIGEST_COLLAPSED_LINES] 行兜底);
 *  - 展开态逐段渲染,段间 8dp 呼吸间距。
 */
@Composable
internal fun OverviewLead(
    digest: OverviewDigest,
    expanded: Boolean? = null,
    onToggleExpanded: ((Boolean) -> Unit)? = null,
    // true(过刊页):展示刊期行;false(今天页):刊期已上移报头副标,展示「AI 今日综述」标签
    showEditionHeader: Boolean = true,
    horizontalPadding: Dp = 18.dp
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    if (digest.digest.isNotBlank()) {
        var localExpanded by remember { mutableStateOf(false) }
        val hostExpanded = expanded
        val hostToggle = onToggleExpanded
        val isExpanded = hostExpanded ?: localExpanded
        val toggle: () -> Unit = if (hostExpanded != null && hostToggle != null) {
            { hostToggle(!hostExpanded) }
        } else {
            { localExpanded = !localExpanded }
        }
        val paragraphs = remember(digest.digest) {
            splitDigestParagraphs(digest.digest)
        }
        val hasMultiParagraphs = paragraphs.size > 1
        val collapsedPreview = remember(paragraphs) {
            collapsedDigestPreview(paragraphs)
        }
        var singleOverflowed by remember(digest.digest) { mutableStateOf(false) }
        val canExpand = hasMultiParagraphs || singleOverflowed
        val headerLabel = if (showEditionHeader) {
            digestHeadline(context, digest)
        } else {
            stringResource(R.string.today_digest_title)
        }
        val toggleLabel = stringResource(
            if (isExpanded) R.string.overview_digest_collapse else R.string.overview_digest_expand
        )
        val chevronRotation by animateFloatAsState(
            targetValue = if (isExpanded) 180f else 0f,
            animationSpec = tween(Motion.SHORT, easing = Motion.EmphasizedDecel),
            label = "digest_chevron_rotation"
        )
        val barColor = cs.primary
        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()
        val pressAlpha by animateFloatAsState(
            targetValue = if (canExpand && isPressed) AppAlpha.primaryEmphasis else 1f,
            animationSpec = tween(Motion.SHORT, easing = Motion.EmphasizedDecel),
            label = "digest_press_alpha"
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (canExpand) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClickLabel = toggleLabel
                        ) { toggle() }
                    } else Modifier
                )
                .padding(start = horizontalPadding, end = horizontalPadding, top = 18.dp, bottom = 20.dp)
                .graphicsLayer { alpha = pressAlpha }
                .animateContentSize(spring(stiffness = Motion.SPRING_STIFFNESS))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = headerLabel,
                    style = AppText.caption,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    letterSpacing = TrackingWide,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (canExpand) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = toggleLabel,
                            style = AppText.caption,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurfaceVariant,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier
                                .size(14.dp)
                                .graphicsLayer { rotationZ = chevronRotation }
                        )
                    }
                }
            }
            Spacer(Modifier.height(7.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val barWidth = 2.dp.toPx()
                        val vInset = 3.dp.toPx()
                        val barHeight = (size.height - vInset * 2f).coerceAtLeast(0f)
                        if (barHeight > 0f) {
                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(0f, vInset),
                                size = Size(barWidth, barHeight),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                    }
                    .padding(start = 12.dp)
            ) {
                if (isExpanded && hasMultiParagraphs) {
                    paragraphs.forEachIndexed { index, para ->
                        if (index > 0) Spacer(Modifier.height(8.dp))
                        Text(
                            text = para,
                            style = AppText.body,
                            color = cs.onSurface
                        )
                    }
                } else {
                    Text(
                        text = collapsedPreview.ifEmpty { digest.digest },
                        style = AppText.body,
                        color = cs.onSurface,
                        maxLines = if (isExpanded) Int.MAX_VALUE else DIGEST_COLLAPSED_LINES,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = {
                            if (!hasMultiParagraphs) {
                                singleOverflowed = if (isExpanded) {
                                    it.lineCount > DIGEST_COLLAPSED_LINES
                                } else {
                                    it.hasVisualOverflow
                                }
                            }
                        }
                    )
                }
            }
        }
    } else if (digest.dataFetchedAt > 0 && showEditionHeader) {
        Text(
            text = digestHeadline(context, digest),
            style = AppText.caption,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 10.dp)
        )
    }
}

/** 折叠态最大行数:优先完整显示首段,仅超长首句或单段长文时按 4 行兜底截断。 */
private const val DIGEST_COLLAPSED_LINES = 4

/** 折叠态极短首段阈值:首段短于该字数时顺带衔接第 2 段,避免折叠态只露 1--2 行信息偏薄。 */
private const val DIGEST_SHORT_LEAD_CHARS = 45

/**
 * 将跨源「今日综述」切分为段落列表:
 *  1. 若文本已包含换行,优先按换行分段并忽略空行,不做二次拆句;
 *  2. 否则按中文句末标点(。！？)逐句切分,跳过成对引号/括号内的标点,
 *     并把紧跟句末的闭引号/闭括号归入当前段(不识别英文句点 `.`,避免误切版本号/小数)。
 */
internal fun splitDigestParagraphs(text: String): List<String> {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
    if (normalized.isEmpty()) return emptyList()
    if ('\n' in normalized) {
        return normalized.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    val result = mutableListOf<String>()
    var depth = 0
    var start = 0
    var i = 0
    val n = normalized.length
    while (i < n) {
        val c = normalized[i]
        when {
            c in OPEN_ENCLOSURES -> depth++
            c in CLOSE_ENCLOSURES -> if (depth > 0) depth--
            depth == 0 && c in ZH_SENTENCE_END -> {
                var end = i + 1
                while (end < n && (normalized[end] in ZH_SENTENCE_END || normalized[end] in CLOSE_ENCLOSURES)) {
                    if (normalized[end] in CLOSE_ENCLOSURES && depth > 0) depth--
                    end++
                }
                val seg = normalized.substring(start, end).trim()
                if (seg.isNotEmpty()) result.add(seg)
                start = end
                i = end
                continue
            }
        }
        i++
    }
    if (start < n) {
        val tail = normalized.substring(start).trim()
        if (tail.isNotEmpty()) result.add(tail)
    }
    return result
}

/** 生成折叠态展示文案:首段够长直接展示首段;首段过短(<45 字)时衔接第 2 段(由 maxLines 兜底)。 */
internal fun collapsedDigestPreview(paragraphs: List<String>): String {
    if (paragraphs.isEmpty()) return ""
    val first = paragraphs[0]
    if (paragraphs.size >= 2 && first.length < DIGEST_SHORT_LEAD_CHARS) {
        return first + paragraphs[1]
    }
    return first
}

private const val ZH_SENTENCE_END = "。！？"
private const val OPEN_ENCLOSURES = "“‘「『（("
private const val CLOSE_ENCLOSURES = "”’」』）)"

/** 新上榜条目淡红闪现衰减时长(ms),克制提示不抢视线。 */
private const val FRESH_FLASH_MS = 800

/**
 * 综述区刊期行:「M月d日 · 周x · 数据截至 HH:mm」。
 * 供「今天」页报头副标与过刊页综述头共用,日期取数据自身批次时间。
 */
internal fun digestHeadline(context: Context, digest: OverviewDigest): String {
    val basis = when {
        digest.generatedAt > 0 -> digest.generatedAt
        digest.dataFetchedAt > 0 -> digest.dataFetchedAt
        else -> System.currentTimeMillis()
    }
    val datePart = runCatching {
        SimpleDateFormat(context.getString(R.string.date_fmt_month_day_week), Locale.getDefault()).format(Date(basis))
    }.getOrDefault("")
    if (digest.dataFetchedAt <= 0) return datePart
    val asOf = runCatching {
        SimpleDateFormat(context.getString(R.string.date_fmt_clock), Locale.getDefault()).format(Date(digest.dataFetchedAt))
    }.getOrDefault("")
    val asOfPart = if (asOf.isEmpty()) "" else context.getString(R.string.overview_data_until, asOf)
    return when {
        datePart.isEmpty() -> asOfPart
        asOfPart.isEmpty() -> datePart
        else -> "$datePart · $asOfPart"
    }
}

/**
 * 报刊头版焦区(Breaking 专属)—— 0.5dp 发丝线自然分隔,去除冗余大节头与独立圆角卡片:
 *  - 首条(Lead Story):实心朱红方章 + 来源 + 20sp 大号衬线标题 + 推荐理由 + 纯文本指标;
 *  - 第 2 条及以上(副头条):发丝线分隔的紧凑横排,避免横向轮播截断长标题。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BreakingEditorialSection(
    entries: List<OverviewEntry>,
    readUrls: Set<String>,
    onClickEntry: (OverviewEntry) -> Unit,
    modifier: Modifier = Modifier,
    onLongClickEntry: ((OverviewEntry) -> Unit)? = null,
    freshFlags: List<Boolean> = emptyList(),
    horizontalPadding: Dp = 18.dp
) {
    if (entries.isEmpty()) return
    val lead = entries.first()
    val leadFresh = freshFlags.getOrElse(0) { false }
    val subEntries = entries.drop(1)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
    ) {
        // 顶部 0.5dp 发丝线(与纸面流左右边距严格对齐)
        HairlineDivider(startIndent = horizontalPadding, endIndent = horizontalPadding)

        BreakingLeadRow(
            entry = lead,
            isRead = lead.url in readUrls,
            isFresh = leadFresh,
            horizontalPadding = horizontalPadding,
            onClick = { onClickEntry(lead) },
            onLongClick = onLongClickEntry?.let { cb -> { cb(lead) } }
        )

        subEntries.forEachIndexed { idx, sub ->
            HairlineDivider(startIndent = horizontalPadding, endIndent = horizontalPadding)
            BreakingSubRow(
                entry = sub,
                isRead = sub.url in readUrls,
                isFresh = freshFlags.getOrElse(idx + 1) { false },
                horizontalPadding = horizontalPadding,
                onClick = { onClickEntry(sub) },
                onLongClick = onLongClickEntry?.let { cb -> { cb(sub) } }
            )
        }

        HairlineDivider(startIndent = horizontalPadding, endIndent = horizontalPadding)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BreakingLeadRow(
    entry: OverviewEntry,
    isRead: Boolean,
    isFresh: Boolean,
    horizontalPadding: Dp,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val freshAlpha = remember { Animatable(0f) }
    LaunchedEffect(isFresh) {
        if (isFresh) {
            freshAlpha.snapTo(1f)
            freshAlpha.animateTo(0f, tween(FRESH_FLASH_MS, easing = Motion.EmphasizedDecel))
        }
    }
    val sourceTitle = SummaryRepository.titleOf(context, entry.source)
    val sourceAccent = sourceAccentOf(entry.source)
    val bodyText = entry.comment.ifBlank { entry.breakingReason }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (freshAlpha.value > 0.01f) {
                    Modifier.background(cs.primary.copy(alpha = AppAlpha.badgeOverlay * freshAlpha.value))
                } else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = horizontalPadding, vertical = 18.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.overview_breaking_tag),
                style = AppText.caption,
                fontWeight = FontWeight.Bold,
                color = cs.onPrimary,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(cs.primary)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(sourceAccent)
            )
            Text(
                text = sourceTitle,
                style = AppText.caption,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (entry.metrics.isNotBlank()) {
                Text(
                    text = entry.metrics,
                    style = AppText.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 156.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = entry.title,
            style = AppText.titleSection,
            fontWeight = FontWeight.Bold,
            color = if (isRead) cs.onSurface.copy(alpha = AppAlpha.readDim) else cs.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        if (bodyText.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            Text(
                text = bodyText,
                style = AppText.bodySmall,
                color = if (isRead) cs.onSurfaceVariant.copy(alpha = AppAlpha.readDim) else cs.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BreakingSubRow(
    entry: OverviewEntry,
    isRead: Boolean,
    isFresh: Boolean,
    horizontalPadding: Dp,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val freshAlpha = remember { Animatable(0f) }
    LaunchedEffect(isFresh) {
        if (isFresh) {
            freshAlpha.snapTo(1f)
            freshAlpha.animateTo(0f, tween(FRESH_FLASH_MS, easing = Motion.EmphasizedDecel))
        }
    }
    val sourceTitle = SummaryRepository.titleOf(context, entry.source)
    val sourceAccent = sourceAccentOf(entry.source)
    val metaLine = buildString {
        append(sourceTitle)
        if (entry.metrics.isNotBlank()) append(" · ${entry.metrics}")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (freshAlpha.value > 0.01f) {
                    Modifier.background(cs.primary.copy(alpha = AppAlpha.badgeOverlay * freshAlpha.value))
                } else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = horizontalPadding, vertical = 15.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = stringResource(R.string.overview_breaking_tag),
            style = AppText.caption,
            fontWeight = FontWeight.Bold,
            color = cs.primary,
            modifier = Modifier.padding(top = 3.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = AppText.titleItem,
                fontWeight = FontWeight.SemiBold,
                color = if (isRead) cs.onSurface.copy(alpha = AppAlpha.readDim) else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(sourceAccent)
                )
                Text(
                    text = metaLine,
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
 * 热点行(今日重点 / 过刊共用)—— 现代报刊无框纸面编排:
 * 顶行眉标(01 · 源色点 + 源名 · 右置纯文本指标)+ 全宽 16sp 衬线标题 + 2 行无衬线短评。
 * 释放原本被独立卡片边框与左侧 36dp 槽位占用的有效行宽,扫读视线连贯。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TopEntryRow(
    rank: Int,
    entry: OverviewEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isRead: Boolean = false,
    isFresh: Boolean = false,
    horizontalPadding: Dp = 18.dp
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val freshAlpha = remember { Animatable(0f) }
    LaunchedEffect(isFresh) {
        if (isFresh) {
            freshAlpha.snapTo(1f)
            freshAlpha.animateTo(0f, tween(FRESH_FLASH_MS, easing = Motion.EmphasizedDecel))
        }
    }
    val tagText = stringResource(R.string.overview_breaking_tag)
    val title = remember(entry.title, entry.breaking, tagText, cs.primary) {
        buildAnnotatedString {
            if (entry.breaking) {
                withStyle(
                    SpanStyle(
                        color = cs.primary,
                        fontWeight = FontWeight.Bold
                    )
                ) { append("$tagText · ") }
            }
            append(entry.title)
        }
    }
    val sourceAccent = sourceAccentOf(entry.source)
    val sourceTitle = SummaryRepository.titleOf(context, entry.source)
    val rankColor = if (rank in 1..2) cs.primary else cs.onSurfaceVariant

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (freshAlpha.value > 0.01f) {
                    Modifier.background(cs.primary.copy(alpha = AppAlpha.badgeOverlay * freshAlpha.value))
                } else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = horizontalPadding, vertical = 17.dp)
    ) {
        // 第 1 行:序号 · 源色点 + 源名(左)+ 纯文本指标(右)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "%02d".format(rank),
                style = AppText.caption,
                fontWeight = FontWeight.Bold,
                color = rankColor,
                maxLines = 1
            )
            Text(
                text = "·",
                style = AppText.caption,
                color = cs.onSurfaceVariant.copy(alpha = AppAlpha.readDim)
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(sourceAccent)
            )
            Text(
                text = sourceTitle,
                style = AppText.caption,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (entry.metrics.isNotBlank()) {
                Text(
                    text = entry.metrics,
                    style = AppText.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 156.dp)
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        // 第 2 行:全宽 16sp 衬线标题
        Text(
            text = title,
            style = AppText.titleItem,
            fontWeight = FontWeight.SemiBold,
            color = if (isRead) cs.onSurface.copy(alpha = AppAlpha.readDim) else cs.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        // 第 3 行:2 行无衬线短评
        val bodyText = entry.comment.ifBlank { entry.breakingReason }
        if (bodyText.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            Text(
                text = bodyText,
                style = AppText.bodySmall,
                color = if (isRead) {
                    cs.onSurfaceVariant.copy(alpha = AppAlpha.readDim)
                } else {
                    cs.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 页脚:生成时间 / 基于源数 / 缺源标注(「数据截至」已在首屏/报头展示,此处不重复)。 */
@Composable
internal fun OverviewFooter(digest: OverviewDigest) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val generatedText = stringResource(R.string.overview_generated_at, formatClock(digest.generatedAt))
    val sourceCount = SummaryRepository.SOURCE_KEYS.size
    val basedOnText = pluralStringResource(R.plurals.overview_based_on_sources, sourceCount, sourceCount)
    val listSeparator = stringResource(R.string.overview_list_separator)
    val missingText = if (digest.missingSources.isNotEmpty()) {
        stringResource(
            R.string.overview_missing_sources,
            digest.missingSources.joinToString(listSeparator) { SummaryRepository.titleOf(context, it) }
        )
    } else {
        null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = generatedText,
            style = AppText.caption,
            color = cs.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = buildString {
                append(basedOnText)
                if (missingText != null) append(" · $missingText")
            },
            style = AppText.caption,
            color = cs.onSurfaceVariant
        )
    }
}

/** 生成时刻格式化为「HH:mm」。 */
private fun formatClock(ms: Long): String =
    runCatching { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms)) }.getOrDefault("")
