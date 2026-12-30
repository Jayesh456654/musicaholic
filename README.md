# musicaholic

An open-source Android music player built in **Liquid Glass**, supporting **Spotify** (librespot & Soloist) and **YouTube Music**, with **1-tap encrypted Group Jam** for up to 10 people and **India regional taste onboarding**.

---

## Features

### 1. Liquid Glass UI (Android 8.0+ / Enhanced AGSL on Android 13+)
- Floating capsule bottom navigation bar (**Home · New · Radio · Jam · Library · Search**).
- Adjustable frosted blur, refraction, vibrancy, and Performance/Balanced/Quality profiles in **Settings → App → Appearance → Glass**.
- Pure black mode support for OLED screens and 13 interface languages.

### 2. 1-Tap Group Jam (Up to 10 Listeners)
- Listen to the same track in real time across **Spotify** and **YouTube Music**.
- **Anywhere Mode:** Uses an end-to-end encrypted (`AES-128-GCM`) WebSocket relay with zero configuration required.
- **Same Wi-Fi / Hotspot Mode:** Direct LAN TCP socket on port `47120` with zero server required.
- **Tight Sync:** `800 ms` host heartbeat, instant broadcast on play/pause/track switch, `300 ms` drift threshold, and guest clock-offset compensation.
- **3D Depth Carousel ("Everyone's Picks"):** Merges track suggestions from every member in the room into a shared interactive deck.

### 3. India Regional Onboarding & Smart Taste Engine
- First-launch Spotify-style taste setup: choose your music languages (Hindi, English, Punjabi, Tamil, Telugu, Marathi, Kannada, Malayalam, Bengali, Gujarati, etc.) and pick **5+ favorite artists**.
- Filters unselected regional tracks out of **Smart Mix**, **YouTube Home**, and **Group Jam**.
- On-device **SmartTasteEngine** ranks live radio + your library using plays, queue adds, `<20s` skip penalties, and time-of-day mixes (**Morning Mix**, **Afternoon Flow**, **Evening Mix**, **Late Night Vibe**).

### 4. Playback, Quality & Lyrics
- **High Audio Quality by Default** (`Quality.High` / `YouTubeQuality.HIGH`) + **Faithful** effect quality.
- **Two Spotify Engines:** `librespot` out of the box (up to 320 kbps) or experimental **Soloist** (64-bit phones, Spotify Premium + key) with lossless FLAC & improved Wi-Fi multicast Connect discovery.
- Word-by-word and line-by-line synced lyrics with translations, romanisation, and local `.lrc` / embedded tag support.
- Speed, pitch, reverb, custom equalizer curves per audio output, karaoke vocal reduction, offline caching, and Android Auto support.

---

## Download & Install

1. Download the signed `app-arm64-v8a-release.apk` from the **Releases** section of this repository.
2. Requires **Android 8.0+** (`arm64-v8a` covers modern 64-bit Android devices).
3. On first launch, choose **YouTube Music** (plays immediately, Google sign-in optional) or **Spotify** (requires Spotify Premium), then pick your music languages and 5 favorite artists.

---

## Building from Source

- **Requirements:** Android SDK (API 37), NDK `28.2.13676358`, CMake, Rust toolchain with `cargo-ndk` + `aarch64-linux-android` target, JDK 17/21, Gradle 9.3.0.
- **Release signing:** Copy signing details into a local gitignored `keystore.properties` and keep your `.jks` file outside version control.
- **Assemble:**

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

- **Group Jam Relay (`jam-relay/`):** Self-hostable on Cloudflare Workers (`npx wrangler deploy`) or Node.js (`node jam-relay/server.mjs`).

---

## Disclaimer

`musicaholic` is an independent open-source client not affiliated with, endorsed by, or connected to Spotify or Google/YouTube. It is distributed without ads or user telemetry; you use third-party streaming services at your own discretion.

---

## Credits & Attribution

- Created and maintained by **Jayesh** (`@jayesh_o29`) — see [NOTICE](NOTICE).
- Derived from [Square](https://github.com/Lelonio/Square) by Lelonio and contributors.
- Core open-source dependencies: `librespot` (MIT), `Metrolist/innertube` (GPL-3.0), `NewPipeExtractor` (GPL-3.0), `Bungee` (MPL-2.0), `Spicy Lyrics` port (AGPL-3.0), `AndroidLiquidGlass` (Apache-2.0), `Phosphor Icons` (MIT), `ebur128` (MIT).

## Licence

Licensed under **GPL-3.0-or-later**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
