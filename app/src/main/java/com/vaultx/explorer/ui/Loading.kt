package com.vaultx.explorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.SocialApp
import com.vaultx.explorer.core.SortOrder
import com.vaultx.explorer.core.comparator
import com.vaultx.explorer.core.socialFiles
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.BrowseSettings
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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

fun AppContainer.filesOf(category: FileCategory, sort: SortOrder): List<FileItem> =
    mediaIndex.files().filter { it.category == category }.sortedWith(sort.comparator())

fun AppContainer.filesOf(app: SocialApp, sort: SortOrder): List<FileItem> = socialFiles(app, volumes.roots()).sortedWith(sort.comparator())
