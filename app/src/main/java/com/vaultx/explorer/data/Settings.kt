package com.vaultx.explorer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vaultx.explorer.core.SortBy
import com.vaultx.explorer.core.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [sort] is for folders, [mediaSort] for the lists that Home opens, where the newest come first unless changed. */
data class BrowseSettings(val sort: SortOrder, val mediaSort: SortOrder, val showHidden: Boolean)

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _browse = MutableStateFlow(
        BrowseSettings(
            readSort("sort", SortOrder(SortBy.NAME)),
            readSort("media_sort", SortOrder(SortBy.DATE, descending = true)),
            prefs.getBoolean("show_hidden", false),
        ),
    )
    val browse: StateFlow<BrowseSettings> = _browse

    private fun readSort(key: String, standard: SortOrder) = SortOrder(
        SortBy.entries.firstOrNull { it.name == prefs.getString("${key}_by", null) } ?: standard.by,
        prefs.getBoolean("${key}_descending", standard.descending),
    )

    private fun SharedPreferences.Editor.putSort(key: String, sort: SortOrder) {
        putString("${key}_by", sort.by.name)
        putBoolean("${key}_descending", sort.descending)
    }

    fun setBrowse(value: BrowseSettings) {
        _browse.value = value
        prefs.edit {
            putSort("sort", value.sort)
            putSort("media_sort", value.mediaSort)
            putBoolean("show_hidden", value.showHidden)
        }
    }
}
