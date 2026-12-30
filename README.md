# VaultX

A file explorer for Android 11 and later. Kotlin, Jetpack Compose, no internet permission.

## What works

- **Home**: folders of the social apps on the phone, then storage use, photos, videos, audio, documents and the trash bin
- **Explorer**: browse phone storage, memory cards and USB drives that Android mounts; sort, search, copy, move, rename, share, create folders
- **Trash bin**: deleted files wait 30 days in a hidden `.VaultXTrash` folder on their own volume and can be restored

Zip files, the cleaner, the duplicate finder and the apps screen come next. FTP and LAN follow in version 1.1.

## Build

Needs JDK 17 or later and the Android SDK.

```sh
./gradlew testDebugUnitTest   # tests
./gradlew assembleDebug       # for development
./gradlew assemblePreview     # small, fast APK for trying on a phone
```

Preview APKs are signed with the debug key of the machine that builds them. A phone only installs an update
signed with the same key, so to build from several machines put a `keystore.properties` file here with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Git ignores it.

## Code

| Folder | Holds |
|---|---|
| `core` | File work with no Android code in it: listing, copying, the trash bin, social folders. All of it is tested. |
| `data` | What comes from Android: storage volumes, the media index, settings, the copy service |
| `ui` | Screens |

To support another social app, add it to `core/SocialFolders.kt`, to `queries` in `AndroidManifest.xml`,
and give it a name in `ui/HomeScreen.kt`.
