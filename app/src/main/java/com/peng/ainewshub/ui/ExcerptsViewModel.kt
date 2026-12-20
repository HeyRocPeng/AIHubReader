package com.peng.ainewshub.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import com.peng.ainewshub.data.repo.ArticleExcerptRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 文章摘录列表 ViewModel。
 *
 * 分页加载 + 全库 Room 搜索：默认展示前 [PAGE_SIZE] 条，滚动到底部递增 [visibleLimit]。
 */
class ExcerptsViewModel(
    private val repo: ArticleExcerptRepository
) : ViewModel() {

    private val _visibleLimit = MutableStateFlow(PAGE_SIZE)
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val count: StateFlow<Int> = repo.observeCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private data class QueryParams(val query: String, val limit: Int)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val rawWindow: StateFlow<Pair<List<ArticleExcerptEntity>, Int>> =
        combine(_searchQuery, _visibleLimit) { q, l -> QueryParams(q, l) }
            .flatMapLatest { p ->
                val trimmed = p.query.trim()
                val flow = if (trimmed.isEmpty()) {
                    repo.observePage(p.limit)
                } else {
                    repo.search(trimmed, p.limit + 1)
                }
                flow.map { list -> list to p.limit }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList<ArticleExcerptEntity>() to PAGE_SIZE)

    val excerpts: StateFlow<List<ArticleExcerptEntity>> =
        rawWindow
            .map { (list, limit) -> list.take(limit) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val hasMore: StateFlow<Boolean> =
        combine(_searchQuery, rawWindow, count) { q, (list, limit), total ->
            if (q.trim().isEmpty()) list.size < total
            else list.size > limit
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setSearchQuery(query: String) {
        if (_searchQuery.value == query) return
        _searchQuery.value = query
        _visibleLimit.value = PAGE_SIZE
    }

    fun loadMore() {
        _visibleLimit.value += PAGE_SIZE
    }

    fun updateNote(id: Long, note: String) {
        viewModelScope.launch { repo.updateNote(id, note) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun restore(entity: ArticleExcerptEntity) {
        viewModelScope.launch { repo.restore(entity) }
    }

    fun clearAll() {
        _searchQuery.value = ""
        _visibleLimit.value = PAGE_SIZE
        viewModelScope.launch { repo.clearAll() }
    }

    class Factory(private val repo: ArticleExcerptRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ExcerptsViewModel(repo) as T
    }

    private companion object {
        const val PAGE_SIZE = 30
    }
}
