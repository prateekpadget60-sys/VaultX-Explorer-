package com.vaultx.explorer.core

import java.io.File
import java.text.Normalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

enum class FileKind(val category: FileCategory?) {
    PHOTO(FileCategory.PHOTO),
    VIDEO(FileCategory.VIDEO),
    AUDIO(FileCategory.AUDIO),
    DOCUMENT(FileCategory.DOCUMENT),
    APP(FileCategory.APP),
    ARCHIVE(FileCategory.ARCHIVE),
    FOLDER(null);

    fun matches(item: FileItem) = if (category == null) item.isDirectory else !item.isDirectory && item.category == category
}

enum class FileAge { TODAY, WEEK, MONTH, YEAR, OLDER }

/** From [from] bytes up to, but not including, [until]. */
enum class FileSize(val from: Long, val until: Long) {
    SMALL(0, MEGABYTE),
    MEDIUM(MEGABYTE, 100 * MEGABYTE),
    LARGE(100 * MEGABYTE, Long.MAX_VALUE),
    HUGE(1000 * MEGABYTE, Long.MAX_VALUE),
}

/** Android counts a megabyte as a million bytes, so sizes on screen and in filters agree. */
private const val MEGABYTE = 1_000_000L

data class SearchFilter(val kind: FileKind? = null, val age: FileAge? = null, val size: FileSize? = null) {
    val isEmpty: Boolean get() = kind == null && age == null && size == null
}

/** [BEST] puts the names that fit the words best on top, and without words the newest or, if a size was picked, the largest. */
enum class SearchOrder { BEST, NEWEST, LARGEST, NAME }

data class SearchRequest(val text: String = "", val filter: SearchFilter = SearchFilter(), val order: SearchOrder = SearchOrder.BEST) {
    /** Nothing to look for yet. */
    val isEmpty: Boolean get() = text.isBlank() && filter.isEmpty
}

/** Everything below [root], read folder by folder as the sequence is taken. [onVisit] can throw to stop a long walk. */
fun filesUnder(root: File, showHidden: Boolean, onVisit: () -> Unit = {}): Sequence<FileItem> =
    walk(root, showHidden).onEach { onVisit() }.filter { it != root }.mapNotNull { it.toItem() }

/** All of [items] that fit [request], in its order. [onVisit] can throw to stop when the request is out of date. */
fun searchIn(
    items: List<FileItem>,
    request: SearchRequest,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    onVisit: () -> Unit = {},
): List<FileItem> {
    if (request.isEmpty) return emptyList()
    val words = NameWords(request.text)
    val fits = request.filter.test(now, zone)
    val found = ArrayList<Pair<FileItem, Int>>()
    for (item in items) {
        onVisit()
        if (!fits(item)) continue
        val rank = words.rank(item.name) ?: continue
        found += item to rank
    }
    val newest = compareByDescending<FileItem> { it.modifiedAt }
    val largest = compareByDescending<FileItem> { it.size }
    val byName = Comparator<FileItem> { a, b -> compareNames(a.name, b.name) }
    val order: Comparator<Pair<FileItem, Int>> = when (request.order) {
        SearchOrder.BEST -> compareBy<Pair<FileItem, Int>> { it.second }
            .thenBy(if (request.text.isBlank() && request.filter.size != null) largest else newest) { it.first }
        SearchOrder.NEWEST -> compareBy(newest) { it.first }
        SearchOrder.LARGEST -> compareBy(largest) { it.first }
        SearchOrder.NAME -> compareBy(byName) { it.first }
    }
    return found.sortedWith(order.thenBy(byName) { it.first }).map { it.first }
}

private fun SearchFilter.test(now: Long, zone: ZoneId): (FileItem) -> Boolean {
    val yearAgo = now - TimeUnit.DAYS.toMillis(365)
    val since = when (age) {
        null, FileAge.OLDER -> null
        FileAge.TODAY -> LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), zone).atStartOfDay(zone).toInstant().toEpochMilli()
        FileAge.WEEK -> now - TimeUnit.DAYS.toMillis(7)
        FileAge.MONTH -> now - TimeUnit.DAYS.toMillis(30)
        FileAge.YEAR -> yearAgo
    }
    return { item ->
        (kind == null || kind.matches(item)) &&
            (since == null || item.modifiedAt >= since) &&
            (age != FileAge.OLDER || item.modifiedAt < yearAgo) &&
            // A folder has no size of its own.
            (size == null || (!item.isDirectory && item.size >= size.from && item.size < size.until))
    }
}

/** The words someone typed. A name fits if it contains all of them, in any order, whatever the case and accents. */
class NameWords(text: String) {
    private val typed = text.trim().simplified()
    private val words = typed.split(' ', '\t', '\n').filter { it.isNotEmpty() }.distinct()

    /** 0 for the best fit. Null if the name does not fit. */
    fun rank(name: String): Int? {
        if (words.isEmpty()) return 0
        val simple = name.simplified()
        if (words.any { it !in simple }) return null
        return when {
            simple.startsWith(typed) -> 0
            words.all { simple.indexOfWordStart(it) >= 0 } -> 1
            else -> 2
        }
    }

    /** Where the words are in [name], to mark them on screen. */
    fun placesIn(name: String): List<IntRange> {
        val simple = name.simplified()
        return words.mapNotNull { word ->
            val start = simple.indexOfWordStart(word).takeIf { it >= 0 } ?: simple.indexOf(word)
            if (start < 0) null else start until start + word.length
        }
    }
}

private fun String.indexOfWordStart(word: String): Int {
    var at = indexOf(word)
    while (at > 0 && this[at - 1].isLetterOrDigit()) at = indexOf(word, at + 1)
    return at
}

/** Lower case without accents. Every character stays in its place, so positions fit the original too. */
private fun String.simplified(): String {
    val out = CharArray(length) { this[it].lowercaseChar() }
    for (i in out.indices) if (out[i].code > 127) out[i] = out[i].withoutAccent()
    return String(out)
}

private fun Char.withoutAccent(): Char {
    val parts = Normalizer.normalize(toString(), Normalizer.Form.NFD)
    // Only accents are dropped. Korean letters, for one, also come apart but need all their parts.
    val onlyAccents = parts.length > 1 && (1 until parts.length).all { Character.getType(parts[it]) == Character.NON_SPACING_MARK.toInt() }
    return if (onlyAccents) parts[0] else this
}

const val RECENT_SEARCHES = 8

/** Puts [text] on top, once. */
fun List<String>.withRecent(text: String): List<String> {
    val new = text.trim().replace(Regex("\\s+"), " ")
    if (new.length < 2) return this
    return (listOf(new) + filterNot { it.equals(new, ignoreCase = true) }).take(RECENT_SEARCHES)
}
