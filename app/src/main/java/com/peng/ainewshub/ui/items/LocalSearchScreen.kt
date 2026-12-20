package com.peng.ainewshub.ui.items

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.peng.ainewshub.R
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.prefs.SettingsStore
import com.peng.ainewshub.data.repo.ArticleExcerptRepository
import com.peng.ainewshub.data.repo.LocalSearchRepository
import com.peng.ainewshub.data.repo.LocalSearchResults
import com.peng.ainewshub.data.repo.LocalSearchScope
import com.peng.ainewshub.data.repo.PersonalSearchHit
import com.peng.ainewshub.data.repo.formatSummaryForCopy
import com.peng.ainewshub.data.repo.toArticleSummary
import com.peng.ainewshub.ui.EmptyState
import com.peng.ainewshub.ui.LocalSearchViewModel
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.anim.sharedSearchBounds
import com.peng.ainewshub.ui.anim.sharedSearchIcon
import com.peng.ainewshub.ui.components.AppCard
import com.peng.ainewshub.ui.components.AppDialog
import com.peng.ainewshub.ui.components.LocalFeedQuickAction
import com.peng.ainewshub.ui.components.SectionHeader
import com.peng.ainewshub.ui.components.TopBarBackButton
import com.peng.ainewshub.ui.components.copyToClipboard
import com.peng.ainewshub.ui.components.functionalCardColor
import com.peng.ainewshub.ui.components.functionalPageColor
import com.peng.ainewshub.ui.components.rememberReadUrls
import com.peng.ainewshub.ui.components.setInternalClipboardText
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import com.peng.ainewshub.ui.trends.TrendsState
import com.peng.ainewshub.ui.trends.TrendsViewModel
import com.peng.ainewshub.ui.webview.AiSummarySheet
import com.peng.ainewshub.ui.webview.AiSummaryUiState
import com.peng.ainewshub.ui.webview.ExcerptDetailSheet
import com.peng.ainewshub.ui.webview.ShareSheet
import com.peng.ainewshub.ui.webview.formatQuoteText
import kotlinx.coroutines.launch

