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

![Latest Release](https://img.shields.io/github/v/release/lviniciuss-maker/MusicWallpaper-v2?label=release&color=8AB4F8)
![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029)-3DDC84?logo=android&logoColor=white)
![Languages](https://img.shields.io/badge/Languages-EN%20%7C%20PT%20%7C%20ES-informational)

**MusicWallpaper** is a free, open-source, ad-free Android Live Wallpaper that turns your Lockscreen (and optionally your Home Screen) into an Apple Music–style animated album artwork canvas. It reacts automatically to any media player running on your device, combining official animated `.m3u8` covers, high-resolution `1000×1000` artwork, and a custom GPU-accelerated mirrored Gaussian blur engine.

---

## ✨ What's New in v3.0 / v3.0.1

* **Material Expressive UI Redesign:** Fixed real-time **Live Preview Stage** pinned at the top across all tabs (**Appearance**, **Behavior**, **System**) with instant **Lockscreen / Home Screen** simulation that reacts live to blur intensity, framing, and shadow tinting.
* **Cover-Driven Dynamic Palette:** Automatically extracts accent and surface colors from your latest cached album cover in both Light and Dark themes.
* **Independent Lockscreen & Home Screen Blur (`20%–100%`):** Separate sliders for Lockscreen and Home Screen blur intensity with a calibrated quadratic curve—preserving the rich blur at `100%` while letting mirrored cover/video motion show through cleanly at lower values (`20%–50%`).
* **Enhanced Tinted Edge Shadows (iOS-style):** Optional matte-tinted top and bottom gradients that blend edge samples with the album's dominant color for vivid yet readable clock and footer contrast instead of pure black.
* **Progressive Far Diffusion (iOS-style):** Optional lightweight atmospheric blur stage (`64×85`) that dissolves distant blur areas behind the clock and footer into a smooth color mist, scaling gracefully with your blur intensity setting.
* **1:1 Square Cover Mode:** Option to display full `1:1` square covers without side cropping, automatically prioritizing official `1:1` animated `.m3u8` streams when available.
* **Independent Home Screen Framing:** Customize vertical position, blur intensity, and cover expansion independently for Lockscreen and Home Screen with a synchronized `260ms` unlock animation.
* **Offline-First Auto Mode:** Shows your media player's local cover immediately on track change, then upgrades smoothly (`350ms` crossfade) to the official online animated or `1000×1000` artwork—staying seamlessly local on slow or unstable networks.

---

## 🚀 Key Features

### 🎨 Visual & Rendering Engine (OpenGL ES 2.0 + ExoPlayer)
* **Animated & High-Res Artwork:** Fetches official animated `.m3u8` covers (`3:4` portrait and `1:1` square) and `1000×1000` static covers with regional catalog priority (`Device Country → US → JP`) and smart ranking for remixes, deluxe editions, and live versions.
* **Silky Mirrored Gaussian Blur:** Multi-stage GPU blur (`256×340`) with smooth seam blending, adjustable intensity (`60%–100%`), saturation boost (`0%–60%`), and optional progressive far diffusion.
* **Full Framing Control:** Independent vertical offset and cover expansion (up to `95%` of screen height), cover dimming (`0%–40%`), top/bottom readability gradients (classic dark or iOS-style matte tint), and subtle breathing zoom animation for static covers.
* **Landscape & Tablet Support:** Automatically adapts to `1:1` framing with mirrored side blur and adjustable horizontal positioning.
* **Smooth Transitions:** `350ms` crossfade between songs and `260ms` transition between Lockscreen and Home Screen.
* **Pixel 7+ Dynamic Colors (Material You):** Exclusive option to extract lockscreen Material You colors from the active cover (with a 60-second cooldown to protect CPU performance).

### ⚙️ Behavior & Home Screen Modes
* **Home Screen Diffusion (Blur):** Fills your Home Screen with a soft, dimmed Gaussian blur of the current album cover for clean icon readability, with an adjustable brightness slider (`40%–100%`) and independent standby photo.
* **Lockscreen-Only Mode:** Keeps a custom static photo on your Home Screen for devices/ROMs that only allow applying Live Wallpapers to both screens together.
* **Custom Standby Wallpapers:** Built-in interactive lossless PNG cropper (drag and pinch-to-zoom) for Lockscreen, Home Screen, and Home Diffusion standby photos.
* **Pause Handling:** Configurable standby delay (`5s`, `15s`, `30s`, `1 min`) or option to **keep the last album cover active when paused**.
* **Ignored Apps:** Exclude specific apps (such as YouTube, Reels, or browsers) so only your music players trigger artwork changes.

### ⚡ Network, Battery & System Tools
* **3 Artwork Search Modes:**
  * **Online:** Always searches online for official animated (`.m3u8`) and `1000×1000` static covers.
  * **Auto (Offline-First):** Displays the player's local artwork immediately and upgrades via crossfade once online artwork loads; falls back automatically on slow connections.
  * **Offline (100%):** Skips all network requests and uses exclusively the local notification artwork.
* **Data & Battery Protection:** Optional **Wi-Fi Only** mode for animated covers, automatic animation freeze in **Android Battery Saver**, and zero rendering while the screen is off.
* **Smart Caching:** Persistent disk and RAM caching for `.m3u8` links and covers with live storage usage display and one-tap cache clearing.
* **Settings Backup (`.json`):** Export and import all preferences and ignored apps with backward compatibility.
* **Built-in Tools:** Live **Media Diagnostics** inspector (tap to copy metadata), **GitHub Update Checker** (with optional daily background notifications), and in-app **FAQ**.
* **Localized:** Full support for **English**, **Portuguese**, and **Spanish**.

---

## 📲 Installation & Setup

1. Download the latest signed `.apk` from the [**Releases**](https://github.com/lviniciuss-maker/MusicWallpaper-v2/releases/latest) page and install it on your device (Android 10+).
2. Open **MusicWallpaper**, go to the **System** tab (or tap the status bar at the top), and tap **Configure Permission** to grant **Notification Access** so the app can read active media sessions.
3. *(Optional)* In the **Behavior** tab, pick your standby wallpaper photo(s) and configure **Ignored Apps**.
4. Tap **Set Live Wallpaper** at the top of the app and apply **MusicWallpaper** to your Lockscreen (or Home and Lock screens).

---

## ⚠️ Unlocking "Restricted Setting" on Android 13+

When installing APKs outside the Google Play Store, Android restricts **Notification Access** by default.

### Option A — Directly on your phone
1. Inside MusicWallpaper, tap **Configure Permission** and tap on **MusicWallpaper** (tap **OK** when the *Restricted setting* warning appears).
2. Open Android **App Info** for MusicWallpaper (you can use the shortcut inside the app's help dialog).
3. Tap the **3 dots (`⋮`)** in the top-right corner and select **Allow restricted settings**.
4. Return to **Notification Access** and enable **MusicWallpaper**.

### Option B — Via ADB (PC, Shizuku, or Termux)
```bash
adb shell appops set com.lucasvinicius.musicwallpaper2 ACCESS_RESTRICTED_SETTINGS allow
adb shell cmd notification allow_listener com.lucasvinicius.musicwallpaper2/com.lucasvinicius.musicwallpaper2.MusicNotificationListener
```

---

## 🎧 Supported Media Players

MusicWallpaper works with any Android app that publishes a standard `MediaSession`, including:
* Spotify, Apple Music, YouTube Music, Tidal, Amazon Music, Deezer, SoundCloud, Bitchord, Cider, Poweramp, Musicolet, and more.

---

## ☕ Support the Project

MusicWallpaper is completely free, open-source, and ad-free. If you enjoy using it and would like to support ongoing updates:

* **PayPal:** [Donate via PayPal](https://www.paypal.com/donate/?business=6J6ACS6XFSFYE&no_recurring=0&currency_code=BRL)
* **Pix (Brazil — Random Key):** `f73342e6-86cb-412c-aa5f-1ea2f1faf763`

---

## 🙏 Credits

* Animated artwork lookup powered by [artwork.m8tec.top](https://artwork.m8tec.top/) and iTunes catalog APIs.
* Built in Kotlin with Android OpenGL ES 2.0 and Media3 ExoPlayer.
