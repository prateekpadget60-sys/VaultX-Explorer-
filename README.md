# FilePitara

A file explorer for Android 11 and later. Kotlin, Jetpack Compose. It has no account, no ads and no server of its own. The network is used only for what the user turns on or adds.

## What works

- **Home**: folders of the social apps on the phone, then storage use, photos, videos, audio, documents and the trash bin
- **Explorer**: browse phone storage, memory cards and USB drives that Android mounts; sort, search, copy, move, rename, share, create folders
- **Search**: from Home across the whole phone, or inside a folder, a type of file or an app. Results show while typing, narrowed by type, date and size. Recent searches stay on the phone.
- **Trash bin**: deleted files wait 30 days in a hidden `.FilePitaraTrash` folder on their own volume and can be restored
- **Private vault**: files move into the app's own storage, where other apps can't see them, and open with the phone's fingerprint, PIN, pattern or password. They are not encrypted a second time by FilePitara, and uninstalling deletes them.
- **Zip**: compress files and folders with an optional password (AES-256), and extract zip files
- **Auto-archive**: off until turned on. Once a day, moves files that have not changed for a chosen time from chosen folders into the visible folder `FilePitara Archive`, on the same storage or a memory card. Files keep their path in there, which is how they are restored. What compresses well becomes a zip named `NAME.filepitara.zip`
- **Duplicate files**: finds files with identical contents and always leaves at least one copy
- **Network and cloud**: browse shared folders (SMB 2 and 3), FTP and FTPS servers, Google Drive and OneDrive; copy files both ways, open, rename, delete and create folders. Passwords and sign-ins are encrypted with a key in Android's keystore
- **View on PC or TV**: shows the files in any browser on the same Wi-Fi, see below

- **Settings**: hidden files, file access, the privacy policy and the licences of the libraries

The cleaner and the apps screen come next.

## Names

The app was called VaultX until 0.5.1. The store version is `com.filepitara.app`. Previews stay `com.vaultx.explorer.preview`, so that they
install over the earlier ones and keep the vault. The code stays in the package `com.vaultx.explorer`, which nobody sees. On first start the
app renames the folders `.VaultXTrash` and `VaultX Archive`, and still reads `.vaultx.zip` files in the archive.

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

### Google Drive and OneDrive

Release builds hide both until `filepitara.cloudInStore=true`, because before Google has approved the sign-in it works for test users only.
Debug and preview builds show each one as soon as the app is registered for it. No secret is involved in either, so the settings are in `gradle.properties`.

**Google Drive.** In the [Google Cloud console](https://console.cloud.google.com/), create a project and enable the Google Drive API. Fill in
the Google Auth Platform pages with audience "External" and add the scope `https://www.googleapis.com/auth/drive`. Then create an OAuth client of
type "Android" for each package name and signing key that should work: `com.vaultx.explorer.preview` with the SHA-1 of the test key for
previews, `com.filepitara.app` with the SHA-1 of the release key later. Set `vaultx.googleDrive=true`. In testing, only listed test users can sign in,
and they have to again every 7 days. A public release needs Google's verification, because full Drive access is a restricted scope.

**OneDrive.** In the [Microsoft Entra admin center](https://entra.microsoft.com/), register an app for "Any Entra ID Tenant + Personal Microsoft accounts".
Under Authentication, add a redirect URI for "Mobile and desktop applications": `com.filepitara.app://onedrive`. Put the application (client) ID
in `vaultx.oneDriveClientId`.

### Before a release

- Put `upload-key.properties` next to this file, with `storeFile` (a path from this folder), `storePassword`, `keyAlias` and `keyPassword`.
  Git ignores it and the key. Then `./gradlew bundleRelease` makes the signed file for Google Play, and `./gradlew assembleRelease` a signed APK.
  On Windows, `build-release.bat` makes both and puts them in `release`.
- Raise `versionCode` in `app/build.gradle.kts` for every upload. Google Play accepts each number once.
- Set `filepitara.contactEmail` to a public address. The privacy policy and Settings leave the contact out while it is empty.
- The privacy policy is in `strings.xml` (`privacy_…`). Google Play also needs it on a public web page with the same text. Change both, and its date, together.
- After adding a library, add it to `LICENSED` in `SettingsScreen.kt` with its text in `assets/licenses`.

### Tests against real servers

`LiveServersTest` is skipped unless `VAULTX_TEST_SMB` and `VAULTX_TEST_FTPS` are set. The class says how.

## Code

| Folder | Holds |
|---|---|
| `core` | File work with no Android code in it: the web server for PC and TV, listing, copying, the trash bin, the vault, zip files, the archive, duplicates, search, social folders. All of it is tested. |
| `core/remote` | Everything about servers and cloud storage. Each kind is one `RemoteStorage`; to add another, write one and list it in `RemoteCenter.open`. |
| `data` | What comes from Android: storage volumes, the media index, settings, recent searches, the copy service, the daily archive run |
| `ui` | Screens. Colours, type, cards, charts and motion follow [DESIGN.md](DESIGN.md). |

To support another social app, add it to `core/SocialFolders.kt`, to `queries` in `AndroidManifest.xml`,
and give it a name in `ui/HomeScreen.kt`.

## Licences

FTP uses Apache Commons Net, shared folders use smbj and dcerpc (Apache 2.0 and BSD), and cloud storage uses OkHttp (Apache 2.0).

The Figtree typeface is used under the SIL Open Font License, in [licenses/Figtree-OFL.txt](licenses/Figtree-OFL.txt).
