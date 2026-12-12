package com.peng.ainewshub.ui.items

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.peng.ainewshub.R
import com.peng.ainewshub.data.db.BrowseHistoryEntity
import com.peng.ainewshub.data.repo.BrowseHistoryRepository
import com.peng.ainewshub.ui.BrowseHistoryViewModel
import com.peng.ainewshub.ui.EmptyState
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.anim.Motion
import com.peng.ainewshub.ui.components.AppDialog
import com.peng.ainewshub.ui.components.AppTopBar
import com.peng.ainewshub.ui.components.AppTopBarDefaults
import com.peng.ainewshub.ui.components.DampedSwipeActionBox
import com.peng.ainewshub.ui.components.HairlineDivider
import com.peng.ainewshub.ui.components.LocalFeedQuickAction
import com.peng.ainewshub.ui.components.SectionHeader
import com.peng.ainewshub.ui.components.TopBarBackButton
import com.peng.ainewshub.ui.components.TopBarIconButton
import com.peng.ainewshub.ui.components.archiveDateLabel
import com.peng.ainewshub.ui.components.functionalCardColor
import com.peng.ainewshub.ui.components.functionalPageColor
import com.peng.ainewshub.ui.components.rememberHaptics
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 浏览历史屏 —— 记录所有经 openUrl 打开过的网页。
 *
 * 视觉与交互（纸墨「同组聚合纸卡」形态）：
 *  - 顶部「时间 / 域名」分段胶囊随列表滚走，释放滚动阅读视口；
 *  - 时间组与域名组均走 `stickyHeader` 吸顶，实底遮罩 + 吸顶态平滑淡入底部发丝线，
 *    点击吸顶头平滑滚回该组顶部（同时拦截点击穿透）；
 *  - 同一分组下的多条记录以首/中/尾圆角拼合为一张完整纸卡，组内以发丝线分隔，
 *    保留 `LazyColumn` 虚拟化、`animateItem` 退场动画与 `DampedSwipeActionBox` 阻尼左滑删除；
 *  - 单条采用「眉标（站点色点/来源/时刻）+ 通栏标题 + 按需续读进度/复访次数」排版。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseHistoryScreen(
    repo: BrowseHistoryRepository,
    onBack: () -> Unit,
    onOpenUrl: (String, String, String?) -> Unit,
    // 滚动状态由 MainActivity 按 Page 持有:进 WebView 返回后保持位置
    listState: LazyListState,
    vm: BrowseHistoryViewModel = viewModel(
        key = "browse_history",
        factory = BrowseHistoryViewModel.Factory(repo)
    )
) {
    val history by vm.history.collectAsStateWithLifecycle()
    val groupByHost by vm.groupByHost.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val hasMore by vm.hasMore.collectAsStateWithLifecycle()

    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var lastGroupByHost by rememberSaveable { mutableStateOf(groupByHost) }
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme

    // 仅在用户主动切换「时间 / 域名」模式时回到顶部，从 WebView 返回时保留原滚动位置
    LaunchedEffect(groupByHost) {
        if (lastGroupByHost != groupByHost) {
            lastGroupByHost = groupByHost
            listState.scrollToItem(0)
        }
    }

    if (showClearDialog) {
        AppDialog(
            onDismissRequest = { showClearDialog = false },
            title = stringResource(R.string.history_clear_dialog_title),
            confirmText = stringResource(R.string.items_clear),
            onConfirm = {
                vm.clearAll()
                showClearDialog = false
            },
            dismissText = stringResource(R.string.common_cancel),
            onDismiss = { showClearDialog = false },
            destructive = true
        ) {
            Text(
                text = pluralStringResource(R.plurals.history_clear_dialog_message, count, count),
                style = AppText.body,
                color = cs.onSurfaceVariant
            )
        }
    }

    Scaffold(
        containerColor = functionalPageColor(),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.history_title),
                titleFontSize = AppTopBarDefaults.secondaryTitleFontSize,
                titleContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.history_title),
                            style = AppText.titleSection,
                            fontSize = AppTopBarDefaults.secondaryTitleFontSize,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (count > 0) {
                            Text(
                                text = count.toString(),
                                style = AppText.caption,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = { TopBarBackButton(onClick = onBack) },
                actions = {
                    if (history.isNotEmpty()) {
                        TopBarIconButton(
                            onClick = { showClearDialog = true },
                            icon = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.items_clear)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (history.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.history_empty_title),
                    subtitle = stringResource(R.string.history_empty_subtitle),
                )
            } else {
                HistoryList(
                    items = history,
                    groupByHost = groupByHost,
                    hasMore = hasMore,
                    listState = listState,
                    onSelectGroupByHost = { target ->
                        if (target != groupByHost) vm.toggleGroupByHost()
                    },
                    onClick = { e -> onOpenUrl(e.url, e.title, e.source) },
                    onSwipeDelete = { e ->
                        vm.delete(e.url)
                        UiToasts.show(
                            context.getString(R.string.history_deleted),
                            context.getString(R.string.history_undo)
                        ) {
                            vm.restore(e)
                        }
                    },
                    onLoadMore = vm::loadMore
                )
            }
        }
    }
}

