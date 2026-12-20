package com.peng.ainewshub.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.repo.ArticleExcerptRepository
import com.peng.ainewshub.data.repo.LocalSearchRepository
import com.peng.ainewshub.data.repo.LocalSearchResults
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 本地统一搜索结果快照：携带对应结果所服务的 [settledQuery]，避免查询切换瞬间误闪空态。
 */
data class LocalSearchUiState(
    val settledQuery: String = "",
    val results: LocalSearchResults = LocalSearchResults()
)

/**
 * 本地统一搜索 ViewModel —— 管理查询防抖、5 类数据源联合检索与摘录弹层就地编辑/删除。
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class LocalSearchViewModel(
    private val searchRepo: LocalSearchRepository,
    private val excerptRepo: ArticleExcerptRepository,
    initialQuery: String = ""
) : ViewModel() {

    private data class QuerySignal(
        val query: String,
        val immediate: Boolean
    )

    private val initialTrimmed = initialQuery.trim()
    private val queryInput = MutableStateFlow(QuerySignal(initialTrimmed, immediate = true))

    /** 防抖后的有效查询词（清空/带初始词/显式提交时 0ms 立即生效，手打输入 150ms 防抖）。 */
    val activeQuery: StateFlow<String> = queryInput
        .debounce { sig ->
            if (sig.immediate || sig.query.length < LocalSearchRepository.MIN_QUERY_LENGTH) 0L
            else QUERY_DEBOUNCE_MS
        }
        .map { it.query }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = initialTrimmed
        )

    /** 统一本地检索结果流（收藏 / 稍后读 / 摘录 / AI 总结 / 资讯归档），附带已落位的查询词。 */
    val uiState: StateFlow<LocalSearchUiState> = activeQuery
        .flatMapLatest { q ->
            searchRepo.search(q).map { LocalSearchUiState(settledQuery = q, results = it) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = LocalSearchUiState()
        )

    /** 用户输入变化（走 150ms 防抖；若不足最小字数则 0ms 立即清空）。 */
    fun onQueryChanged(raw: String) {
        val trimmed = raw.trim()
        if (queryInput.value.query == trimmed) return
        queryInput.value = QuerySignal(trimmed, immediate = false)
    }

    /** 显式提交（键盘搜索 / 点击热词或历史 chip）：跳过防抖立即检索。 */
    fun submitQueryImmediate(raw: String) {
        val trimmed = raw.trim()
        queryInput.value = QuerySignal(trimmed, immediate = true)
    }

    /** 在搜索页摘录详情弹层中就地更新想法。 */
    fun updateExcerptNote(id: Long, note: String) {
        viewModelScope.launch {
            excerptRepo.updateNote(id, note)
        }
    }

    /** 在搜索页摘录详情弹层中删除摘录（配合撤销恢复）。 */
    fun deleteExcerpt(id: Long) {
        viewModelScope.launch {
            excerptRepo.delete(id)
        }
    }

    /** 撤销删除摘录。 */
    fun restoreExcerpt(entity: ArticleExcerptEntity) {
        viewModelScope.launch {
            excerptRepo.restore(entity)
        }
    }

    class Factory(
        private val searchRepo: LocalSearchRepository,
        private val excerptRepo: ArticleExcerptRepository,
        private val initialQuery: String = ""
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LocalSearchViewModel(searchRepo, excerptRepo, initialQuery) as T
    }

    companion object {
        private const val QUERY_DEBOUNCE_MS = 150L
    }
}
