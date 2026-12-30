package com.vaultx.explorer.core

enum class FileCategory(private vararg val extensions: String) {
    PHOTO("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "avif", "dng", "svg"),
    VIDEO("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v", "ts", "flv", "wmv", "mpg", "mpeg"),
    AUDIO("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "wma", "mid", "3ga"),
    DOCUMENT(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "txt", "csv",
        "rtf", "md", "epub", "html", "htm", "xml", "json", "log", "vcf", "ics",
    ),
    APP("apk", "apks", "xapk", "apkm"),
    ARCHIVE("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz"),
    OTHER;

    companion object {
        private val byExtension = entries.flatMap { c -> c.extensions.map { it to c } }.toMap()

        fun of(name: String): FileCategory =
            byExtension[name.substringAfterLast('.', "").lowercase()] ?: OTHER
    }
}
