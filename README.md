# 🎵 MusicWallpaper

<img width="1536" height="1608" alt="Gemini_Generated_Image_gd970mgd970mgd97" src="https://github.com/user-attachments/assets/1dfaa0a7-2d80-4227-92f5-fdca69b0e3e4" />


<p align="center">
  <b>Live lockscreen animated artwork with silky-smooth frosted glass blur and background music detection for Android.</b><br>
  <i>Capas de álbuns animadas na tela de bloqueio com efeito de vidro fosco (blur) espelhado e detecção automática de players.</i>
</p>

---

## ☕ Support the Project / Apoie o Projeto

MusicWallpaper is free, open-source, and ad-free. If you enjoy using it and want to buy me a coffee to support future updates:

- **Global (PayPal):** [![Donate via PayPal](https://img.shields.io/badge/PayPal-Donate-00457C?style=for-the-badge&logo=paypal&logoColor=white)](https://www.paypal.com/donate/?business=6J6ACS6XFSFYE&no_recurring=0&currency_code=BRL)
- **Brasil (Pix — Chave Aleatória):** `f73342e6-86cb-412c-aa5f-1ea2f1faf763`

---

# 🎵 MusicWallpaper

[![Latest Release](https://img.shields.io/github/v/release/lviniciuss-maker/MusicWallpaper-v2?style=for-the-badge&color=8AB4F8)](https://github.com/lviniciuss-maker/MusicWallpaper-v2/releases/latest)
[![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/lviniciuss-maker/MusicWallpaper-v2/releases)
[![License](https://img.shields.io/badge/Open%20Source-Free%20%26%20Ad--Free-lightgrey?style=for-the-badge)](#)

**MusicWallpaper** is a free, open-source, ad-free Android Live Wallpaper that turns your **Lockscreen** and **Home Screen** into a dynamic music showcase—featuring official animated album artwork (`.m3u8`), high-resolution static covers, a custom multi-pass OpenGL ES 2.0 Gaussian blur engine, and smart data-saving caching.

---

## ✨ What's New in v3.1

* **🎨 Cover Color Tint over Blur (`0%–100%`, Apple Music-Style Matte Finish):** Independently samples the cover's top and bottom edges (or left/right in landscape), calms harsh saturation into a smooth matte mid-tone without crushing to black, and blends over the blur across the **Lockscreen**, **Home Screen**, and **Home Screen Diffusion** (as a vertical gradient)—while keeping animated `.m3u8` motion alive underneath.
* **📉 Massive Data Reduction & 200 MB Combined Cache:**
  * **Zero Loop Re-downloads:** Adds a `175 MB` LRU disk cache (`Media3 SimpleCache`) for `.m3u8` video segments (combined with `25 MB` for static covers = `200 MB` total) plus a `30s` RAM back-buffer so looping clips download only once.
  * **Zero Video Data While Screen Is Off:** Track changes in your pocket defer online searches and streaming until screen wake, immediately displaying local or cached artwork so the right cover is already visible when waking the screen.
  * **Adaptive Resolution & Bitrate Cap:** Caps streams at `1080×1440` (`4.5 Mbps`) on phones and `1440×1920` (`7.5 Mbps`) on tablets—avoiding wasteful 4K downloads while keeping tablets crisp—and disables unused audio tracks.
* **↕️ Progressive Vertical Blur Stretch (Top & Bottom):** Gently elongates the mirrored portrait background away from the artwork border (keeping an exact `1:1` seam at the cover edge), disguising upside-down reflections even at `20%` blur with zero extra GPU passes.
* **⏱️ New `1s` Standby Delay Preset:** Pause delay options updated to **`1s` • `5s` • `30s` • `1 min`**.
* **📱 Synced Live Preview & Backup (`schema_version = 8`):** Real-time in-app preview of independent top/bottom matte tinting and updated `.json` settings export/import.

---

## 🚀 Key Features

### 🎬 Artwork Engine & Player Support
* **Works With Any Media Player:** Uses Android's `MediaSession` API to support Apple Music, Spotify, YouTube Music, Cider, Tidal, Amazon Music, Bitchord, and local players—with an **Ignored Apps** list to exclude YouTube, browsers, or social media.
* **Official Animated & High-Res Covers:** Fetches official `3:4` and `1:1` animated `.m3u8` covers with automatic fallback to `1000×1000` iTunes artwork and player notification covers.
* **3 Artwork Search Modes:**
  * **Online:** Always fetches official animated and high-res covers.
  * **Auto (Offline-First):** Shows your player's local/URI cover immediately on track change, upgrades to online artwork in the background, and falls back smoothly on slow connections.
  * **Offline:** 100% local using only your media player's notification artwork.
* **350ms GPU Crossfade:** Smooth frame-snapshot crossfade between tracks with zero black flicker.

### 🎨 Appearance & OpenGL ES 2.0 Blur
* **Live Preview Stage:** Interactive in-app preview for both **Lockscreen** and **Home Screen**, plus adaptive app theming extracted from your latest album cover (System / Light / Dark).
* **Independent Lockscreen & Home Screen Controls:** Configure **Vertical Position (`0%–60%`)**, **Blur Intensity (`20%–100%`)**, and **Cover Expansion (`0%–100%`, up to 95% screen height)** independently with smooth `260ms` unlock transitions.
* **Shadows & Edge Effects:**
  * **Top (Clock) & Bottom (Footer) Gradient Shadows** for contrast on bright covers.
  * **iOS-Style Tinted Shadows** with adaptive dark-border luminance protection so black-bordered albums stay deep behind the clock.
  * **Progressive Far Diffusion (iOS-Style)** to dissolve distant blur into a smooth mist.
  * **Cover Dimming (`0%–40%`)** and subtle breathing **Zoom Animation on Static Covers** (8s / 12s / 18s cycles; 6% / 8% / 10% intensity).
* **1:1 Square Mode & Tablet/Landscape Support:** Option to display uncropped `1:1` covers (prioritizing `1:1` animated streams) and dedicated landscape horizontal positioning (`0%–100%`).

### 🏠 Home Screen & Standby Wallpapers
* **Lossless PNG Cropper:** Built-in pinch-to-zoom crop dialog with GPU sharpening for your standby wallpapers.
* **3 Home Screen Behaviors:**
  1. **Independent Cover Layout** (separate position, blur, and expansion).
  2. **Diffused Album Blur** (full-screen soft blur with `40%–100%` brightness control and its own standby photo).
  3. **Lockscreen Only Mode** (keeps a fixed static photo on your Home Screen for devices/ROMs that don't support Lockscreen-only Live Wallpapers).
* **Keep Last Cover on Pause** or automatic standby fallback after **`1s` / `5s` / `30s` / `1 min`**.

### 🔋 Battery, Network & System
* **Auto-Pause Everything When Screen Turns Off:** Both `ExoPlayer` and OpenGL blur passes pause immediately on screen off and in **Battery Saver** mode.
* **Wi-Fi Only Animated Mode:** Uses static covers on 4G/5G and animated `.m3u8` loops only on Wi-Fi.
* **One-Tap Cache Management:** View real-time cache usage and clear the combined `200 MB` artwork & video cache from the **System** tab.
* **Backup & Restore (`.json`):** Export and import all sliders, toggles, and ignored apps.
* **GitHub Update Checker:** Checks for new releases inside the app (with full scrollable release notes) plus optional 12-hour background update notifications.
* **Pixel 7+ Material You Support:** Optional lockscreen dynamic color extraction with a 60-second CPU-safe cooldown.
* **Built-In Media Diagnostics:** Inspect and copy raw/parsed `MediaSession` metadata to troubleshoot player tags.
* **Languages:** English, Português (BR), and Español.

---

## 📥 Installation

1. Download the latest APK from the [**Releases**](https://github.com/lviniciuss-maker/MusicWallpaper-v2/releases/latest) page.
2. Install the APK on your device (**Android 10 / API 29 or higher**).
3. Open **MusicWallpaper**, grant **Notification Access** in the **System** tab (required to read active media metadata).
4. Tap **Set Live Wallpaper** and apply it to your Lockscreen (or Home & Lockscreen).

### ⚠️ Unlocking "Restricted Setting" on Android 13+

Android blocks Notification Access by default for APKs installed outside the Play Store:

**Option A — On your phone:**
1. In **MusicWallpaper**, tap **Configure Permission** and select **MusicWallpaper** (tap **OK** on the *Restricted setting* warning).
2. Open **App Info** for MusicWallpaper, tap the **3 dots (`⋮`)** in the top-right corner, and select **Allow restricted settings**.
3. Return to **Notification Access** and enable **MusicWallpaper**.

**Option B — Via ADB (PC, Shizuku, or Termux):**
```bash
adb shell appops set com.lucasvinicius.musicwallpaper2 ACCESS_RESTRICTED_SETTINGS allow
adb shell cmd notification allow_listener com.lucasvinicius.musicwallpaper2/com.lucasvinicius.musicwallpaper2.MusicNotificationListener
```

---

## ☕ Support the Project

MusicWallpaper is completely free, open-source, and ad-free. If you enjoy using it and want to support future updates:

* **PayPal:** [Donate via PayPal](https://www.paypal.com/donate/?business=6J6ACS6XFSFYE&no_recurring=0&currency_code=BRL)
* **Pix (Brazil):** `f73342e6-86cb-412c-aa5f-1ea2f1faf763`

---

## 🙏 Acknowledgements

* Animated artwork lookup powered by [m8tec/apple-music-animated-artworks](https://github.com/m8tec/apple-music-animated-artworks) & iTunes/Apple Music public endpoints.
* Built with Kotlin, OpenGL ES 2.0, and AndroidX Media3 (`ExoPlayer`).

---

## 🙏 Credits

* Animated artwork lookup powered by [artwork.m8tec.top](https://artwork.m8tec.top/) and iTunes catalog APIs.
* Built in Kotlin with Android OpenGL ES 2.0 and Media3 ExoPlayer.
