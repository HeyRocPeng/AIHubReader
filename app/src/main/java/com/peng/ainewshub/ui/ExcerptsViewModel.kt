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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 文章摘录列表 ViewModel。
 *
 * 分页加载：默认展示前 [PAGE_SIZE] 条，滚动到底部递增 [visibleLimit]。
 */
class ExcerptsViewModel(
    private val repo: ArticleExcerptRepository
) : ViewModel() {

    private val _visibleLimit = MutableStateFlow(PAGE_SIZE)

    val count: StateFlow<Int> = repo.observeCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val excerpts: StateFlow<List<ArticleExcerptEntity>> =
        _visibleLimit.flatMapLatest { limit -> repo.observePage(limit) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val hasMore: StateFlow<Boolean> =
        combine(excerpts, count) { list, total -> list.size < total }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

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
