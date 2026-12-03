<div align="center">
  <img src="app/src/main/res/drawable-xxxhdpi/ic_logo.png" width="128" height="128" alt="Nuclear Logo" />
  <h1>Nuclear for Android</h1>
  <p><strong>A Modern, Open-Source Android Music Player</strong></p>

  <p>
    <img src="https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Platform" />
    <img src="https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Language" />
    <img src="https://img.shields.io/github/v/release/Akshay-86/Mueso?style=for-the-badge&color=FF512F" alt="Version" />
  </p>
  <p>
    <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="UI" />
    <img src="https://img.shields.io/badge/Media-Media3%20ExoPlayer-FF6F00?style=for-the-badge" alt="Media" />
    <img src="https://img.shields.io/badge/License-MIT-007EC6?style=for-the-badge" alt="License" />
    <img src="https://img.shields.io/github/last-commit/Akshay-86/Mueso?style=for-the-badge&color=7F52FF" alt="Last Commit" />
  </p>
</div>

<br />

**Nuclear for Android** is a fork of Mueso. It is a next-generation, high-performance, 100% native Android music player built with **Kotlin**, **Jetpack Compose**, **Material 3**, and **AndroidX Media3 ExoPlayer**. It requires **zero external backend servers or Python microservices**—running entirely client-side on-device. It seamlessly bridges local offline audio libraries with online streaming, native YouTube Music personalization, rich artist pages, mood & genre exploration, real-time LRCLIB synced lyrics, smart SponsorBlock segment filtering, native ID3/MP4 metadata tagging, offline downloads, and network-loss auto-resumption.

> [!WARNING]
> **DO NOT USE THIS PLAYER AS YOUR DAILY DRIVER!**
> Honestly, I don't know much - this entire app is basically **AI slop**. Even if someone submits a contribution or PR, I may not review it correctly. I am also not very active and probably won't respond to issues frequently.
> 
> What you *can* do is open issues to point out my mistakes, bugs, or suggestions for improvement, but please don't expect them to be fixed or updated promptly.
>
> And yes, This is my primary Music player 😅.

> [!TIP]
> **Creating or importing a playlist is recommended for the best experience!** Import your favorite Spotify playlists or sync your YouTube Music account to play and queue your favorite tracks.

---

## Android head units

For a head unit that installs Android apps directly, use the full universal Nuclear APK. Open Nuclear on the head unit and tap a track or the mini player to open Now Playing. The wide layout activates automatically. The Offline shortcut opens saved playlists and audio in the configured download folder (by default, Music/Mueso).

Phone projection through Android Auto uses a separate host interface. This APK provides Nuclear for Android's interface for direct installation.

---

## 📱 Screenshots & Previews

<div align="center">
  <table>
    <tr valign="top">
      <td align="center" valign="top" width="25%">
        <img src="previews/searchLyricsScreen.jpg" alt="Manual Lyrics Search" width="100%" /><br />
        <sub><b>Search & Pick Lyrics</b></sub>
      </td>
      <td align="center" valign="top" width="25%">
        <img src="previews/searchScreen.jpg" alt="Online Search" width="100%" /><br />
        <sub><b>Online Multi-Category Search</b></sub>
      </td>
      <td align="center" valign="top" width="25%">
        <img src="previews/onlinePlaylistsScreen.jpg" alt="Online Playlists" width="100%" /><br />
        <sub><b>Curated Playlists & Moods</b></sub>
      </td>
    </tr>
    <tr valign="top">
      <td align="center" valign="top" width="25%">
        <img src="previews/importPlaylistScreen.jpg" alt="Spotify Import" width="100%" /><br />
        <sub><b>Spotify Playlist Import</b></sub>
      </td>
      <td align="center" valign="top" width="25%">
        <img src="previews/importPlaylistScreen1.jpg" alt="Stream Matching" width="100%" /><br />
        <sub><b>Stream Matching Review</b></sub>
      </td>
      <td align="center" valign="top" width="25%">
        <img src="previews/sponsorsBlockSettings.jpg" alt="SponsorBlock" width="100%" /><br />
        <sub><b>SponsorBlock Settings</b></sub>
      </td>
      <td align="center" valign="top" width="25%">
        <img src="previews/settingsScreen.jpg" alt="App Settings" width="100%" /><br />
        <sub><b>App Settings & Account Sync</b></sub>
      </td>
    </tr>
  </table>
</div>

---

## ✨ Features