/**
 * 本地统一搜索页（独立二级页，今天页浮动块与热词/词云带词进入）——
 * 一次检索同时覆盖设备内 Room 的 4 类个人资产（收藏 / 稍后读 / 摘录 / AI 总结）
 * 与 8 源资讯归档（[com.peng.ainewshub.data.repo.SearchIndexRepository]）。
 *
 * 行为：
 *  - 输入 ≥2 字 150ms 防抖后全库检索（显式提交 / 带词进入 0ms 立即生效）
 *  - 顶部单层类目胶囊按需显隐（仅命中 ≥2 个类目时出现），不叠双排筛选条
 *  - 「全部」视图分两段：「我的内容」（默认最多展示 5 条 + 就地展开）优先于「资讯归档」
 *    （同 URL 已命中收藏/稍后读时在「全部」下自动去重，切到「资讯」单类时仍完整可见）
 *  - 收藏 / 稍后读 / 资讯点击直达内置 WebView；摘录与 AI 总结直接弹层复看（支持就地编辑、
 *    复制、分享卡与打开原文）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalSearchScreen(
    initialQuery: String = "",
    excerptRepo: ArticleExcerptRepository,
    darkTheme: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String, String, String?) -> Unit,
    onOpenTrends: () -> Unit,
    listState: LazyListState,
    /** 入场转场落位后再自动聚焦输入框，避免软键盘动画与共享搜索容器展开抢帧。 */
    enterSettled: Boolean = true,
    searchRepo: LocalSearchRepository? = null
) {
    val context = LocalContext.current
    val resolvedSearchRepo = remember(context, searchRepo) {
        searchRepo ?: LocalSearchRepository(context)
    }
    val vm: LocalSearchViewModel = viewModel(
        key = "local_search:$initialQuery",
        factory = LocalSearchViewModel.Factory(resolvedSearchRepo, excerptRepo, initialQuery)
    )

    var text by rememberSaveable { mutableStateOf(initialQuery) }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    // 仅空词首次进入自动弹键盘：带初始词进入或从结果页/转屏返回时不打扰浏览
    var hasAutoFocused by rememberSaveable { mutableStateOf(initialQuery.isNotBlank()) }
    LaunchedEffect(enterSettled) {
        if (enterSettled && !hasAutoFocused && text.isEmpty()) {
            hasAutoFocused = true
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    // 恢复 rememberSaveable 中的文本（如配置变更或返回本页）时与 ViewModel 保持一致
    LaunchedEffect(Unit) {
        if (text.trim() != vm.activeQuery.value) {
            vm.submitQueryImmediate(text)
        }
    }

    val query by vm.activeQuery.collectAsStateWithLifecycle()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val results = uiState.results

    // 单层类目筛选（查询词变化时自动复位）
    var selectedScopeName by rememberSaveable(query) { mutableStateOf(LocalSearchScope.ALL.name) }
    val selectedScope = remember(selectedScopeName) {
        runCatching { LocalSearchScope.valueOf(selectedScopeName) }.getOrDefault(LocalSearchScope.ALL)
    }
    // 资讯单类下的 8 源子筛选（仅在 NEWS 范围展示，避免「全部」下叠双排胶囊）
    var selectedNewsSource by rememberSaveable(query) { mutableStateOf<String?>(null) }
    // 「全部」视图里「我的内容」是否已展开全量
    var personalExpanded by rememberSaveable(query) { mutableStateOf(false) }

    // 若当前选中的细类因删除摘录等操作变为空，自动回退到「全部」
    val effectiveScope = remember(selectedScope, results) {
        if (selectedScope == LocalSearchScope.ALL || results.countFor(selectedScope) > 0) {
            selectedScope
        } else {
            LocalSearchScope.ALL
        }
    }

    // 有命中的细类列表（决定顶部胶囊显隐）
    val nonEmptyScopes = remember(results) {
        buildList {
            if (results.favorites.isNotEmpty()) add(LocalSearchScope.FAVORITES to results.favorites.size)
            if (results.readLater.isNotEmpty()) add(LocalSearchScope.READ_LATER to results.readLater.size)
            if (results.excerpts.isNotEmpty()) add(LocalSearchScope.EXCERPTS to results.excerpts.size)
            if (results.summaries.isNotEmpty()) add(LocalSearchScope.SUMMARIES to results.summaries.size)
            if (results.news.isNotEmpty()) add(LocalSearchScope.NEWS to results.news.size)
        }
    }

    val newsSourceCounts = remember(results.news) {
        results.news.groupingBy { it.source }.eachCount()
            .entries.sortedByDescending { it.value }
    }
    val filteredNews = remember(results.news, selectedNewsSource) {
        val src = selectedNewsSource
        if (src == null) results.news else results.news.filter { it.source == src }
    }

    // 弹层状态：摘录复看/编辑、摘录分享卡、AI 总结复看
    var activeExcerptId by remember { mutableStateOf<Long?>(null) }
    var shareExcerptTarget by remember { mutableStateOf<ArticleExcerptEntity?>(null) }
    var activeSummaryKey by remember { mutableStateOf<Pair<String, String>?>(null) }

    val activeExcerpt = activeExcerptId?.let { id -> results.excerpts.firstOrNull { it.id == id } }
    if (activeExcerpt != null) {
        ExcerptDetailSheet(
            excerpt = activeExcerpt,
            onDismiss = { activeExcerptId = null },
            onSaveNote = { newNote ->
                vm.updateExcerptNote(activeExcerpt.id, newNote)
                UiToasts.show(context.getString(R.string.excerpt_toast_note_saved))
            },
            onShareCard = {
                val target = activeExcerpt
                activeExcerptId = null
                shareExcerptTarget = target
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
                vm.deleteExcerpt(deleted.id)
                UiToasts.show(
                    context.getString(R.string.excerpt_toast_deleted),
                    context.getString(R.string.history_undo)
                ) {
                    vm.restoreExcerpt(deleted)
                }
            }
        )
    }

    shareExcerptTarget?.let { item ->
        ShareSheet(
            title = item.title,
            url = item.url,
            source = item.source,
            excerpt = null,
            initialDarkCard = darkTheme,
            onDismiss = { shareExcerptTarget = null },
            quote = item.quote
        )
    }

    val activeSummaryEntity = activeSummaryKey?.let { (cleanUrl, lang) ->
        results.summaries.firstOrNull {
            it.entity.cleanUrl == cleanUrl && it.entity.lang == lang
        }?.entity
    }
    if (activeSummaryEntity != null) {
        val summary = remember(activeSummaryEntity) {
            activeSummaryEntity.toArticleSummary(fromCache = true)
        }
        AiSummarySheet(
            title = activeSummaryEntity.title,
            host = activeSummaryEntity.host,
            state = AiSummaryUiState.Success(summary),
            onDismiss = { activeSummaryKey = null },
            onCopy = { s ->
                val formatted = formatSummaryForCopy(
                    title = activeSummaryEntity.title,
                    url = activeSummaryEntity.url,
                    summary = s,
                    isEnglish = activeSummaryEntity.lang.startsWith("en", ignoreCase = true)
                )
                if (setInternalClipboardText(context, "ai_summary", formatted)) {
                    UiToasts.show(context.getString(R.string.common_copied))
                }
            },
            onOpenOriginal = {
                val target = activeSummaryEntity
                activeSummaryKey = null
                onOpenUrl(target.url, target.title, target.source)
            }
        )
    }

    // 已读判定：与各列表共用同一来源（浏览历史 URL 集合）
    val readUrls = rememberReadUrls()

    // 热词栏：与热词页共用同一个 TrendsViewModel
    val trendsVm: TrendsViewModel = viewModel()
    val trendsState by trendsVm.state.collectAsStateWithLifecycle()
    val hotTerms = (trendsState as? TrendsState.Success)
        ?.digest?.keywords.orEmpty()
        .take(HOT_TERMS_IN_SEARCH)
        .map { it.display }

    // 搜索历史（display_prefs 持久化，最近 10 条）
    val settingsStore = remember { SettingsStore(context) }
    val searchHistory by settingsStore.searchHistoryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var showClearHistoryDialog by rememberSaveable { mutableStateOf(false) }

    // 仅「用户明确提交搜索」时记录（键盘搜索键 / 点历史或热词 chip），防抖自动查询不入库
    fun submitSearch(term: String) {
        val t = term.trim()
        if (t.length < LocalSearchRepository.MIN_QUERY_LENGTH) {
            if (t.isNotEmpty()) {
                UiToasts.show(context.getString(R.string.local_search_min_chars_hint))
            }
            return
        }
        text = t
        vm.submitQueryImmediate(t)
        keyboardController?.hide()
        scope.launch { settingsStore.addSearchHistory(t) }
    }

    if (showClearHistoryDialog) {
        AppDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = stringResource(R.string.search_clear_history_title),
            confirmText = stringResource(R.string.items_clear),
            onConfirm = {
                scope.launch { settingsStore.clearSearchHistory() }
                showClearHistoryDialog = false
            },
            dismissText = stringResource(R.string.common_cancel),
            onDismiss = { showClearHistoryDialog = false },
            destructive = true
        ) {
            Text(
                text = stringResource(R.string.search_clear_history_message),
                style = AppText.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    val cardColor = functionalCardColor()
    Scaffold(
        containerColor = functionalPageColor(),
        topBar = {
            LocalSearchTopBar(
                text = text,
                focusRequester = focusRequester,
                onTextChange = {
                    text = it
                    vm.onQueryChanged(it)
                },
                onSearch = { submitSearch(text) },
                onClear = {
                    text = ""
                    vm.submitQueryImmediate("")
                },
                onBack = {
                    keyboardController?.hide()
                    onBack()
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
            val inputActive = text.trim().length >= LocalSearchRepository.MIN_QUERY_LENGTH
            val queryReady = query.length >= LocalSearchRepository.MIN_QUERY_LENGTH
            when {
                !inputActive -> {
                    DiscoveryContent(
                        hotTerms = hotTerms,
                        searchHistory = searchHistory,
                        cardColor = cardColor,
                        onTermClick = ::submitSearch,
                        onOpenTrends = onOpenTrends,
                        onClearHistory = { showClearHistoryDialog = true }
                    )
                }
                // 防抖 150ms 或新查询检索过渡期不误闪「暂无匹配」
                !queryReady || uiState.settledQuery != query -> {
                    Spacer(Modifier.fillMaxSize())
                }
                results.isEmpty -> EmptyState(
                    title = stringResource(R.string.search_local_empty_title),
                    subtitle = stringResource(R.string.search_local_empty_subtitle)
                )
                else -> {
                    val onQuickAction = LocalFeedQuickAction.current
                    val visibleCount = when (effectiveScope) {
                        LocalSearchScope.ALL -> results.totalCountForAll
                        LocalSearchScope.FAVORITES -> results.favorites.size
                        LocalSearchScope.READ_LATER -> results.readLater.size
                        LocalSearchScope.EXCERPTS -> results.excerpts.size
                        LocalSearchScope.SUMMARIES -> results.summaries.size
                        LocalSearchScope.NEWS -> filteredNews.size
                    }
                    val showBothAllSections = effectiveScope == LocalSearchScope.ALL &&
                        results.personalHits.isNotEmpty() &&
                        results.dedupedNewsForAll.isNotEmpty()

                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item(key = "result-meta") {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.local_search_result_count,
                                    visibleCount,
                                    visibleCount
                                ),
                                style = AppText.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
                            )
                        }

                        if (nonEmptyScopes.size > 1) {
                            item(key = "scope-filter") {
                                ScopeFilterBar(
                                    selectedScope = effectiveScope,
                                    allCount = results.totalCountForAll,
                                    scopes = nonEmptyScopes,
                                    onSelect = { scopeOption ->
                                        selectedScopeName = scopeOption.name
                                        if (scopeOption != LocalSearchScope.NEWS) {
                                            selectedNewsSource = null
                                        }
                                    }
                                )
                            }
                        }

                        when (effectiveScope) {
                            LocalSearchScope.ALL -> {
                                val personalHits = results.personalHits
                                if (personalHits.isNotEmpty()) {
                                    if (showBothAllSections) {
                                        item(key = "section-personal") {
                                            SectionHeader(
                                                title = stringResource(R.string.local_search_section_personal)
                                            )
                                        }
                                    }
                                    val visiblePersonal = if (personalExpanded) {
                                        personalHits
                                    } else {
                                        personalHits.take(PERSONAL_COLLAPSED_LIMIT)
                                    }
                                    items(
                                        items = visiblePersonal,
                                        key = { it.stableKey }
                                    ) { hit ->
                                        PersonalHitCard(
                                            hit = hit,
                                            query = query,
                                            readUrls = readUrls,
                                            cardColor = cardColor,
                                            onOpenUrl = onOpenUrl,
                                            onOpenExcerpt = { activeExcerptId = it.id },
                                            onOpenSummary = {
                                                activeSummaryKey = it.cleanUrl to it.lang
                                            }
                                        )
                                    }
                                    if (!personalExpanded && personalHits.size > PERSONAL_COLLAPSED_LIMIT) {
                                        item(key = "expand-personal") {
                                            ExpandPersonalRow(
                                                totalCount = personalHits.size,
                                                onClick = { personalExpanded = true }
                                            )
                                        }
                                    }
                                }

                                val newsForAll = results.dedupedNewsForAll
                                if (newsForAll.isNotEmpty()) {
                                    if (showBothAllSections) {
                                        item(key = "section-news") {
                                            Spacer(Modifier.height(6.dp))
                                            SectionHeader(
                                                title = stringResource(R.string.local_search_section_news)
                                            )
                                        }
                                    }
                                    items(
                                        items = newsForAll,
                                        key = { "news:${it.url}" }
                                    ) { e ->
                                        val label = localSourceLabel(e.source)
                                        LocalSearchNewsCard(
                                            entity = e,
                                            query = query,
                                            sourceLabel = label,
                                            isRead = e.url in readUrls,
                                            cardColor = cardColor,
                                            onClick = { onOpenUrl(e.url, e.title, label) },
                                            onLongClick = onQuickAction?.let { act ->
                                                { act(e.url, e.title, label) }
                                            }
                                        )
                                    }
                                }
                            }

                            LocalSearchScope.FAVORITES -> {
                                items(
                                    items = results.favorites,
                                    key = { "fav:${it.entity.url}" }
                                ) { hit ->
                                    LocalSearchFavoriteCard(
                                        hit = hit,
                                        query = query,
                                        cardColor = cardColor,
                                        onClick = {
                                            onOpenUrl(hit.entity.url, hit.entity.title, hit.entity.source)
                                        }
                                    )
                                }
                            }

                            LocalSearchScope.READ_LATER -> {
                                items(
                                    items = results.readLater,
                                    key = { "rl:${it.url}" }
                                ) { entity ->
                                    LocalSearchReadLaterCard(
                                        entity = entity,
                                        query = query,
                                        isRead = entity.url in readUrls,
                                        cardColor = cardColor,
                                        onClick = {
                                            onOpenUrl(entity.url, entity.title, entity.source)
                                        }
                                    )
                                }
                            }

                            LocalSearchScope.EXCERPTS -> {
                                items(
                                    items = results.excerpts,
                                    key = { "exc:${it.id}" }
                                ) { entity ->
                                    LocalSearchExcerptCard(
                                        entity = entity,
                                        query = query,
                                        cardColor = cardColor,
                                        onClick = { activeExcerptId = entity.id }
                                    )
                                }
                            }

                            LocalSearchScope.SUMMARIES -> {
                                items(
                                    items = results.summaries,
                                    key = { "sum:${it.entity.cleanUrl}:${it.entity.lang}" }
                                ) { hit ->
                                    LocalSearchSummaryCard(
                                        hit = hit,
                                        query = query,
                                        cardColor = cardColor,
                                        onClick = {
                                            activeSummaryKey = hit.entity.cleanUrl to hit.entity.lang
                                        }
                                    )
                                }
                            }

                            LocalSearchScope.NEWS -> {
                                if (newsSourceCounts.size > 1) {
                                    item(key = "news-source-filter") {
                                        NewsSourceFilterBar(
                                            totalNewsCount = results.news.size,
                                            sourceCounts = newsSourceCounts,
                                            selectedSource = selectedNewsSource,
                                            onSelect = { selectedNewsSource = it }
                                        )
                                    }
                                }
                                items(
                                    items = filteredNews,
                                    key = { "news:${it.url}" }
                                ) { e ->
                                    val label = localSourceLabel(e.source)
                                    LocalSearchNewsCard(
                                        entity = e,
                                        query = query,
                                        sourceLabel = label,
                                        isRead = e.url in readUrls,
                                        cardColor = cardColor,
                                        onClick = { onOpenUrl(e.url, e.title, label) },
                                        onLongClick = onQuickAction?.let { act ->
                                            { act(e.url, e.title, label) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonalHitCard(
    hit: PersonalSearchHit,
    query: String,
    readUrls: Set<String>,
    cardColor: androidx.compose.ui.graphics.Color,
    onOpenUrl: (String, String, String?) -> Unit,
    onOpenExcerpt: (ArticleExcerptEntity) -> Unit,
    onOpenSummary: (com.peng.ainewshub.data.db.ArticleSummaryEntity) -> Unit
) {
    when (hit) {
        is PersonalSearchHit.Favorite -> LocalSearchFavoriteCard(
            hit = hit.hit,
            query = query,
            cardColor = cardColor,
            onClick = {
                onOpenUrl(hit.hit.entity.url, hit.hit.entity.title, hit.hit.entity.source)
            }
        )
        is PersonalSearchHit.ReadLater -> LocalSearchReadLaterCard(
            entity = hit.entity,
            query = query,
            isRead = hit.entity.url in readUrls,
            cardColor = cardColor,
            onClick = { onOpenUrl(hit.entity.url, hit.entity.title, hit.entity.source) }
        )
        is PersonalSearchHit.Excerpt -> LocalSearchExcerptCard(
            entity = hit.entity,
            query = query,
            cardColor = cardColor,
            onClick = { onOpenExcerpt(hit.entity) }
        )
        is PersonalSearchHit.Summary -> LocalSearchSummaryCard(
            hit = hit.hit,
            query = query,
            cardColor = cardColor,
            onClick = { onOpenSummary(hit.hit.entity) }
        )
    }
}

@Composable
private fun ScopeFilterBar(
    selectedScope: LocalSearchScope,
    allCount: Int,
    scopes: List<Pair<LocalSearchScope, Int>>,
    onSelect: (LocalSearchScope) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "scope-all") {
            val selected = selectedScope == LocalSearchScope.ALL
            FilterPill(
                label = "${stringResource(R.string.items_category_all)} ($allCount)",
                selected = selected,
                onClick = { onSelect(LocalSearchScope.ALL) }
            )
        }
        items(scopes, key = { it.first.name }) { (scopeOption, cnt) ->
            val selected = selectedScope == scopeOption
            val label = scopeLabel(scopeOption)
            FilterPill(
                label = "$label ($cnt)",
                selected = selected,
                onClick = {
                    onSelect(if (selected) LocalSearchScope.ALL else scopeOption)
                }
            )
        }
    }
}

@Composable
private fun NewsSourceFilterBar(
    totalNewsCount: Int,
    sourceCounts: List<Map.Entry<String, Int>>,
    selectedSource: String?,
    onSelect: (String?) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "src-all") {
            FilterPill(
                label = "${stringResource(R.string.items_category_all)} ($totalNewsCount)",
                selected = selectedSource == null,
                onClick = { onSelect(null) }
            )
        }
        items(sourceCounts, key = { it.key }) { (src, cnt) ->
            val selected = selectedSource == src
            FilterPill(
                label = "${localSourceLabel(src)} ($cnt)",
                selected = selected,
                onClick = { onSelect(if (selected) null else src) }
            )
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Text(
        text = label,
        style = AppText.caption,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) cs.primary else cs.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun ExpandPersonalRow(
    totalCount: Int,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Text(
            text = stringResource(R.string.local_search_expand_personal, totalCount),
            style = AppText.caption,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = "›",
            style = MaterialTheme.typography.titleSmall,
            color = cs.primary
        )
    }
}

@Composable
private fun scopeLabel(scope: LocalSearchScope): String = when (scope) {
    LocalSearchScope.ALL -> stringResource(R.string.items_category_all)
    LocalSearchScope.FAVORITES -> stringResource(R.string.favorites_title)
    LocalSearchScope.READ_LATER -> stringResource(R.string.read_later_title)
    LocalSearchScope.EXCERPTS -> stringResource(R.string.excerpts_page_title)
    LocalSearchScope.SUMMARIES -> stringResource(R.string.ai_summaries_title)
    LocalSearchScope.NEWS -> stringResource(R.string.local_search_scope_news)
}

private fun LocalSearchResults.countFor(scope: LocalSearchScope): Int = when (scope) {
    LocalSearchScope.ALL -> totalCountForAll
    LocalSearchScope.FAVORITES -> favorites.size
    LocalSearchScope.READ_LATER -> readLater.size
    LocalSearchScope.EXCERPTS -> excerpts.size
    LocalSearchScope.SUMMARIES -> summaries.size
    LocalSearchScope.NEWS -> news.size
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryContent(
    hotTerms: List<String>,
    searchHistory: List<String>,
    cardColor: androidx.compose.ui.graphics.Color,
    onTermClick: (String) -> Unit,
    onOpenTrends: () -> Unit,
    onClearHistory: () -> Unit
) {
    if (searchHistory.isEmpty() && hotTerms.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.local_search_intro_title),
            subtitle = stringResource(R.string.local_search_intro_subtitle)
        )
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 24.dp)
    ) {
        if (hotTerms.isNotEmpty()) {
            SectionHeader(
                title = stringResource(R.string.tab_hotwords),
                trailing = {
                    val fullListLabel = stringResource(R.string.search_trends_full_list)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = fullListLabel, onClick = onOpenTrends)
                            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        Text(
                            text = fullListLabel,
                            style = AppText.caption,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "›",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                containerColor = cardColor
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    hotTerms.forEachIndexed { idx, term ->
                        WordChip(
                            text = term,
                            rank = if (idx < 3) idx + 1 else null,
                            onClick = { onTermClick(term) }
                        )
                    }
                }
            }
        }
        if (searchHistory.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            SectionHeader(
                title = stringResource(R.string.search_history_title),
                trailing = {
                    Text(
                        text = stringResource(R.string.items_clear),
                        style = AppText.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onClearHistory)
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }
            )
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                containerColor = cardColor
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    searchHistory.forEach { term ->
                        WordChip(text = term, onClick = { onTermClick(term) })
                    }
                }
            }
        }
    }
}

/** 词条 chip —— surfaceContainerLow 底胶囊，前三热词带红色序号标记，点击填入并立即搜索。 */
@Composable
private fun WordChip(
    text: String,
    rank: Int? = null,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isHot = rank != null
    val bg = if (isHot) cs.primary.copy(alpha = AppAlpha.badgeOverlay) else cs.surfaceContainerLow
    val borderColor = if (isHot) cs.primary.copy(alpha = AppAlpha.badgeOutline) else cs.outlineVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(max = 320.dp)
            .clip(CircleShape)
            .background(bg)
            .border(0.8.dp, borderColor, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        if (rank != null) {
            Text(
                text = "%02d".format(rank),
                style = AppText.caption,
                fontWeight = FontWeight.Bold,
                color = cs.primary
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = text,
            style = AppText.bodySmall,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 自定义搜索顶栏 —— 绕开 TopAppBar 的 title 槽位压缩，搜索框与列表行共用边距左右对齐。
 */
@Composable
private fun LocalSearchTopBar(
    text: String,
    focusRequester: FocusRequester,
    onTextChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surface)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 6.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TopBarBackButton(onClick = onBack)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .height(40.dp)
                    .sharedSearchBounds()
                    .clip(CircleShape)
                    .background(cs.surfaceContainerLow)
                    .border(0.8.dp, cs.outlineVariant, CircleShape)
                    .padding(start = 12.dp, end = if (text.isNotEmpty()) 2.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .sharedSearchIcon()
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = cs.onSurface,
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        lineHeight = MaterialTheme.typography.bodyMedium.lineHeight
                    ),
                    cursorBrush = SolidColor(cs.primary),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Search
                    ),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.local_search_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                )
                if (text.isNotEmpty()) {
                    val clearDesc = stringResource(R.string.common_clear)
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .semantics {
                                contentDescription = clearDesc
                                role = Role.Button
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = androidx.compose.material3.ripple(),
                                onClick = onClear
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
        androidx.compose.material3.HorizontalDivider(
            thickness = 1.dp,
            color = cs.outlineVariant.copy(alpha = AppAlpha.hairlineOverlay)
        )
    }
}

/** 搜索页热词栏展示的词条数（榜单前 N 名）。 */
private const val HOT_TERMS_IN_SEARCH = 8

/** 「全部」视图下「我的内容」默认最多展开的条目数，超出时可一键展开。 */
private const val PERSONAL_COLLAPSED_LIMIT = 5
