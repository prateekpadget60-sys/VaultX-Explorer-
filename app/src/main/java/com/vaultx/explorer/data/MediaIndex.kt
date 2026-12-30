package com.vaultx.explorer.data

import android.content.ContentResolver
import android.provider.MediaStore
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.isInHiddenPlace
import java.io.File

/** Android's own index of the files on the phone. Much faster than walking every folder. */
class MediaIndex(private val resolver: ContentResolver) {
    fun files(): List<FileItem> {
        val columns = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
        )
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        return resolver.query(uri, columns, "${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL", null, null)?.use { row ->
            buildList {
                while (row.moveToNext()) {
                    val file = File(row.getString(0) ?: continue)
                    if (!file.isInHiddenPlace) add(FileItem(file, false, row.getLong(1), row.getLong(2) * 1000))
                }
            }
        }.orEmpty()
    }
}
