<div align="center">

# 🎵 Hymn - Modern Classic Music Player

  <p align="center">
    <strong>A beautifully crafted Android music player combining nostalgic iPod click-wheel ergonomics with modern glassmorphism UI, built natively in Kotlin.</strong>
  </p>

  <p align="center">
    <img src="https://img.shields.io/badge/Platform-Android-green.svg?style=for-the-badge&logo=android" alt="Android" />
    <img src="https://img.shields.io/badge/Language-Kotlin-blue.svg?style=for-the-badge&logo=kotlin" alt="Kotlin" />
    <img src="https://img.shields.io/badge/Design-Material%20Design%203-purple.svg?style=for-the-badge&logo=materialdesign" alt="Material 3" />
    <img src="https://img.shields.io/badge/Min%20SDK-24-orange.svg?style=for-the-badge" alt="Min SDK 24" />
    <img src="https://img.shields.io/badge/Target%20SDK-36-brightgreen.svg?style=for-the-badge" alt="Target SDK 36" />
    <img src="https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge" alt="License MIT" />
  </p>

</div>

---

## 📱 Preview

<div align="center">
  <img src="screenshots/preview.png" alt="Hymn App Screenshot" width="340" />
</div>

---

## ✨ Features

- 🎛️ **iPod Click-Wheel Controls**: Tactile circular control pad featuring volume adjustment, previous/next track switching, and central Play/Pause control.
- 🖼️ **Fluid 3D Cover Flow Carousel**: Interactive album artwork carousel with 3D perspective rotation, drop shadows, and 120 FPS hardware-accelerated transitions.
- 📱 **Adaptive Screen Sizing**: Responsive layout architecture that scales the carousel, typography, and controls seamlessly across all screen resolutions and aspect ratios (from compact displays to tall 20:9 devices like Nubia V80 Plus).
- 🎵 **Local Library Import**: Add single or multiple audio tracks using Android's Storage Access Framework with persistable URI permission management.
- ⚡ **Drag & Drop Playlist Reordering**: Reorder songs in real time with hardware-accelerated animations, elevation shadows, and tactile haptic feedback.
- 🔔 **Foreground Media Service**: Background audio playback, lock screen notification controls, and system `MediaSession` integration.
- 🔊 **Direct Stream Volume Control**: In-app volume buttons that interface directly with system audio streams for Bluetooth earbuds, headphones, and device speakers.
- 🚫 **Smart Duplicate Protection**: Automatic detection and user feedback when attempting to re-import already added music.
- 🚀 **High-Performance Memory Engine**: Background downsampling and bitmap caching to ensure smooth rendering and zero main-thread frame drops.

---

## 🛠️ Tech Stack & Architecture

- **Language**: Kotlin 1.9+
- **Architecture**: Android Foreground Service + Activity Architecture
- **UI & Animation**: `ConstraintLayout`, `ViewPropertyAnimator`, Custom Layer-List Drawables, Glassmorphism UI
- **Media Playback**: Android `MediaPlayer`, `MediaSession`, `MediaMetadataRetriever`
- **Asynchronous Execution**: `Executors.newSingleThreadExecutor()`, Main Looper Handler
- **Persistence**: `SharedPreferences`, Storage Access Framework (`Uri`)

---

## 📂 Project Structure

```
musicplayer/
├── app/
│   ├── src/main/
│   │   ├── java/com/example/musicplayer/
│   │   │   ├── MainActivity.kt        # Main UI, responsive layout & drag-and-drop
│   │   │   └── MusicService.kt        # Foreground audio playback & MediaSession
│   │   ├── res/
│   │   │   ├── drawable/              # Custom vector drawables & glass gradients
│   │   │   ├── layout/                # Responsive ConstraintLayout UI definitions
│   │   │   └── values/                # Design tokens, colors, & typography themes
│   │   └── AndroidManifest.xml        # Permissions & Service declarations
├── screenshots/
│   └── preview.png                    # App screenshot
├── build.gradle.kts
└── README.md
```

---

## 🚀 Getting Started

### Prerequisites
- Android Studio Ladybug (2024.2.1+) or newer
- JDK 11 or higher
- Android SDK 34+ installed

### Build & Run
1. Clone the repository:
   ```bash
   git clone https://github.com/MrChamika/Hymn-Music-Player.git
   cd Hymn-Music-Player
   ```
2. Open the project in Android Studio.
3. Sync Gradle dependencies:
   ```bash
   ./gradlew assembleDebug
   ```
4. Run on an Android device or emulator (API 24+).

---

## 👥 Credits & Team

Developed with ❤️ by:
- **Chamika Piyumal**

---

## 📄 License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details.
