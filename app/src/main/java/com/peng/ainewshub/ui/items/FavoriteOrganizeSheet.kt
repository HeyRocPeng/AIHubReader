package com.peng.ainewshub.ui.items

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.peng.ainewshub.R
import com.peng.ainewshub.data.prefs.AiConfig
import com.peng.ainewshub.data.prefs.AiConfigStore
import com.peng.ainewshub.data.repo.FavoriteAiSuggestRepository
import com.peng.ainewshub.data.repo.FavoriteAiSuggestion
import com.peng.ainewshub.data.repo.FavoritesRepository
import com.peng.ainewshub.data.repo.reconcileSuggestionWithVocabulary
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.components.AppBottomSheet
import com.peng.ainewshub.ui.components.AppDialog
import com.peng.ainewshub.ui.components.HairlineDivider
import com.peng.ainewshub.ui.components.functionalPageColor
import com.peng.ainewshub.ui.components.rememberHaptics
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import com.peng.ainewshub.ui.toUiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val MAX_RECOMMENDED_TAGS = 12

/**
 * 收藏归类与标签底部弹层 —— 全 App 唯一的单条收藏归类编辑面板。
 *
 * 复用场景：
 *  - 收藏页长按单条收藏卡片；
 *  - WebView / 稍后读收藏成功顶部轻提示点「归类」；
 *  - WebView 更多菜单「归类与标签」。
 *
 * 交互原则：点选分组、添加/移除标签均即刻落库生效，关闭即完成。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FavoriteOrganizeSheet(
    url: String,
    fallbackTitle: String,
    repo: FavoritesRepository,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()

    val favorite by remember(url) { repo.observeByUrl(url) }
        .collectAsStateWithLifecycle(initialValue = null)
    val groups by remember { repo.observeGroupsWithCount() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val activeTags by remember(url) { repo.observeTagsForUrl(url) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val allTagCounts by remember { repo.observeAllTagCounts() }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val aiConfigStore = remember(context) { AiConfigStore(context) }
    val aiConfig by aiConfigStore.configFlow.collectAsStateWithLifecycle(initialValue = AiConfig())
    val suggestRepo = remember(context) { FavoriteAiSuggestRepository(context) }
    val suggestLang = remember(context.resources.configuration) {
        val lang = context.resources.configuration.locales[0]?.language.orEmpty()
        if (lang.equals("en", ignoreCase = true)) "en" else "zh"
    }

    var newTagInput by rememberSaveable(url) { mutableStateOf("") }
    var showCreateGroupDialog by rememberSaveable(url) { mutableStateOf(false) }
    var aiSuggestion by remember(url) { mutableStateOf<FavoriteAiSuggestion?>(null) }
    var aiLoading by remember(url) { mutableStateOf(false) }
    var suggestJob by remember(url) { mutableStateOf<Job?>(null) }

    // 若本会话内曾为该文章生成过建议，先读取当前真实分组/标签快照，仅在仍有未采纳项时自动展开（零额外 token）
    LaunchedEffect(url, suggestLang, aiConfig.isReady) {
        if (!aiConfig.isReady || aiSuggestion != null) return@LaunchedEffect
        val latestFavorite = repo.observeByUrl(url).first()
        val latestGroups = repo.observeGroupsWithCount().first()
        val latestAllTags = repo.observeAllTagCounts().first()
        val latestActiveTags = repo.observeTagsForUrl(url).first()
        val cached = suggestRepo.getCached(
            url = url,
            lang = suggestLang,
            existingGroups = latestGroups.map { it.name },
            existingTags = latestAllTags.map { it.tag },
            activeTags = latestActiveTags
        ) ?: return@LaunchedEffect
        val latestGroupName = latestGroups.firstOrNull { it.id == latestFavorite?.groupId }?.name
        val hasPendingGroup = cached.groupName != null &&
            (latestGroupName == null || !latestGroupName.equals(cached.groupName, ignoreCase = true))
        if (hasPendingGroup || cached.tags.isNotEmpty()) {
            aiSuggestion = cached
        }
    }

    val reconciledSuggestion = remember(aiSuggestion, groups, allTagCounts, activeTags) {
        aiSuggestion?.let {
            reconcileSuggestionWithVocabulary(
                suggestion = it,
                existingGroups = groups.map { g -> g.name },
                existingTags = allTagCounts.map { t -> t.tag },
                activeTags = activeTags
            )
        }
    }

    val currentGroupId = favorite?.groupId
    val currentGroupName = remember(currentGroupId, groups) {
        groups.firstOrNull { it.id == currentGroupId }?.name
    }
    val latestCurrentGroupName by rememberUpdatedState(currentGroupName)
    val pendingGroupName = reconciledSuggestion?.groupName?.takeIf { suggested ->
        currentGroupName == null || !currentGroupName.equals(suggested, ignoreCase = true)
    }
    val pendingGroupIsNew = reconciledSuggestion?.isNewGroup == true && pendingGroupName != null
    val pendingTags = reconciledSuggestion?.tags.orEmpty()
    val hasPendingSuggestion = pendingGroupName != null || pendingTags.isNotEmpty()

    val applySuggestedGroup: suspend (String) -> Unit = { targetName ->
        val existing = groups.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
        if (existing != null) {
            repo.setGroup(url, existing.id)
        } else {
            val created = repo.createGroup(targetName)
            if (created != null) {
                repo.setGroup(url, created.id)
            } else {
                // 分组快照滞后导致重名创建返回 null 时，回退查询最新分组列表并绑定
                val fallback = repo.observeGroupsWithCount().first().firstOrNull {
                    it.name.equals(targetName, ignoreCase = true)
                }
                if (fallback != null) repo.setGroup(url, fallback.id)
            }
        }
    }

    val triggerAiSuggest: (Boolean) -> Unit = { forceRefresh ->
        if (aiLoading) {
            suggestJob?.cancel()
            suggestJob = null
            aiLoading = false
        } else {
            val effectiveTitle = favorite?.title?.ifBlank { fallbackTitle } ?: fallbackTitle
            val existingGroupNames = groups.map { it.name }
            val existingTagNames = allTagCounts.map { it.tag }
            val currentActiveTags = activeTags
            aiLoading = true
            suggestJob = scope.launch {
                try {
                    val result = suggestRepo.suggest(
                        url = url,
                        title = effectiveTitle,
                        source = favorite?.source,
                        lang = suggestLang,
                        existingGroups = existingGroupNames,
                        existingTags = existingTagNames,
                        activeTags = currentActiveTags,
                        config = aiConfig,
                        forceRefresh = forceRefresh
                    )
                    result.onSuccess { suggestion ->
                        aiSuggestion = suggestion
                        haptics.tick()
                        val latestGroup = latestCurrentGroupName
                        val hasGroupDelta = suggestion.groupName != null &&
                            (latestGroup == null || !latestGroup.equals(suggestion.groupName, ignoreCase = true))
                        if (!hasGroupDelta && suggestion.tags.isEmpty()) {
                            UiToasts.show(context.getString(R.string.favorites_ai_suggest_empty))
                        }
                    }.onFailure { err ->
                        if (err !is CancellationException) {
                            UiToasts.show(err.toUiError(context).message)
                        }
                    }
                } finally {
                    aiLoading = false
                    suggestJob = null
                }
            }
        }
    }

    val recommendedTags = remember(allTagCounts, activeTags) {
        val activeLower = activeTags.map { it.lowercase() }.toSet()
        allTagCounts
            .filter { it.tag.lowercase() !in activeLower }
            .take(MAX_RECOMMENDED_TAGS)
    }

    val submitTag: () -> Unit = {
        val raw = newTagInput
        if (raw.isNotBlank()) {
            scope.launch {
                val added = repo.addTag(url, raw)
                if (added) {
                    haptics.tick()
                    newTagInput = ""
                } else {
                    val normalized = FavoritesRepository.normalizeTag(raw)
                    if (normalized.isNotEmpty()) {
                        UiToasts.show(context.getString(R.string.favorites_tag_exists))
                    }
                    newTagInput = ""
                }
            }
        }
    }

    if (showCreateGroupDialog) {
        FavoriteGroupNameDialog(
            title = stringResource(R.string.favorites_group_create_title),
            initialName = "",
            confirmText = stringResource(R.string.favorites_group_create_confirm),
            onDismiss = { showCreateGroupDialog = false },
            onConfirm = { name ->
                scope.launch {
                    val created = repo.createGroup(name)
                    if (created != null) {
                        repo.setGroup(url, created.id)
                        haptics.tick()
                        showCreateGroupDialog = false
                    } else {
                        UiToasts.show(context.getString(R.string.favorites_group_duplicate))
                    }
                }
            }
        )
    }

    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
        ) {
            // 顶部标题 + AI 建议（按需） + 完成
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.favorites_organize_title),
                    style = AppText.titleItem,
                    color = cs.onSurface
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (aiConfig.isReady && aiSuggestion == null) {
                        AiSuggestTriggerChip(
                            loading = aiLoading,
                            onClick = { triggerAiSuggest(true) }
                        )
                    }
                    Text(
                        text = stringResource(R.string.favorites_organize_done),
                        style = AppText.body,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = favorite?.title?.ifBlank { fallbackTitle } ?: fallbackTitle,
                style = AppText.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(12.dp))
            HairlineDivider()

            // AI 建议纸卡（仅触发后展示，浅暗同构轻暖纸卡）
            AnimatedVisibility(
                visible = aiConfig.isReady && reconciledSuggestion != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column {
                    Spacer(Modifier.height(14.dp))
                    AiSuggestionCard(
                        pendingGroupName = pendingGroupName,
                        pendingGroupIsNew = pendingGroupIsNew,
                        pendingTags = pendingTags,
                        loading = aiLoading,
                        onApplyGroup = { name ->
                            haptics.tick()
                            scope.launch { applySuggestedGroup(name) }
                        },
                        onApplyTag = { tag ->
                            haptics.tick()
                            scope.launch { repo.addTag(url, tag) }
                        },
                        onApplyAll = if (hasPendingSuggestion) {
                            {
                                haptics.tick()
                                val groupToApply = pendingGroupName
                                val tagsToApply = pendingTags
                                scope.launch {
                                    if (groupToApply != null) applySuggestedGroup(groupToApply)
                                    tagsToApply.forEach { repo.addTag(url, it) }
                                }
                            }
                        } else null,
                        onRefresh = { triggerAiSuggest(true) }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 分组区（单选）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.favorites_section_group),
                    style = AppText.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.favorites_single_select_hint),
                    style = AppText.caption,
                    color = cs.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetGroupChip(
                    label = stringResource(R.string.favorites_group_ungrouped),
                    selected = currentGroupId == null,
                    onClick = {
                        haptics.tick()
                        scope.launch { repo.setGroup(url, null) }
                    }
                )
                groups.forEach { group ->
                    SheetGroupChip(
                        label = group.name,
                        selected = currentGroupId == group.id,
                        onClick = {
                            haptics.tick()
                            scope.launch { repo.setGroup(url, group.id) }
                        }
                    )
                }
                // + 新建分组
                Surface(
                    onClick = { showCreateGroupDialog = true },
                    shape = MaterialTheme.shapes.small,
                    color = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    tonalElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.favorites_group_new_short),
                            style = AppText.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // 标签区（多选 + 即时输入）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.favorites_section_tags),
                    style = AppText.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.favorites_multi_select_hint),
                    style = AppText.caption,
                    color = cs.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))

            // 标签输入行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(functionalPageColor())
                        .border(1.dp, cs.outlineVariant, MaterialTheme.shapes.small)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = newTagInput,
                        onValueChange = { if (it.length <= FavoritesRepository.MAX_NAME_LENGTH + 1) newTagInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = cs.onSurface,
                            fontSize = AppText.bodySmall.fontSize,
                            lineHeight = AppText.bodySmall.lineHeight
                        ),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitTag() }),
                        decorationBox = { inner ->
                            if (newTagInput.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.favorites_tag_input_hint),
                                    style = AppText.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            inner()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Surface(
                    onClick = submitTag,
                    enabled = newTagInput.isNotBlank(),
                    shape = MaterialTheme.shapes.small,
                    color = if (newTagInput.isNotBlank()) cs.onSurface else cs.surfaceContainer,
                    contentColor = if (newTagInput.isNotBlank()) cs.surface else cs.onSurfaceVariant,
                    tonalElevation = 0.dp
                ) {
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.favorites_tag_add),
                            style = AppText.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 已选标签
            if (activeTags.isEmpty()) {
                Text(
                    text = stringResource(R.string.favorites_tags_empty_hint),
                    style = AppText.caption,
                    color = cs.onSurfaceVariant
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    activeTags.forEach { tag ->
                        Surface(
                            onClick = {
                                haptics.tick()
                                scope.launch { repo.removeTag(url, tag) }
                            },
                            shape = MaterialTheme.shapes.small,
                            color = cs.primary.copy(alpha = AppAlpha.badgeOverlay),
                            border = BorderStroke(1.dp, cs.primary.copy(alpha = AppAlpha.badgeOutline)),
                            tonalElevation = 0.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "#$tag",
                                    style = AppText.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.primary
                                )
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.favorites_tag_remove_cd),
                                    tint = cs.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 高频历史标签推荐
            if (recommendedTags.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.favorites_tags_recommend_hint),
                    style = AppText.caption,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recommendedTags.forEach { item ->
                        Surface(
                            onClick = {
                                haptics.tick()
                                scope.launch { repo.addTag(url, item.tag) }
                            },
                            shape = MaterialTheme.shapes.small,
                            color = functionalPageColor(),
                            border = BorderStroke(1.dp, cs.outlineVariant),
                            tonalElevation = 0.dp
                        ) {
                            Text(
                                text = "+ #${item.tag}",
                                style = AppText.bodySmall,
                                color = cs.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSuggestTriggerChip(
    loading: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant),
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = cs.primary
                )
                Text(
                    text = stringResource(R.string.favorites_ai_suggest_loading),
                    style = AppText.caption,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurfaceVariant
                )
            } else {
                Text(
                    text = stringResource(R.string.favorites_ai_suggest_action),
                    style = AppText.caption,
                    fontWeight = FontWeight.Medium,
                    color = cs.primary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiSuggestionCard(
    pendingGroupName: String?,
    pendingGroupIsNew: Boolean,
    pendingTags: List<String>,
    loading: Boolean,
    onApplyGroup: (String) -> Unit,
    onApplyTag: (String) -> Unit,
    onApplyAll: (() -> Unit)?,
    onRefresh: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant),
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.favorites_ai_suggest_title),
                    style = AppText.caption,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onApplyAll != null && !loading) {
                        Text(
                            text = stringResource(R.string.favorites_ai_suggest_apply_all),
                            style = AppText.caption,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.small)
                                .clickable(onClick = onApplyAll)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onRefresh),
                        contentAlignment = Alignment.Center
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.6.dp,
                                color = cs.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.favorites_ai_suggest_refresh_cd),
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (pendingGroupName == null && pendingTags.isEmpty()) {
                Text(
                    text = stringResource(R.string.favorites_ai_suggest_applied_all),
                    style = AppText.caption,
                    color = cs.onSurfaceVariant
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (pendingGroupName != null) {
                        val chipText = if (pendingGroupIsNew) {
                            stringResource(R.string.favorites_ai_suggest_new_group_chip, pendingGroupName)
                        } else {
                            stringResource(R.string.favorites_ai_suggest_group_chip, pendingGroupName)
                        }
                        Surface(
                            onClick = { onApplyGroup(pendingGroupName) },
                            shape = MaterialTheme.shapes.small,
                            color = cs.primary.copy(alpha = AppAlpha.badgeOverlay),
                            border = BorderStroke(1.dp, cs.primary.copy(alpha = AppAlpha.badgeOutline)),
                            tonalElevation = 0.dp
                        ) {
                            Text(
                                text = chipText,
                                style = AppText.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = cs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                    pendingTags.forEach { tag ->
                        Surface(
                            onClick = { onApplyTag(tag) },
                            shape = MaterialTheme.shapes.small,
                            color = functionalPageColor(),
                            border = BorderStroke(1.dp, cs.outlineVariant),
                            tonalElevation = 0.dp
                        ) {
                            Text(
                                text = "+ #$tag",
                                style = AppText.bodySmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetGroupChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (selected) cs.onSurface else functionalPageColor(),
        contentColor = if (selected) cs.surface else cs.onSurface,
        border = if (selected) null else BorderStroke(1.dp, cs.outlineVariant),
        tonalElevation = 0.dp
    ) {
        Text(
            text = label,
            style = AppText.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

/**
 * 新建 / 重命名分组共用弹窗。
 */
@Composable
fun FavoriteGroupNameDialog(
    title: String,
    initialName: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var name by rememberSaveable(title, initialName) { mutableStateOf(initialName) }
    val trimmed = FavoritesRepository.normalizeGroupName(name)

    AppDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmText = confirmText,
        onConfirm = { if (trimmed.isNotEmpty()) onConfirm(trimmed) },
        confirmEnabled = trimmed.isNotEmpty(),
        dismissText = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(MaterialTheme.shapes.small)
                .background(functionalPageColor())
                .border(1.dp, cs.outlineVariant, MaterialTheme.shapes.small)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = name,
                onValueChange = { if (it.length <= FavoritesRepository.MAX_NAME_LENGTH) name = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = cs.onSurface,
                    fontSize = AppText.body.fontSize,
                    lineHeight = AppText.body.lineHeight
                ),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (trimmed.isNotEmpty()) onConfirm(trimmed) }
                ),
                decorationBox = { inner ->
                    if (name.isEmpty()) {
                        Text(
                            text = stringResource(R.string.favorites_group_name_hint),
                            style = AppText.body,
                            color = cs.onSurfaceVariant
                        )
                    }
                    inner()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
