package com.vaultx.explorer.core

import java.io.File

/** [folders] are relative to a storage volume. An app version uses some of them, so all are checked. */
data class SocialApp(val id: String, val packages: List<String>, val folders: List<String>)

data class InstalledSocialApp(val app: SocialApp, val packageName: String)

private fun galleryFolders(name: String) = listOf("Pictures/$name", "Movies/$name", "DCIM/$name", "Download/$name", "Music/$name")

/** Every package here must also be in the queries element of AndroidManifest.xml. */
val SOCIAL_APPS: List<SocialApp> = listOf(
    SocialApp(
        "whatsapp",
        listOf("com.whatsapp"),
        listOf("Android/media/com.whatsapp/WhatsApp/Media", "WhatsApp/Media"),
    ),
    SocialApp(
        "whatsapp_business",
        listOf("com.whatsapp.w4b"),
        listOf("Android/media/com.whatsapp.w4b/WhatsApp Business/Media", "WhatsApp Business/Media"),
    ),
    SocialApp("instagram", listOf("com.instagram.android"), galleryFolders("Instagram")),
    SocialApp(
        "telegram",
        listOf("org.telegram.messenger", "org.telegram.messenger.web"),
        galleryFolders("Telegram") + listOf(
            "Telegram",
            "Android/media/org.telegram.messenger/Telegram",
            "Android/media/org.telegram.messenger.web/Telegram",
        ),
    ),
    SocialApp("facebook", listOf("com.facebook.katana"), galleryFolders("Facebook")),
    SocialApp("messenger", listOf("com.facebook.orca"), galleryFolders("Messenger")),
    SocialApp("snapchat", listOf("com.snapchat.android"), galleryFolders("Snapchat")),
    SocialApp("x", listOf("com.twitter.android"), galleryFolders("Twitter") + galleryFolders("X")),
    SocialApp("signal", listOf("org.thoughtcrime.securesms"), galleryFolders("Signal")),
)

fun installedSocialApps(isInstalled: (String) -> Boolean): List<InstalledSocialApp> =
    SOCIAL_APPS.mapNotNull { app -> app.packages.firstOrNull(isInstalled)?.let { InstalledSocialApp(app, it) } }

/** Files the app has saved in shared storage, newest first. */
fun socialFiles(app: SocialApp, volumeRoots: List<File>): List<FileItem> =
    volumeRoots
        .flatMap { root -> app.folders.map { File(root, it) } }
        .filter { it.isDirectory }
        .flatMap { folder -> walk(folder, showHidden = false).mapNotNull { it.toItem() } }
        .filterNot { it.isDirectory }
        .sortedByDescending { it.modifiedAt }
