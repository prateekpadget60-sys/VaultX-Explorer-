package com.vaultx.explorer.data

import android.content.Context
import androidx.core.content.edit
import com.vaultx.explorer.core.withRecent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What was searched for last, newest first. Stays on the phone. */
class RecentSearches(context: Context) {
    private val prefs = context.getSharedPreferences("searches", Context.MODE_PRIVATE)
    private val _list = MutableStateFlow(prefs.getString(KEY, null)?.lines()?.filter { it.isNotEmpty() }.orEmpty())
    val list: StateFlow<List<String>> = _list

    fun add(text: String) = set(_list.value.withRecent(text))
    fun remove(text: String) = set(_list.value - text)
    fun clear() = set(emptyList())

    private fun set(value: List<String>) {
        _list.value = value
        prefs.edit { putString(KEY, value.joinToString("\n")) }
    }

    private companion object { const val KEY = "recent" }
}
