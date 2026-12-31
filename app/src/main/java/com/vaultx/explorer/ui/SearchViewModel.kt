package com.vaultx.explorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.SearchRequest
import com.vaultx.explorer.core.SocialApp
import com.vaultx.explorer.core.filesUnder
import com.vaultx.explorer.core.searchIn
import com.vaultx.explorer.data.AppContainer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

sealed interface SearchScope {
    data object Everywhere : SearchScope
    data class Folder(val folder: File) : SearchScope
    data class Category(val category: FileCategory) : SearchScope
    data class Social(val app: SocialApp) : SearchScope
}

/** Only the first [SEARCH_LIMIT] of the [total] are in [items]. While [busy], more may still turn up. */
data class SearchResults(val request: SearchRequest = SearchRequest(), val items: List<FileItem> = emptyList(), val total: Int = 0, val busy: Boolean = false)

const val SEARCH_LIMIT = 500

/** The files to search in. Not [complete] while folders are still being read. */
private class FileSet(val items: List<FileItem>, val complete: Boolean)

/**
 * Collects the files once when the screen opens, so that every letter typed only has to go through a list in memory.
 * Android's index fills the list at once. Reading the folders then adds what the index lacks and drops what is gone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(private val container: AppContainer, private val start: SearchScope) : ViewModel() {
    val request = MutableStateFlow(SearchRequest())
    val scope = MutableStateFlow(start)

    /** The last list and where it came from, to search in while it is read again. */
    private var known: Pair<SearchScope, List<FileItem>>? = null

    private val files: StateFlow<FileSet> =
        combine(scope, container.runner.changes) { scope, _ -> scope }
            .flatMapLatest { filesIn(it) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FileSet(emptyList(), false))

    val results: StateFlow<SearchResults> =
        combine(request, files) { request, files -> request to files }
            .mapLatest { (request, files) ->
                val job = currentCoroutineContext()
                val found = searchIn(files.items, request) { job.ensureActive() }
                // Until the folders are read, the list can hold files that are gone by now.
                val shown = if (files.complete) found.take(SEARCH_LIMIT) else found.asSequence().filter { it.file.exists() }.take(SEARCH_LIMIT).toList()
                SearchResults(request, shown, if (shown.size < SEARCH_LIMIT) shown.size else found.size, busy = !files.complete && !request.isEmpty)
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchResults())

    fun searchEverywhere(on: Boolean) {
        scope.value = if (on) SearchScope.Everywhere else start
    }

    private fun filesIn(scope: SearchScope): Flow<FileSet> = flow {
        val sort = container.settings.browse.value.mediaSort
        val roots = when (scope) {
            SearchScope.Everywhere -> container.volumes.roots()
            is SearchScope.Folder -> listOf(scope.folder)
            is SearchScope.Category -> return@flow finish(scope, container.filesOf(scope.category, sort))
            is SearchScope.Social -> return@flow finish(scope, container.filesOf(scope.app, sort))
        }
        val before = known?.takeIf { it.first == scope }?.second
            ?: container.mediaIndex.files().filter { item -> roots.any { item.file.startsWith(it) } }
        emit(FileSet(before, complete = false))

        val job = currentCoroutineContext()
        val seen = before.mapTo(HashSet(before.size * 2)) { it.file }
        val new = ArrayList<FileItem>()
        val all = ArrayList<FileItem>(before.size)
        var nextAt = System.currentTimeMillis() + FIRST_UPDATE
        var wait = FIRST_UPDATE
        for (root in roots) for (item in filesUnder(root, container.settings.browse.value.showHidden) { job.ensureActive() }) {
            all += item
            if (item.file !in seen) new += item
            if (System.currentTimeMillis() >= nextAt) {
                emit(FileSet(before + new, complete = false))
                // Each update costs more than the last as the list grows, so they get rarer.
                wait *= 2
                nextAt = System.currentTimeMillis() + wait
            }
        }
        finish(scope, all)
    }

    private suspend fun FlowCollector<FileSet>.finish(scope: SearchScope, items: List<FileItem>) {
        known = scope to items
        emit(FileSet(items, complete = true))
    }

    private companion object { const val FIRST_UPDATE = 250L }
}
