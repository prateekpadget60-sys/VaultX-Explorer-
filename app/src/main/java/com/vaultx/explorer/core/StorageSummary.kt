package com.vaultx.explorer.core

import java.io.File

/** The categories Home shows, in the order it shows them. */
val HOME_CATEGORIES = listOf(FileCategory.PHOTO, FileCategory.VIDEO, FileCategory.AUDIO, FileCategory.DOCUMENT)

val File.isInHiddenPlace: Boolean get() = path.contains("/.")

fun summarize(items: List<FileItem>): Map<FileCategory, Measure> =
    items.groupingBy { it.category }.fold(Measure(0, 0)) { sum, item ->
        Measure(sum.fileCount + 1, sum.bytes + item.size)
    }

/** Parts of the storage bar. OTHER is everything the home categories do not explain, such as apps and Android. */
fun storageSegments(summary: Map<FileCategory, Measure>, usedBytes: Long): List<Pair<FileCategory, Long>> {
    val known = HOME_CATEGORIES.map { it to (summary[it]?.bytes ?: 0L) }
    val rest = usedBytes - known.sumOf { it.second }
    return (known + (FileCategory.OTHER to rest)).filter { it.second > 0 }
}
