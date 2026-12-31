# VaultX

A file explorer for Android 11 and later. Kotlin, Jetpack Compose. It has no account, no ads and no server of its own; the network is used only for what the user turns on.

## What works

- **Home**: folders of the social apps on the phone, then storage use, photos, videos, audio, documents and the trash bin
- **Explorer**: browse phone storage, memory cards and USB drives that Android mounts; sort, search, copy, move, rename, share, create folders
- **Trash bin**: deleted files wait 30 days in a hidden `.VaultXTrash` folder on their own volume and can be restored
- **Private vault**: files move into the app's own storage, where other apps can't see them, and open with the phone's fingerprint, PIN, pattern or password. They are not encrypted a second time by VaultX, and uninstalling deletes them.
- **Zip**: compress files and folders with an optional password (AES-256), and extract zip files
- **Duplicate files**: finds files with identical contents and always leaves at least one copy
- **View on PC or TV**: shows the files in any browser on the same Wi-Fi, see below

The cleaner and the apps screen come next. FTP and LAN follow in version 1.1.

## View on PC or TV

Off until the user starts it. The phone then shows an address and a 6-digit code to enter in the browser of the PC or TV.

- Read only. No request can change, add or delete anything on the phone.
- The vault, the trash bin and hidden files are never served. `FileShare.find` decides this for every request, on the real path.
- After 5 wrong codes there is a pause of 30 seconds and a new code. Disconnecting a device changes the code too.
- The server listens on the Wi-Fi, hotspot or cable address only, not on the mobile network.
- It stops by itself when the phone leaves the Wi-Fi for 30 seconds, or after 30 minutes without use.
- The connection is plain HTTP, because browsers warn about certificates that a phone makes for itself. Anyone who can
  listen in on the Wi-Fi could read along, and the app says so.

The web page is in `app/src/main/assets/web`. It has no build step, and avoids newer JavaScript so that TVs can run it.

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
| `core` | File work with no Android code in it: the web server for PC and TV, listing, copying, the trash bin, the vault, zip files, duplicates, social folders. All of it is tested. |
| `data` | What comes from Android: storage volumes, the media index, settings, the copy service |
| `ui` | Screens. Colours, type, cards, charts and motion follow [DESIGN.md](DESIGN.md). |

To support another social app, add it to `core/SocialFolders.kt`, to `queries` in `AndroidManifest.xml`,
and give it a name in `ui/HomeScreen.kt`.

## Licences

The Figtree typeface is used under the SIL Open Font License, in [licenses/Figtree-OFL.txt](licenses/Figtree-OFL.txt).
