package com.peng.ainewshub.ui.items

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.peng.ainewshub.R
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.repo.ArticleExcerptRepository
import com.peng.ainewshub.ui.EmptyState
import com.peng.ainewshub.ui.ExcerptsViewModel
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.anim.Motion
import com.peng.ainewshub.ui.components.AppDialog
import com.peng.ainewshub.ui.components.AppTopBar
import com.peng.ainewshub.ui.components.AppTopBarDefaults
import com.peng.ainewshub.ui.components.DampedSwipeActionBox
import com.peng.ainewshub.ui.components.TopBarBackButton
import com.peng.ainewshub.ui.components.TopBarIconButton
import com.peng.ainewshub.ui.components.copyToClipboard
import com.peng.ainewshub.ui.components.functionalCardColor
import com.peng.ainewshub.ui.components.functionalPageColor
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import com.peng.ainewshub.ui.webview.ExcerptDetailSheet
import com.peng.ainewshub.ui.webview.ShareSheet
import com.peng.ainewshub.ui.webview.formatQuoteText
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 摘录列表页 —— 集中回顾、检索与管理用户在阅读时保存的句段摘录与想法。
 *
 * 支持实时检索、左滑删除（带撤销）、点击展开 [ExcerptDetailSheet] 编辑想法 / 复用 [ShareSheet]
 * 生成摘录卡片 / 复制引用 / 打开原文。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExcerptsScreen(
    repo: ArticleExcerptRepository,
    darkTheme: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String, String, String?) -> Unit,
    listState: LazyListState,
    vm: ExcerptsViewModel = viewModel(
        key = "article_excerpts",
        factory = ExcerptsViewModel.Factory(repo)
    )
) {
    val excerpts by vm.excerpts.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val hasMore by vm.hasMore.collectAsStateWithLifecycle()

    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var activeExcerptId by remember { mutableStateOf<Long?>(null) }
    var shareTarget by remember { mutableStateOf<ArticleExcerptEntity?>(null) }

    val showSearchBar = searchExpanded || filterQuery.isNotEmpty()
    val closeSearch = {
        searchExpanded = false
        if (filterQuery.isNotEmpty()) filterQuery = ""
    }
    BackHandler(enabled = showSearchBar, onBack = closeSearch)

    val filtered = remember(excerpts, filterQuery) {
        val q = filterQuery.trim().lowercase()
        if (q.isEmpty()) excerpts
        else excerpts.filter { e ->
            e.quote.lowercase().contains(q) ||
                e.note.lowercase().contains(q) ||
                e.title.lowercase().contains(q) ||
                e.host.lowercase().contains(q) ||
                (e.source?.lowercase()?.contains(q) == true)
        }
    }
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme

    if (showClearDialog) {
        AppDialog(
            onDismissRequest = { showClearDialog = false },
            title = stringResource(R.string.excerpts_clear_dialog_title),
            confirmText = stringResource(R.string.items_clear),
            onConfirm = {
                vm.clearAll()
                searchExpanded = false
                filterQuery = ""
                showClearDialog = false
            },
            dismissText = stringResource(R.string.common_cancel),
            onDismiss = { showClearDialog = false },
            destructive = true
        ) {
            Text(
                text = pluralStringResource(R.plurals.excerpts_clear_dialog_message, count, count),
                style = AppText.body,
                color = cs.onSurfaceVariant
            )
        }
    }

    val activeExcerpt = activeExcerptId?.let { id -> excerpts.firstOrNull { it.id == id } }
    if (activeExcerpt != null) {
        ExcerptDetailSheet(
            excerpt = activeExcerpt,
            onDismiss = { activeExcerptId = null },
            onSaveNote = { newNote ->
                vm.updateNote(activeExcerpt.id, newNote)
                UiToasts.show(context.getString(R.string.excerpt_toast_note_saved))
            },
            onShareCard = {
                val target = activeExcerpt
                activeExcerptId = null
                shareTarget = target
            },
            onCopyQuote = {
                copyToClipboard(
                    context,
                    formatQuoteText(activeExcerpt.quote, activeExcerpt.title, activeExcerpt.url)
                )
            },
            onOpenOriginal = {
                val target = activeExcerpt
                activeExcerptId = null
                onOpenUrl(target.url, target.title, target.source)
            },
            onDelete = {
                val deleted = activeExcerpt
                activeExcerptId = null
                vm.delete(deleted.id)
                UiToasts.show(
                    context.getString(R.string.excerpt_toast_deleted),
                    context.getString(R.string.history_undo)
                ) {
                    vm.restore(deleted)
                }
            }
        )
    }

    shareTarget?.let { item ->
        ShareSheet(
            title = item.title,
            url = item.url,
            source = item.source,
            excerpt = null,
            initialDarkCard = darkTheme,
            onDismiss = { shareTarget = null },
            quote = item.quote
        )
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 4
        }
    }
    LaunchedEffect(shouldLoadMore, hasMore) {
        if (shouldLoadMore && hasMore) vm.loadMore()
    }

    Scaffold(
        containerColor = functionalPageColor(),
        topBar = {
            Box {
                // 统一 0..1 物理进度驱动整组顶栏微动效：与收藏页一致，底层 TopAppBar 槽位零重排抖动
                val searchProgress by animateFloatAsState(
                    targetValue = if (showSearchBar) 1f else 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Motion.SPRING_STIFFNESS
                    ),
                    label = "excerptsTopBarSearchProgress"
                )
                val titleAlpha = (1f - searchProgress * 1.6f).coerceIn(0f, 1f)
                val actionsAlpha = (1f - searchProgress * 2.2f).coerceIn(0f, 1f)
                val navBackAlpha = (1f - searchProgress).coerceIn(0f, 1f)

                AppTopBar(
                    title = stringResource(R.string.excerpts_page_title),
                    titleFontSize = AppTopBarDefaults.secondaryTitleFontSize,
                    navigationIcon = {
                        TopBarBackButton(
                            onClick = onBack,
                            modifier = Modifier.graphicsLayer {
                                alpha = navBackAlpha
                                rotationZ = -45f * searchProgress
                            }
                        )
                    },
                    titleContent = {
                        Column(
                            modifier = Modifier.graphicsLayer {
                                alpha = titleAlpha
                                translationX = -16.dp.toPx() * searchProgress
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.excerpts_page_title),
                                style = AppText.titleSection,
                                fontSize = AppTopBarDefaults.secondaryTitleFontSize,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (count > 0) {
                                Text(
                                    text = pluralStringResource(R.plurals.excerpts_count_subtitle, count, count),
                                    style = AppText.caption,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        if (count > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.graphicsLayer {
                                    alpha = actionsAlpha
                                    val s = 1f - 0.12f * searchProgress
                                    scaleX = s
                                    scaleY = s
                                }
                            ) {
                                TopBarIconButton(
                                    onClick = { searchExpanded = true },
                                    icon = Icons.Outlined.Search,
                                    contentDescription = stringResource(R.string.common_search)
                                )
                                TopBarIconButton(
                                    onClick = { showClearDialog = true },
                                    icon = Icons.Outlined.DeleteOutline,
                                    contentDescription = stringResource(R.string.items_clear)
                                )
                            }
                        }
                    }
                )

                // 顶栏搜索叠加层：胶囊从右侧 34dp 圆钮平滑向左展开铺满，左上角 ← 原地旋变为 ✕
                if (showSearchBar || searchProgress > 0.01f) {
                    Row(
                        modifier = Modifier
                            .matchParentSize()
                            .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                            .height(64.dp)
                            .then(
                                if (showSearchBar) {
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {}
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(start = 4.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TopBarIconButton(
                            onClick = closeSearch,
                            icon = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.common_cancel),
                            modifier = Modifier.graphicsLayer {
                                alpha = searchProgress
                                rotationZ = 45f * (1f - searchProgress)
                            }
                        )
                        Spacer(Modifier.width(4.dp))
                        ExcerptsTopBarSearchField(
                            query = filterQuery,
                            autoFocus = searchExpanded && filterQuery.isEmpty(),
                            expandProgress = searchProgress,
                            onQueryChange = { filterQuery = it },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (count == 0) {
                EmptyState(
                    title = stringResource(R.string.excerpts_empty_title),
                    subtitle = stringResource(R.string.excerpts_empty_hint)
                )
            } else if (filtered.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.excerpts_filter_empty)
                )
            } else {
                val dateFormat = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)
                ) {
                    items(filtered, key = { it.id }) { item ->
                        ExcerptSwipeRow(
                            item = item,
                            formattedTime = dateFormat.format(Date(item.createdAt)),
                            onClick = { activeExcerptId = item.id },
                            onRequestDelete = {
                                vm.delete(item.id)
                                UiToasts.show(
                                    context.getString(R.string.excerpt_toast_deleted),
                                    context.getString(R.string.history_undo)
                                ) {
                                    vm.restore(item)
                                }
                            },
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(Motion.SHORT),
                                fadeOutSpec = tween(Motion.SHORT),
                                placementSpec = spring()
                            )
                        )
                    }

                    if (hasMore) {
                        item(key = "loading_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExcerptsTopBarSearchField(
    query: String,
    autoFocus: Boolean,
    expandProgress: Float,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            // 等展开动画过半再唤起键盘，避免 IME 弹出与胶囊展开抢帧
            delay(Motion.SHORT.toLong())
            focusRequester.requestFocus()
        }
    }
    val pillAlpha = (expandProgress * 4f).coerceIn(0f, 1f)
    val contentAlpha = ((expandProgress - 0.35f) / 0.65f).coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = modifier.height(34.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        val fullWidth = maxWidth
        val currentWidth = lerp(34.dp, fullWidth, expandProgress).coerceAtMost(fullWidth)
        Box(
            modifier = Modifier
                .width(currentWidth)
                .height(34.dp)
                .graphicsLayer { alpha = pillAlpha }
                .clip(CircleShape)
                .background(cs.surfaceContainerLow)
                .border(0.8.dp, cs.outlineVariant, CircleShape),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier
                    .requiredWidth(fullWidth)
                    .fillMaxHeight()
                    .graphicsLayer { alpha = contentAlpha }
                    .padding(start = 12.dp, end = if (query.isNotEmpty()) 2.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = cs.onSurface,
                        fontSize = AppText.bodySmall.fontSize,
                        lineHeight = AppText.bodySmall.lineHeight
                    ),
                    cursorBrush = SolidColor(cs.primary),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.excerpts_filter_placeholder),
                                    style = AppText.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                )
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = androidx.compose.material3.ripple(),
                                onClick = { onQueryChange("") }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "×",
                            style = AppText.body,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExcerptSwipeRow(
    item: ArticleExcerptEntity,
    formattedTime: String,
    onClick: () -> Unit,
    onRequestDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    DampedSwipeActionBox(
        actionLabel = stringResource(R.string.history_delete),
        activeContainerColor = cs.errorContainer,
        activeContentColor = cs.onErrorContainer,
        onTrigger = onRequestDelete,
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .border(BorderStroke(1.dp, cs.outlineVariant), MaterialTheme.shapes.medium)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(functionalCardColor())
                .clickable(onClick = onClick)
                .padding(horizontal = 15.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .width(3.dp)
                        .height(20.dp)
                        .clip(CircleShape)
                        .background(cs.primary.copy(alpha = AppAlpha.primaryEmphasis))
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = item.quote,
                    style = AppText.body,
                    color = cs.onSurface,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            if (item.note.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = item.note,
                    style = AppText.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 13.dp)
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val origin = buildString {
                    append(item.title)
                    val site = item.source?.takeIf { it.isNotBlank() } ?: item.host
                    if (site.isNotBlank()) {
                        append(" · ")
                        append(site)
                    }
                }
                Text(
                    text = origin,
                    style = AppText.caption,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formattedTime,
                    style = AppText.caption,
                    color = cs.onSurfaceVariant.copy(alpha = AppAlpha.primaryEmphasis)
                )
            }
        }
    }
}
