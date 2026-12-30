package com.vaultx.explorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.BrowseSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.searchFiles
import java.io.File
import java.io.IOException

sealed interface Load<out T> {
    data object Busy : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

/** Loads a screen's content, and again after every file job, return to the app or settings change. */
class LoadViewModel<T>(container: AppContainer, load: (BrowseSettings) -> T) : ViewModel() {
    val state: StateFlow<Load<T>> =
        combine(container.runner.changes, container.settings.browse) { _, settings -> settings }
            .conflate()
            .map { settings ->
                try {
                    Load.Ready(load(settings))
                } catch (_: IOException) {
                    Load.Failed
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Busy)
}

data class SearchResults(val query: String = "", val items: List<FileItem> = emptyList(), val busy: Boolean = false)

const val SEARCH_LIMIT = 500

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(container: AppContainer, folder: File?) : ViewModel() {
    val query = MutableStateFlow("")

    val results: StateFlow<SearchResults> =
        combine(query, container.runner.changes) { text, _ -> text.trim() }
            .flatMapLatest { text ->
                if (text.isEmpty()) flowOf(SearchResults()) else flow {
                    delay(250)
                    emit(SearchResults(text, busy = true))
                    val job = currentCoroutineContext()
                    val roots = folder?.let(::listOf) ?: container.volumes.roots()
                    val hidden = container.settings.browse.value.showHidden
                    val found = mutableListOf<FileItem>()
                    var shownAt = System.currentTimeMillis()
                    roots.asSequence()
                        .flatMap { root -> searchFiles(root, text, hidden) { job.ensureActive() } }
                        .take(SEARCH_LIMIT)
                        .forEach {
                            found += it
                            if (System.currentTimeMillis() - shownAt > 200) {
                                shownAt = System.currentTimeMillis()
                                emit(SearchResults(text, found.toList(), busy = true))
                            }
                        }
                    emit(SearchResults(text, found.toList()))
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchResults())
}
