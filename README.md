# VaultX

A file explorer for Android 11 and later. Kotlin, Jetpack Compose, no internet permission.

## What works

- **Home**: folders of the social apps on the phone, then storage use, photos, videos, audio, documents and the trash bin
- **Explorer**: browse phone storage, memory cards and USB drives that Android mounts; sort, search, copy, move, rename, share, create folders
- **Trash bin**: deleted files wait 30 days in a hidden `.VaultXTrash` folder on their own volume and can be restored
- **Private vault**: files move into the app's own storage, where other apps can't see them, and open with the phone's fingerprint, PIN, pattern or password. They are not encrypted a second time by VaultX, and uninstalling deletes them.
- **Zip**: compress files and folders with an optional password (AES-256), and extract zip files
- **Auto-archive**: off until turned on. Once a day, moves files that have not changed for a chosen time from chosen folders into the visible folder `VaultX Archive`, on the same storage or a memory card. Files keep their path in there, which is how they are restored. What compresses well becomes a zip named `NAME.vaultx.zip`
- **Duplicate files**: finds files with identical contents and always leaves at least one copy

The cleaner and the apps screen come next. FTP and LAN follow in version 1.1.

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
| `core` | File work with no Android code in it: listing, copying, the trash bin, the vault, zip files, the archive, duplicates, social folders. All of it is tested. |
| `data` | What comes from Android: storage volumes, the media index, settings, the copy service, the daily archive run |
| `ui` | Screens. Colours, type, cards, charts and motion follow [DESIGN.md](DESIGN.md). |

To support another social app, add it to `core/SocialFolders.kt`, to `queries` in `AndroidManifest.xml`,
and give it a name in `ui/HomeScreen.kt`.

## Licences

The Figtree typeface is used under the SIL Open Font License, in [licenses/Figtree-OFL.txt](licenses/Figtree-OFL.txt).