- **📻 Player & Floating Mini Player**: A full player with album artwork, playback controls, lyrics, and the queue, plus a floating mini player while browsing.
- **🚘 Landscape playback**: Wide Android screens show artwork beside large playback controls. Home provides direct shortcuts to Search, Library, Offline, and Explore.
- **🎨 Dynamic Theming & Pure Black AMOLED**: Pitch-black pure AMOLED dark mode for OLED battery savings, light mode, vibrant multi-shade accent color palettes, dynamic font scaling, and adjustable card corner radius.
- **⚡ Native InnerTube Engine & YouTube Music Personalization**: Zero-overhead native Kotlin InnerTube client for ultra-fast streaming and account synchronization. Connect your YouTube Music account to stream your personalized library, custom playlists, and recommendations without third-party dependencies.
- **🎤 Dedicated Artist Detail Pages**: Full-featured artist exploration screen featuring artist banner, subscriber count, bio, and organized sections for **Top Songs**, **Albums**, **Singles & EPs**, **Music Videos**, **Live Performances**, **Featured On**, and **Similar Artists**, plus instant **Radio** and **Shuffle** launch buttons.
- **🔍 Multi-Category Search & LRU Caching**: Fast search across **All**, **Songs**, **Videos**, **Albums**, **Playlists**, and **Artists** with in-memory caching for instant tab switches without redundant network calls.
- **🎭 Moods, Genres & Curated Shelves**: Explore dynamic categories (Chill, Focus, Workout, Party, Romance, Charts, and more) with customized row shelves and direct playlist playback.
- **🚀 Pure Native Audio Streaming & Continuous Background Playback**: High-performance streaming with multi-strategy InnerTube extraction, proactive next-track prefetching, partial WakeLock, and battery-optimization guard for uninterrupted listening when the screen is off or in the background.
- **🎵 Synced Lyrics & Interactive Candidate Picker**: Automatic real-time synced lyrics via LRCLIB with line-by-line karaoke highlights, manual timing offset adjusters (+/- 500ms), and an interactive search dialog to match alternate lyrics.
- **🟢 Smart Spotify Import & Delta Sync**:
  - Paste any public Spotify playlist URL to instantly fetch track listings and match them against high-quality online audio streams.
  - **Permanent Link Storage & 1-Tap Delta Sync**: Stored Spotify links allow one-tap syncing that automatically deduplicates existing tracks and matches *only newly added songs*.
  - **Batch Checkbox Selection**: Select, deselect, or search-match unmatched tracks before creating or syncing playlists.
