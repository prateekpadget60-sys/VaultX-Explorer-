package com.vaultx.explorer.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import com.vaultx.explorer.R
import java.io.File
import java.io.IOException

data class Volume(val root: File, val label: String, val isPhone: Boolean, val totalBytes: Long, val freeBytes: Long) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
}

class Volumes(private val context: Context) {
    private val storage = context.getSystemService(StorageManager::class.java)

    private fun mounted() = storage.storageVolumes.filter {
        it.directory != null && (it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY)
    }

    @Volatile private var knownRoots = emptyList<File>()

    fun roots(): List<File> = mounted().mapNotNull { it.directory }.also { knownRoots = it }

    /** Phone storage first, then memory cards and USB drives. */
    fun list(): List<Volume> = mounted().sortedByDescending { it.isPrimary }.map {
        val root = it.directory!!
        val (total, free) = if (it.isPrimary) phoneSpace(root) else root.totalSpace to root.usableSpace
        val label = if (it.isPrimary) context.getString(R.string.phone_storage) else it.getDescription(context)
        Volume(root, label, it.isPrimary, total, free)
    }

    fun labelFor(root: File): String = storage.storageVolumes.firstOrNull { it.directory == root }
        ?.let { if (it.isPrimary) context.getString(R.string.phone_storage) else it.getDescription(context) }
        ?: root.name

    /** Called for every file on the phone, so it only asks Android when the last answer does not cover [file]. */
    fun rootOf(file: File): File? =
        knownRoots.firstOrNull { file.startsWith(it) } ?: roots().firstOrNull { file.startsWith(it) }

    /** The size printed on the box, including the part Android itself takes up. */
    private fun phoneSpace(root: File): Pair<Long, Long> = try {
        val stats = context.getSystemService(StorageStatsManager::class.java)
        stats.getTotalBytes(StorageManager.UUID_DEFAULT) to stats.getFreeBytes(StorageManager.UUID_DEFAULT)
    } catch (_: IOException) {
        root.totalSpace to root.usableSpace
    }
}