/** 浏览历史顶部「时间 / 域名」分段胶囊切换条 —— 随列表滚走，与设置页分段器同源。 */
@Composable
private fun HistoryGroupSegmentBar(
    groupByHost: Boolean,
    onSelectGroupByHost: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val cardColor = functionalCardColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)
            .clip(CircleShape)
            .background(cs.surfaceContainerHigh)
            .border(0.8.dp, cs.outlineVariant, CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        HistorySegmentOption(
            label = stringResource(R.string.history_group_by_time),
            selected = !groupByHost,
            cardColor = cardColor,
            onClick = { onSelectGroupByHost(false) },
            modifier = Modifier.weight(1f)
        )
        HistorySegmentOption(
            label = stringResource(R.string.history_group_by_host),
            selected = groupByHost,
            cardColor = cardColor,
            onClick = { onSelectGroupByHost(true) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun HistorySegmentOption(
    label: String,
    selected: Boolean,
    cardColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) cardColor else Color.Transparent,
        animationSpec = tween(Motion.SHORT, easing = Motion.EmphasizedDecel),
        label = "history_seg_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) cs.primary else cs.onSurfaceVariant,
        animationSpec = tween(Motion.SHORT, easing = Motion.EmphasizedDecel),
        label = "history_seg_fg"
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        tonalElevation = 0.dp,
        shadowElevation = if (selected) 1.dp else 0.dp,
        modifier = modifier.height(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = AppText.caption,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 列表底部状态:还有更多时转圈加载,已到末页显示"没有更多了"。 */
@Composable
private fun LoadMoreFooter(hasMore: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        if (hasMore) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            Text(
                text = stringResource(R.string.items_no_more),
                style = AppText.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private data class HistoryGroup(
    val key: String,
    val title: String,
    val hostForAccent: String?,
    val items: List<BrowseHistoryEntity>,
    val headerIndex: Int
)

private enum class GroupedCardPosition {
    SINGLE, FIRST, MIDDLE, LAST
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryList(
    items: List<BrowseHistoryEntity>,
    groupByHost: Boolean,
    hasMore: Boolean,
    listState: LazyListState,
    onSelectGroupByHost: (Boolean) -> Unit,
    onClick: (BrowseHistoryEntity) -> Unit,
    onSwipeDelete: (BrowseHistoryEntity) -> Unit,
    onLoadMore: () -> Unit
) {
    val reachedBottom by remember(listState) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total > 0 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(reachedBottom, hasMore) {
        if (reachedBottom && hasMore) onLoadMore()
    }

    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    val groups = remember(items, groupByHost, context) {
        val rawGroups: List<Triple<String, String, List<BrowseHistoryEntity>>> = if (groupByHost) {
            items.groupBy { it.host }.map { (host, list) -> Triple("host_$host", host, list) }
        } else {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            items.groupBy { fmt.format(Date(it.visitedAt)) }.map { (dayKey, list) ->
                Triple("day_$dayKey", archiveDateLabel(context, dayKey), list)
            }
        }
        // 索引 0 为顶部随滚分段条，故首个分组头从索引 1 开始
        var cursor = 1
        rawGroups.map { (key, title, list) ->
            val headerIdx = cursor
            cursor += 1 + list.size
            HistoryGroup(
                key = key,
                title = title,
                hostForAccent = if (groupByHost) list.firstOrNull()?.host else null,
                items = list,
                headerIndex = headerIdx
            )
        }
    }

    // 按分组模式重建 LazyColumn 子树：切「时间 / 域名」时零旧卡片乱飞与淡出重叠，
    // 同模式内删除单条时保留 animateItem 平滑收起动画。
    key(groupByHost) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // top 必须为 0，否则 stickyHeader 会在 top 留缝漏出滚过的卡片
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            item(key = "segment_bar", contentType = "segment_bar") {
                HistoryGroupSegmentBar(
                    groupByHost = groupByHost,
                    onSelectGroupByHost = onSelectGroupByHost
                )
            }

            groups.forEach { group ->
                val accentColor = group.hostForAccent?.let { hostAccent(it, cs).second } ?: cs.primary
                stickyHeader(key = "sticky_${group.key}", contentType = "sticky_header") {
                    StickyHistoryHeader(
                        title = group.title,
                        count = group.items.size,
                        accent = accentColor,
                        headerIndex = group.headerIndex,
                        listState = listState,
                        onClick = {
                            scope.launch { listState.animateScrollToItem(group.headerIndex) }
                        }
                    )
                }

                val itemPrefix = if (groupByHost) "g:" else "t:"
                itemsIndexed(
                    items = group.items,
                    key = { _, e -> "$itemPrefix${e.url}" },
                    contentType = { _, _ -> "history_row" }
                ) { index, entity ->
                    val position = when {
                        group.items.size == 1 -> GroupedCardPosition.SINGLE
                        index == 0 -> GroupedCardPosition.FIRST
                        index == group.items.lastIndex -> GroupedCardPosition.LAST
                        else -> GroupedCardPosition.MIDDLE
                    }
                    HistoryRow(
                        entity = entity,
                        groupByHost = groupByHost,
                        position = position,
                        onClick = { onClick(entity) },
                        onSwipeDelete = { onSwipeDelete(entity) },
                        modifier = Modifier.animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = tween(Motion.MEDIUM, easing = Motion.EmphasizedAccel),
                            placementSpec = spring(stiffness = Motion.SPRING_STIFFNESS)
                        )
                    )
                }
            }

            if (items.isNotEmpty()) {
                item(key = "footer", contentType = "footer") {
                    LoadMoreFooter(hasMore = hasMore)
                }
            }
        }
    }
}

/**
 * 吸顶分组头 —— 实底页面色遮罩 + 吸顶态平滑淡入底部发丝线。
 * 点击平滑滚回该组顶部，同时拦截点击防止穿透触发底层卡片。
 */
@Composable
private fun StickyHistoryHeader(
    title: String,
    count: Int,
    accent: Color,
    headerIndex: Int,
    listState: LazyListState,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isStuck by remember(listState, headerIndex) {
        derivedStateOf {
            val firstIdx = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            firstIdx > headerIndex || (firstIdx == headerIndex && firstOffset > 0)
        }
    }
    val dividerColor by animateColorAsState(
        targetValue = if (isStuck) cs.outlineVariant else Color.Transparent,
        animationSpec = tween(Motion.SHORT, easing = Motion.EmphasizedDecel),
        label = "sticky_header_divider"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(functionalPageColor())
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        SectionHeader(
            title = title,
            accent = accent,
            singleLine = true,
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 11.dp, bottom = 8.dp),
            trailing = {
                Text(
                    text = count.toString(),
                    style = AppText.caption,
                    color = cs.onSurfaceVariant
                )
            }
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = dividerColor
        )
    }
}

/**
 * 单条历史行 —— 参与「同组聚合纸卡」首/中/尾拼接，支持阻尼左滑删除与长按快捷操作。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    entity: BrowseHistoryEntity,
    groupByHost: Boolean,
    position: GroupedCardPosition,
    onClick: () -> Unit,
    onSwipeDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val onQuickAction = LocalFeedQuickAction.current

    val baseShape = MaterialTheme.shapes.medium as? RoundedCornerShape ?: RoundedCornerShape(12.dp)
    val rowShape = remember(position, baseShape) {
        when (position) {
            GroupedCardPosition.SINGLE -> baseShape
            GroupedCardPosition.FIRST -> RoundedCornerShape(
                topStart = baseShape.topStart,
                topEnd = baseShape.topEnd,
                bottomStart = ZeroCornerSize,
                bottomEnd = ZeroCornerSize
            )
            GroupedCardPosition.MIDDLE -> RectangleShape
            GroupedCardPosition.LAST -> RoundedCornerShape(
                topStart = ZeroCornerSize,
                topEnd = ZeroCornerSize,
                bottomStart = baseShape.bottomStart,
                bottomEnd = baseShape.bottomEnd
            )
        }
    }

    val outerPadding = when (position) {
        GroupedCardPosition.SINGLE -> PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)
        GroupedCardPosition.FIRST -> PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 0.dp)
        GroupedCardPosition.MIDDLE -> PaddingValues(horizontal = 16.dp)
        GroupedCardPosition.LAST -> PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 8.dp)
    }

    val borderModifier = if (position == GroupedCardPosition.SINGLE) {
        Modifier.border(BorderStroke(1.dp, cs.outlineVariant), baseShape)
    } else {
        Modifier.groupedCardBorder(
            position = position,
            baseShape = baseShape,
            borderColor = cs.outlineVariant
        )
    }

    DampedSwipeActionBox(
        actionLabel = stringResource(R.string.history_delete),
        activeContainerColor = cs.errorContainer,
        activeContentColor = cs.onErrorContainer,
        onTrigger = {
            haptics.confirm()
            onSwipeDelete()
        },
        modifier = modifier
            .padding(outerPadding)
            .clip(rowShape)
            .then(borderModifier)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(functionalCardColor())
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick,
                    onLongClick = onQuickAction?.let { act ->
                        { act(entity.url, entity.title, entity.source.orEmpty()) }
                    }
                )
        ) {
            // 同组非首条：顶部画发丝线分隔，与聚合纸卡边界融为一体
            if (position == GroupedCardPosition.MIDDLE || position == GroupedCardPosition.LAST) {
                HairlineDivider(startIndent = 14.dp, endIndent = 14.dp)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                // 第一层（眉标）：站点/来源/时间
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!groupByHost) {
                            if (entity.host.isNotBlank()) {
                                val (_, dotColor) = hostAccent(host = entity.host, cs = cs)
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                MetaText(entity.host, modifier = Modifier.weight(1f, fill = false))
                            }
                            if (!entity.source.isNullOrBlank() && entity.source != entity.host) {
                                if (entity.host.isNotBlank()) MetaDot()
                                MetaText(entity.source)
                            }
                        } else {
                            if (!entity.source.isNullOrBlank()) {
                                MetaText(entity.source, modifier = Modifier.weight(1f, fill = false))
                                MetaDot()
                            }
                            MetaText(formatDateTimeForHost(context, entity.visitedAt))
                        }
                    }

                    if (!groupByHost) {
                        MetaText(formatTimeInDay(context, entity.visitedAt))
                    }
                }

                Spacer(Modifier.height(5.dp))

                // 第二层（主体）：通栏标题，最多两行
                Text(
                    text = entity.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )

                // 第三层（按需状态行）：仅在有续读进度或复访次数时展示，普通单次记录保持极简两层
                val showProgress = entity.progress in 8..92
                val showVisits = entity.visitCount > 1
                if (showProgress || showVisits) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showProgress) {
                            ProgressIndicatorInline(percent = entity.progress)
                        }
                        if (showVisits) {
                            VisitBadge(count = entity.visitCount)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 为聚合纸卡内的首/中/尾条目绘制连续的 1dp 外轮廓（首条不画底边、中间条只画左右边、尾条不画顶边），
 * 避免相邻条之间出现双倍粗边界线。
 */
private fun Modifier.groupedCardBorder(
    position: GroupedCardPosition,
    baseShape: RoundedCornerShape,
    borderColor: Color
): Modifier = drawWithContent {
    drawContent()
    val strokePx = 1.dp.toPx()
    val half = strokePx / 2f
    val w = size.width
    val h = size.height
    when (position) {
        GroupedCardPosition.MIDDLE -> {
            drawLine(borderColor, Offset(half, 0f), Offset(half, h), strokeWidth = strokePx)
            drawLine(borderColor, Offset(w - half, 0f), Offset(w - half, h), strokeWidth = strokePx)
        }
        GroupedCardPosition.FIRST -> {
            val rTL = baseShape.topStart.toPx(size, this).coerceAtMost(minOf(w, h) / 2f)
            val rTR = baseShape.topEnd.toPx(size, this).coerceAtMost(minOf(w, h) / 2f)
            val path = Path().apply {
                moveTo(half, h)
                lineTo(half, rTL + half)
                if (rTL > 0f) {
                    arcTo(
                        rect = Rect(half, half, half + rTL * 2f, half + rTL * 2f),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                lineTo(w - rTR - half, half)
                if (rTR > 0f) {
                    arcTo(
                        rect = Rect(w - half - rTR * 2f, half, w - half, half + rTR * 2f),
                        startAngleDegrees = 270f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                lineTo(w - half, h)
            }
            drawPath(path, color = borderColor, style = Stroke(width = strokePx))
        }
        GroupedCardPosition.LAST -> {
            val rBL = baseShape.bottomStart.toPx(size, this).coerceAtMost(minOf(w, h) / 2f)
            val rBR = baseShape.bottomEnd.toPx(size, this).coerceAtMost(minOf(w, h) / 2f)
            val path = Path().apply {
                moveTo(w - half, 0f)
                lineTo(w - half, h - rBR - half)
                if (rBR > 0f) {
                    arcTo(
                        rect = Rect(w - half - rBR * 2f, h - half - rBR * 2f, w - half, h - half),
                        startAngleDegrees = 0f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                lineTo(rBL + half, h - half)
                if (rBL > 0f) {
                    arcTo(
                        rect = Rect(half, h - half - rBL * 2f, half + rBL * 2f, h - half),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                lineTo(half, 0f)
            }
            drawPath(path, color = borderColor, style = Stroke(width = strokePx))
        }
        GroupedCardPosition.SINGLE -> Unit
    }
}

@Composable
private fun MetaText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = AppText.caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun MetaDot() {
    Text(
        text = "·",
        style = AppText.caption,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

/** 轻量续读进度条 + 百分比文字（纸金强调）。 */
@Composable
private fun ProgressIndicatorInline(percent: Int) {
    val cs = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(cs.outlineVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((percent / 100f).coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(cs.tertiary)
            )
        }
        Text(
            text = stringResource(R.string.read_later_progress, percent),
            style = AppText.caption,
            fontWeight = FontWeight.SemiBold,
            color = cs.tertiary
        )
    }
}

/** 访问次数徽章:×N,强调色小字。 */
@Composable
private fun VisitBadge(count: Int) {
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = AppAlpha.badgeOverlay))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = "×$count",
            style = AppText.caption,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/**
 * 按 host 字符串哈希选三档强调色之一。
 * 同一站点始终同色,视觉上形成隐式分组。
 */
private fun hostAccent(
    host: String,
    cs: androidx.compose.material3.ColorScheme
): Pair<Color, Color> {
    val bucket = (host.hashCode() and 0x7fffffff) % 3
    return when (bucket) {
        0 -> cs.primary to cs.primary
        1 -> cs.secondary to cs.secondary
        else -> cs.tertiary to cs.tertiary
    }
}

/**
 * 按日分组时的行内时刻：近 1 小时保留相对时间，其余直接显示具体时刻（如 14:32），
 * 避免与「今天 / 昨天 / 日期」分组头语义重复。
 */
private fun formatTimeInDay(context: Context, visitedAtMillis: Long): String {
    val diff = System.currentTimeMillis() - visitedAtMillis
    val minutes = diff / 60_000L
    return when {
        minutes in 0..0 -> context.getString(R.string.time_just_now)
        minutes in 1..59 -> minutes.toInt().let {
            context.resources.getQuantityString(R.plurals.time_minutes_ago, it, it)
        }
        else -> SimpleDateFormat(
            context.getString(R.string.date_fmt_clock),
            Locale.getDefault()
        ).format(Date(visitedAtMillis))
    }
}

/**
 * 按域名分组时的行内日期时刻：今天/昨天配具体时刻，更早显示 MM-dd HH:mm。
 */
private fun formatDateTimeForHost(context: Context, visitedAtMillis: Long): String {
    val target = Calendar.getInstance().apply { timeInMillis = visitedAtMillis }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val clock = SimpleDateFormat(
        context.getString(R.string.date_fmt_clock),
        Locale.getDefault()
    ).format(Date(visitedAtMillis))

    return when {
        sameDay(target, today) -> "${context.getString(R.string.time_today)} $clock"
        sameDay(target, yesterday) -> "${context.getString(R.string.time_yesterday)} $clock"
        else -> SimpleDateFormat(
            context.getString(R.string.date_fmt_month_day_time_dash),
            Locale.getDefault()
        ).format(Date(visitedAtMillis))
    }
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