- **📋 Smart Queue Management**: Up Next queue bottom sheet with drag-and-drop reordering, smooth animated track removal (`✕`), and clear queue controls.
- **🛡️ Smart SponsorBlock Audio Filtering**: Master toggle with customizable sub-settings to automatically skip non-music segments, sponsor messages, self-promotions, intros/outros, and filler in real-time during online streaming.
- **📥 Offline Library & Quality-Aware Downloads**: Download audio tracks directly in High / Medium / Low quality with natively embedded ID3v2.3 (MP3) and MP4 Box (M4A) metadata tags, high-res cover art, and companion `.lrc` lyrics files.
- **🔄 In-App Updates & Self-Installer**: Automatically check GitHub Releases for app updates, view changelogs, track download progress, and install new APKs directly within the app.
- **🔒 Lockscreen Controls & Sleep Timer**: Full playback controls on Android lockscreen and status bar media notification with configurable sleep timers (timer duration, after song, or end of playlist).
- **📶 Network Drop Resilience & Auto-Resumption**: Dedicated lifecycle network monitor (`NetworkMonitor`) that prevents queue skipping during cellular dips or dead zones (e.g., traveling between cell towers), automatically retrying and resuming playback seamlessly as soon as internet connectivity returns.
- **👤 Nuclear Account Sync**: Sign in to your own [Nuclear sync server](https://github.com/osamamer/nuclear/tree/master/packages/sync-server) to share listening history, playlists, favorites, blacklist rules, chosen versions and taste with the Nuclear desktop app, and get "Made for you" suggestions on the home page. Changes made away from the server are sent when it is reachable again.
- **☁️ Automated Google Drive Backup**: Backup and restore your custom playlists, track background adjustments, hero banners, and app preferences securely to Google Drive AppData.

---

## 📦 Download & Release Builds

We publish automated signed builds via GitHub Actions with architecture-specific APK splits for optimal download sizes:

| Package | Target Architecture | Recommended For | Approximate Size |
| :--- | :--- | :--- | :--- |
| **`app-arm64-v8a-release.apk`** | 64-bit ARM | **Recommended for 95%+ of modern Android phones** | **~6.0 MB** |
| **`app-armeabi-v7a-release.apk`** | 32-bit ARM | Older 32-bit Android phones | **~6.0 MB** |
| **`app-x86_64-release.apk`** | 64-bit x86 | Android Emulators, ChromeOS, PC | **~6.0 MB** |
| **`app-universal-release.apk`** | All ABIs | Universal fallback (contains all architectures) | **~6.1 MB** |

---

## 🛠️ Architecture & Tech Stack

Nuclear for Android is built as a **100% Native Kotlin** Android application adhering strictly to **MVVM Clean Architecture** principles:

| Component | Technology |
| :--- | :--- |
| **UI Framework** | Jetpack Compose (1.6+), Material 3 Design System |
| **Audio Engine** | AndroidX Media3 ExoPlayer |
| **Headless Audio Engine** | android-youtube-player (Official IFrame wrapper for fallback audio streams) |
| **Media Service** | AndroidX MediaSessionService & MediaController IPC |
| **Online Client & Stream Resolver** | Native Kotlin InnerTube Client & Multi-Client Extraction Strategies (reference from Zuno) |
| **Network Resilience** | Real-time ConnectivityManager Callback & StateFlow Auto-Recovery |
| **State Management** | Kotlin Coroutines, StateFlow, SharedFlow, ViewModel |
| **Database** | Room Persistence Library |
| **Networking & HTTP** | OkHttp 3, Moshi JSON |
| **Metadata Tagging** | JAudioTagger (Native Kotlin ID3v2.3 & MP4 Box Audio Tagger) |
| **Lyrics API** | LRCLIB Synced Lyrics API |
| **Cloud Backup** | Google Drive REST API & WorkManager Auto-Sync |
| **Sponsor Filtering** | SponsorBlock Community API |
| **App Updates** | GitHub Releases API & Android FileProvider Installer |
| **Image Loading** | Coil Compose |

---

## 🚀 Building & Setup

### Prerequisites
- **Android Studio**: Ladybug / Koala / Jellyfish (2024.1+)
- **JDK**: Version 17+
- **Min SDK**: 24 (Android 7.0)
- **Target SDK**: 36 (Android 15)

### Clone & Compile

```bash
# Clone the repository
git clone https://github.com/Akshay-86/Mueso.git
cd Mueso

# Build Debug APK
./gradlew assembleDebug
```

---

## 🙏 Credits & Inspirations

Nuclear for Android is built on top of amazing open-source technologies, community APIs, and great product inspirations:

- **[Nuclear desktop fork](https://github.com/osamamer/nuclear)** - Green launcher artwork from the desktop player.
- **[Resso](https://en.wikipedia.org/wiki/Resso) (by ByteDance)** - Inspiration for Mueso’s original playback interface.
- **[Zuno](https://github.com/noFAYZ/zuno)** - Open-source desktop YouTube Music client by [@noFAYZ](https://github.com/noFAYZ); foundational inspiration and reference for multi-client stream resolving strategies (iOS, Android, TV, Web Remix) and player options.
- **[SponsorBlock API](https://sponsor.ajay.app/)** - Crowd-sourced database for skipping non-music segments and sponsorships.
- **[android-youtube-player](https://github.com/PierfrancescoSoffritti/android-youtube-player)** - YouTube IFrame player wrapper by Pierfrancesco Soffritti.
- **[LRCLIB](https://lrclib.net/)** - Free and open community-driven synchronized lyrics provider.
- **[jaudiotagger](https://github.com/AdrienPoupa/jaudiotagger)** - Pure Java audio metadata tagging library by Adrien Poupa for ID3 & MP4 metadata.
- **[Coil](https://coil-kt.github.io/coil/)** - Fast, lightweight image loading library for Android and Jetpack Compose.

---

## 🤝 Contributing, Issues & Feedback

Contributors are very welcome! Feel free to **fork** this repository, make changes, and submit a **Pull Request**.

If any credits were missed, or if you have any issues, complaints, or feedback, feel free to:
- Open a GitHub [Issue](https://github.com/Akshay-86/Mueso/issues) or submit a [Pull Request](https://github.com/Akshay-86/Mueso/pulls).
- Or email directly at **[nalliakshaykumar@gmail.com](mailto:nalliakshaykumar@gmail.com)**.

---

## 📄 License

Distributed under the **MIT License**. See [`LICENSE`](LICENSE) for more information.
