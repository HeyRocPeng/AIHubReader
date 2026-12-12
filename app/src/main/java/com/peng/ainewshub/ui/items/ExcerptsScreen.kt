package com.peng.ainewshub.ui.items

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var activeExcerptId by remember { mutableStateOf<Long?>(null) }
    var shareTarget by remember { mutableStateOf<ArticleExcerptEntity?>(null) }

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
            AppTopBar(
                title = stringResource(R.string.excerpts_page_title),
                titleFontSize = AppTopBarDefaults.secondaryTitleFontSize,
                subtitle = if (count > 0) {
                    pluralStringResource(R.plurals.excerpts_count_subtitle, count, count)
                } else null,
                navigationIcon = { TopBarBackButton(onClick = onBack) },
                actions = {
                    if (count > 0) {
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (count > 0) {
                ExcerptFilterBar(
                    query = filterQuery,
                    onQueryChange = { filterQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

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
                    contentPadding = PaddingValues(top = 2.dp, bottom = 28.dp)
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
private fun ExcerptFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(functionalCardColor())
            .border(0.6.dp, cs.outlineVariant, CircleShape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.excerpts_filter_placeholder),
                    style = AppText.bodySmall,
                    color = cs.onSurfaceVariant.copy(alpha = AppAlpha.chipOverlay)
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = AppText.bodySmall.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.primary),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.items_clear),
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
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
