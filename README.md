# TVLive — Personal Live TV and Local Media Player

A native Android TV and phone app built with Kotlin, Media3/ExoPlayer, and a remote-friendly interface. It combines live IPTV playback, category browsing, custom channel line-ups, safer playlist management, permanent logo caching, and local audio/video queue playback.

## Highlights

- **Two-pane category browser:** choose a category on the left; the right pane shows only that category as a responsive logo-card grid.
- **Live TV player:** HLS playback, automatic retry with backoff, previous/next channel and category navigation, numeric tuning, video quality, audio and subtitle selection, play/pause, and sleep timer.
- **Low-bandwidth playback:** persistent Data Saver, Balanced, and High Quality profiles with Media3 bitrate limits, profile-specific buffering, and an audio-only mode. Data Saver reuses cached logos and pauses automatic logo downloads; manual logo downloads remain available.
- **Custom categories:** create, rename, delete, add, remove, and reorder channels. Counts include only channels that still resolve in the current playlists.
- **Permanent channel logos:** logos are cached in app-private storage and reused across sessions. Automatic first-use downloads can be enabled or disabled in Settings.
- **Safer playlist tools:** import local M3U8 playlists, manage remote playlists, refresh them manually or periodically, preview validation results, and apply cleanup only after confirmation. Temporarily unavailable (`UNKNOWN`) channels are retained.
- **Backup and restore:** create ZIP backups, restore the latest backup with a safety backup first, and export/share backups through Android's share sheet.
- **Local media:** browse device media and use the Storage Access Framework to browse any granted folder. Play all videos, all audio, or a custom selection as one queue.
- **Queue modes:** sequential playback, Repeat One, Repeat All, and Shuffle.
- **TV and phone launcher support:** the dashboard is registered for both `LEANBACK_LAUNCHER` and standard `LAUNCHER`.

## Playlist privacy

Playlist files are intentionally **not committed** to this repository. Real IPTV playlists can contain licensed streams, private hosts, or access tokens.

Add only playlists you are authorized to use:

```text
app/src/main/assets/playlists/
```

Alternatively, import a local playlist or add a remote playlist from the app's Settings screen. The repository builds without bundled playlists; the dashboard will be empty until playlists are supplied.

Do not commit playlist URLs, credentials, `local.properties`, backups, device captures, or generated APKs.

## Requirements

- JDK 17
- Android SDK Platform 36
- Android SDK Build-Tools 36
- Gradle 8.11.1 (the wrapper is included)
- Minimum device version: Android 6.0 / API 23
- Target version: Android 16 / API 36

## Build

### Windows

```powershell
.\gradlew.bat :app:assembleDebug
```

### macOS or Linux

```bash
./gradlew :app:assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

### Tests and lint

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Install on a connected device

Enable USB debugging or network ADB on the device, then run:

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For a network device:

```bash
adb connect 192.168.2.110:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Launch the dashboard from the Android TV or phone launcher:

```bash
adb shell am start -n com.tvlive.tv/.DashboardActivity
```

## Remote controls

| Control | Action |
| --- | --- |
| D-pad | Move focus and navigate cards/categories |
| OK / Enter | Select a card or activate a control |
| Back | Hide player controls first, then return/exit |
| Left / Right in live player | Previous/next channel in the current category |
| Up / Down in live player | Previous/next category |
| 0–9 in live player | Enter a channel number |
| Menu / Info | Show or hide player controls |

## Low-bandwidth playback

Choose **Playback Profile** in Settings or open the player controls and select **Profile**:

| Profile | Video limit | Audio limit | Buffering | Logo behavior |
| --- | --- | --- | --- | --- |
| Data Saver | 600 kbps | 96 kbps | 15–30 seconds | Cached logos only; no automatic downloads |
| Balanced | 2.5 Mbps | 160 kbps | 30–60 seconds | Follows the automatic-logo setting |
| High Quality | Best available | Best available | 60–120 seconds | Follows the automatic-logo setting |

**Audio Only** disables video tracks to reduce data usage and shows an on-screen audio-only indicator. Both the profile and audio-only preference are saved on the device. Changing either option in the player reloads the current stream near its existing position.

Bitrate caps work when the stream exposes adaptive tracks. A stream that publishes only one fixed video/audio quality may still use more data than the selected cap. Manual track choices above the active cap are blocked so they do not silently defeat the profile.

## Permissions and storage

- Internet access is used for streams, remote playlists, and optional logo downloads.
- Android 13+ video listing uses `READ_MEDIA_VIDEO`.
- Older versions use the appropriate legacy read permission.
- Folder browsing uses the Storage Access Framework; the app requests persistable read access only for the folder you choose.
- Downloaded logos are stored under the app's private `filesDir/logos` directory.
- Playlists, custom categories, and remote-playlist metadata stay in app-private storage.
- Automatic cloud backup and device transfer are disabled to avoid copying private playlist data.

HTTPS is recommended. Cleartext HTTP remains supported for IPTV providers that require it, while HTTPS-to-HTTP redirect downgrades are blocked.

## Main project structure

```text
app/src/main/java/com/tvlive/tv/
  DashboardActivity.kt              Dashboard and section navigation
  CategoriesActivity.kt            Category sidebar and channel-card grid
  ChannelPlayerActivity.kt         Live playback and player controls
  PlaybackQuality.kt               Persistent bandwidth profiles and buffer policy
  CustomCategoriesActivity.kt      Custom category list
  CustomCategoryEditorActivity.kt  Custom category editor
  ChannelPickerActivity.kt         Add/remove channel picker
  LocalFilesActivity.kt            Device media browser
  LocalFolderBrowserActivity.kt    SAF folder browser and selection
  LocalFilePlayerActivity.kt       Local queue playback and queue modes
  PlaylistStore.kt                 Playlist import and persistence
  ChannelValidator.kt              Safe active/dead/unknown validation
  PlaylistBackupStore.kt           ZIP backup and restore
  LogoSearcher.kt                  Persistent logo cache
  LogoRenderer.kt                  Shared asynchronous logo rendering

app/src/main/res/
  layout/                           TV, phone, card, and editor layouts
  values/                           Strings, colors, and themes
  xml/                              FileProvider and backup rules

app/src/test/java/com/tvlive/tv/      JVM unit tests
```

## Validation

The current source has been checked with:

- Kotlin compilation
- 17 JVM unit tests
- Android lint with zero errors
- Debug APK assembly
- On-device category filtering, launcher registration, card-grid focus, and multi-row scrolling checks on Android 10 / API 29
- On-device playback-profile selection, Data Saver logo behavior, audio-only indicator, and preference persistence checks on Android 10 / API 29

Lint still reports non-blocking warnings, mainly deprecated platform/Leanback APIs, older dependency notices, and layout/style suggestions.

## Responsible use

Use only playlists, channels, logos, and media that you own or are authorized to access. This project does not grant rights to third-party streams or content.
