package com.vaultx.explorer.core

import java.io.File

internal const val OLD_TRASH_FOLDER = ".VaultXTrash"
internal const val OLD_ARCHIVE_FOLDER = "VaultX Archive"

/** Takes over the trash bin and the archive of the time when the app was called VaultX. A folder that exists already stays as it is. */
fun adoptOldFolders(volumeRoots: List<File>) {
    for (root in volumeRoots) {
        for ((old, new) in listOf(OLD_TRASH_FOLDER to TRASH_FOLDER, OLD_ARCHIVE_FOLDER to ARCHIVE_FOLDER)) {
            if (File(root, old).isDirectory && !File(root, new).exists()) File(root, old).renameTo(File(root, new))
        }
    }
}
