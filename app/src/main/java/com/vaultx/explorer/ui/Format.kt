package com.vaultx.explorer.ui

import android.content.Context
import android.os.LocaleList
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileAge
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.FileKind
import com.vaultx.explorer.core.FileSize
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.NameProblem
import java.text.NumberFormat

/** Android takes long enough to write a size that a screen full of them is slow to come back to. */
private val knownSizes = LruCache<Pair<LocaleList, Long>, String>(1_000)

fun Context.bytes(size: Long): String {
    val key = resources.configuration.locales to size
    return knownSizes[key] ?: Formatter.formatShortFileSize(this, size).also { knownSizes.put(key, it) }
}

fun Context.date(millis: Long): String =
    DateUtils.formatDateTime(this, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)

@Composable
fun fileCount(count: Int): String =
    pluralStringResource(R.plurals.files, count, NumberFormat.getIntegerInstance().format(count))

@Composable
fun countAndSize(measure: Measure): String =
    stringResource(R.string.count_and_size, fileCount(measure.fileCount), LocalContext.current.bytes(measure.bytes))

@Composable
fun FileItem.subtitle(): String {
    val context = LocalContext.current
    val date = context.date(modifiedAt)
    return if (isDirectory) date else stringResource(R.string.count_and_size, context.bytes(size), date)
}

@get:DrawableRes
val FileCategory.icon: Int
    get() = when (this) {
        FileCategory.PHOTO -> R.drawable.ic_image
        FileCategory.VIDEO -> R.drawable.ic_movie
        FileCategory.AUDIO -> R.drawable.ic_music_note
        FileCategory.DOCUMENT -> R.drawable.ic_description
        FileCategory.APP -> R.drawable.ic_apk_document
        FileCategory.ARCHIVE -> R.drawable.ic_folder_zip
        FileCategory.OTHER -> R.drawable.ic_draft
    }

val FileCategory.label: Int
    get() = when (this) {
        FileCategory.PHOTO -> R.string.category_photo
        FileCategory.VIDEO -> R.string.category_video
        FileCategory.AUDIO -> R.string.category_audio
        FileCategory.DOCUMENT -> R.string.category_document
        else -> R.string.category_rest
    }

val FileKind.icon: Int get() = category?.icon ?: R.drawable.ic_folder

val FileKind.label: Int
    get() = when (this) {
        FileKind.PHOTO -> R.string.category_photo
        FileKind.VIDEO -> R.string.category_video
        FileKind.AUDIO -> R.string.category_audio
        FileKind.DOCUMENT -> R.string.category_document
        FileKind.APP -> R.string.kind_app
        FileKind.ARCHIVE -> R.string.kind_archive
        FileKind.FOLDER -> R.string.kind_folder
    }

val FileAge.label: Int
    get() = when (this) {
        FileAge.TODAY -> R.string.age_today
        FileAge.WEEK -> R.string.age_week
        FileAge.MONTH -> R.string.age_month
        FileAge.YEAR -> R.string.age_year
        FileAge.OLDER -> R.string.age_older
    }

val FileSize.label: Int
    get() = when (this) {
        FileSize.SMALL -> R.string.size_small
        FileSize.MEDIUM -> R.string.size_medium
        FileSize.LARGE -> R.string.size_large
        FileSize.HUGE -> R.string.size_huge
    }

val NameProblem.message: Int
    get() = when (this) {
        NameProblem.EMPTY -> R.string.name_empty
        NameProblem.BAD_CHARACTER -> R.string.name_bad
        NameProblem.TOO_LONG -> R.string.name_long
        NameProblem.TAKEN -> R.string.name_taken
        NameProblem.REFUSED -> R.string.name_refused
    }
