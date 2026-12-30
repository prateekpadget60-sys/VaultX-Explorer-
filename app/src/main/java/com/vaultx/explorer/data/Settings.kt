package com.vaultx.explorer.data

import android.content.Context
import androidx.core.content.edit
import com.vaultx.explorer.core.SortBy
import com.vaultx.explorer.core.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class BrowseSettings(val sort: SortOrder, val showHidden: Boolean)

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _browse = MutableStateFlow(
        BrowseSettings(
            SortOrder(
                SortBy.entries.firstOrNull { it.name == prefs.getString("sort_by", null) } ?: SortBy.NAME,
                prefs.getBoolean("sort_descending", false),
            ),
            prefs.getBoolean("show_hidden", false),
        ),
    )
    val browse: StateFlow<BrowseSettings> = _browse

    fun setBrowse(value: BrowseSettings) {
        _browse.value = value
        prefs.edit {
            putString("sort_by", value.sort.by.name)
            putBoolean("sort_descending", value.sort.descending)
            putBoolean("show_hidden", value.showHidden)
        }
    }
}
