<h1 align="center">musicaholic</h1>

<p align="center">
  An open-source Android music client for <b>Spotify</b> and <b>YouTube Music</b> in Liquid Glass, featuring <b>1-tap E2EE Group Jam</b> and <b>on-device taste personalisation</b>.
</p>

<p align="center">
  <a href="https://github.com/Jayesh456654/musicaholic/releases/latest"><img src="https://img.shields.io/github/v/release/Jayesh456654/musicaholic?label=release&style=flat-square" alt="Latest release"></a>
  <a href="https://github.com/Jayesh456654/musicaholic/releases"><img src="https://img.shields.io/github/downloads/Jayesh456654/musicaholic/total?style=flat-square" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square" alt="Android 8.0 or later">
  <a href="LICENSE"><img src="https://img.shields.io/github/license/Jayesh456654/musicaholic?style=flat-square" alt="Licence"></a>
  <img src="https://img.shields.io/badge/Group%20Jam-E2EE%20%C2%B7%2010%20Users-0A84FF?style=flat-square" alt="Group Jam E2EE">
</p>

<p align="center">
  <a href="#download"><b>Download</b></a> &middot;
  <a href="#architecture"><b>Architecture</b></a> &middot;
  <a href="#features"><b>Features</b></a> &middot;
  <a href="#first-launch"><b>First Launch</b></a> &middot;
  <a href="#faq"><b>FAQ</b></a> &middot;
  <a href="#building-from-source"><b>Building</b></a> &middot;
  <a href="#open-source-components--licence"><b>Licence</b></a>
</p>

---

## Download

1. Download the signed **`musicaholic-v2.14.1-arm64-v8a-release.apk`** from [Releases](https://github.com/Jayesh456654/musicaholic/releases/latest).
2. Requires **Android 8.0+** (`arm64-v8a` covers modern 64-bit Android devices; multi-ABI builds can be triggered via CI).
3. Application ID: `com.musicaholic.app` (dev flavour `.jam`).

---

## Architecture

```mermaid
flowchart LR
    UI["Compose Liquid Glass UI"] --> MS["MediaSession & Media3"]
    MS --> PS["PlaybackService"]
    PS --> MB["MusicBackend Interface"]

    MB --> SB["SpotifyBackend"]
    MB --> YB["YouTubeBackend"]

    SB --> LS["Rust librespot-core via JNI"]
    SB --> SO["Soloist 64-bit Runtime (Optional)"]
    SB --> WSDK["Web Playback SDK Recovery"]

    YB --> EXO["Media3 ExoPlayer"]
    YB --> NPE["NewPipeExtractor (Anonymous Streams)"]
    YB --> IT["InnerTube Module (Account Library)"]

    PS --> JAM["Group Jam Session Engine"]
    JAM --> RELAY["Cloudflare Workers Relay (AES-128-GCM WSS)"]
    JAM --> LAN["Direct Wi-Fi / Hotspot TCP (Port 47120)"]

    UI --> TASTE["SmartTasteEngine (On-Device Ranking)"]
```

---

## Features

### Two Sources, One Unified Client

- **Spotify & YouTube Music** in a single Liquid Glass interface — chosen at first launch and switchable anytime in **Settings**.
- **Spotify:** Connects to your account, playlists, library, mixes, and Spotify Connect targets (requires Spotify Premium).
- **YouTube Music:** Full catalogue and music video playback immediately with zero login required; optional Google sign-in unlocks your synced library, playlists, and followed artists.

### Dual Spotify Playback Engines

- **Native librespot core (Rust via JNI):** Built-in low-overhead engine supporting up to 320 kbps Ogg Vorbis streaming across all supported devices, out of the box.
- **Experimental Soloist Runtime (64-bit arm64):** Optional guided runtime offering lossless FLAC output, automix playlist transitions, DJ voice integration, smart shuffle, and volume normalisation, paired with `MulticastLock` Wi-Fi discovery fixes.
- Downloaded tracks and local files automatically route seamlessly without breaking your queue.

### 1-Tap Encrypted Group Jam (Up to 10 Listeners)

| Capability | Anywhere Mode | Local Wi-Fi / Hotspot Mode |
| :--- | :--- | :--- |
| **Transport** | WebSocket over TLS (`wss://`) | Direct LAN TCP socket (`47120`) |
| **Endpoint** | `musicaholic-jam-relay.musicaholic.workers.dev` | Peer-to-peer on shared network |
| **Privacy** | `AES-128-GCM` end-to-end encrypted payloads | Local LAN broadcast only |
| **Sync Precision** | `800 ms` heartbeat + `300 ms` drift seek + guest clock offset compensation | Same timing engine |
| **Shared Queue UI** | 3D interactive `DepthCarousel` blending everyone's picks | Same shared queue deck |

- **Zero configuration:** Tap once to host a Jam, share the deep link (`musicaholic://jam?...`) or QR code, and friends join directly without registering accounts or typing relay URLs.
- Rate-limited relay (`262 KB` max message size, `30` messages per `5 s` window per peer).

### India Regional Onboarding & Smart Taste Engine

- **First-launch taste setup:** Choose your preferred music languages (Hindi, English, Punjabi, Tamil, Telugu, Marathi, Kannada, Malayalam, Bengali, Gujarati, and more) and pick **5+ favourite artists**.
- **Unwanted genre filtering:** Automatically suppresses unselected regional catalogues across **Home**, **Smart Mix**, and **Group Jam** suggestions.
- **On-device SmartTasteEngine:** Scores candidate tracks locally from your play history, explicit queue additions, and early skips (`< 20 s` penalty) into dynamic time-aware shelves (**Morning Mix**, **Afternoon Flow**, **Evening Mix**, **Late Night Vibe**).

### Liquid Glass UI & Experience

- Adaptive Liquid Glass design on Android 8.0+, upgraded with real-time **AGSL refraction shaders** on **Android 13+**.
- Adjustable frosted blur, refraction strength, glass styles (`Transparent`, `Blur`, `Liquid`), and performance/balanced/quality rendering profiles under **Settings &rarr; App &rarr; Appearance &rarr; Glass**.
- Floating bottom capsule navigation (**Home &middot; New &middot; Radio &middot; Jam &middot; Library &middot; Search**), OLED pure black mode, and **13 interface languages**.

### Player, Audio Quality & Effects

- **High Audio Quality by Default:** Out-of-the-box `Quality.High` (`librespot`) and `YouTubeQuality.HIGH` presets.
- Looping Canvas / animated artwork behind controls, seamless audio-to-music-video switching with Picture-in-Picture, crossfade with silence trimming, live stream format/bitrate badge, and customizable sleep timer (`5–60 min` or end-of-track).
- **DSP Audio Effects:** Independent playback speed and pitch controls powered by **Bungee**, custom reverb presets (*Slowed + Reverb* in one tap), karaoke vocal attenuation, per-output custom EQ curves, Bluetooth audio/lyrics delay calibration, and EBU R128 loudness matching for local files.

### Synced Lyrics & Library Management

- Word-by-word and line-by-line synced lyrics across LrcLib, BetterLyrics, KuGou, Spicy Lyrics animations, and LyricsOvh, plus inline translations and Latin romanisation (pinyin, kana, Hangul).
- Full local `.lrc` / Enhanced LRC and embedded audio tag lyrics support.
- Manage playlists, follow artists, inspect album release dates, browse local audio files (`READ_MEDIA_AUDIO`), search with local history, and cache/download tracks for offline playback (with deduplication and Wi-Fi-only guard).

---

## First Launch

1. Open **musicaholic** and pick your starting source (**YouTube Music** works immediately without an account; **Spotify** uses your Premium login / Connect setup).
2. Complete the **Language & 5-Artist Taste Picker** so your dashboard and Smart Mix start tailored to what you actually listen to.
3. Customise **Liquid Glass** intensity, **Equalizer**, or start a **Group Jam** directly from the floating bottom bar.

---

## FAQ

- **Does YouTube Music require login or ads?**
  Public search, streaming, radio, and discovery work anonymously via NewPipeExtractor without ads. Sign in only if you want your personal YouTube Music playlists and liked songs synced.
- **Can I get lossless audio on YouTube Music?**
  YouTube streams compressed audio (`Opus` / `AAC`), capped upstream by Google's servers (`~128 kbps` free, higher on YouTube Music Premium accounts). Lossless `FLAC` requires Spotify's Soloist engine on a supported 64-bit device.
- **Who can read my Group Jam data on the relay?**
  Neither Cloudflare nor anyone sniffing the relay: room titles, member names, and playback states are encrypted (`AES-128-GCM`) on-device before hitting the WebSocket.
- **Can I self-host the Jam relay?**
  Yes. Deploy `jam-relay/worker.js` to your own Cloudflare Workers free plan (`npx wrangler deploy`) or run `node jam-relay/server.mjs`, then paste your URL in **Jam &rarr; Anywhere**.

---

## Building from Source

Full architecture internals and code notes live in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

### Prerequisites

- **Android SDK:** Compile SDK `37`, Target SDK `35`, Min SDK `26`, NDK `28.2.13676358`, CMake `3.22.1+`
- **Java:** JDK `17` or `21` (Gradle `9.3.0`)
- **Rust:** `1.86+` with `cargo-ndk` and Android targets (`aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`)

### Build & Test Commands

```bash
# Add Rust Android targets once
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk

# Run JVM unit test suite (180 tests across 32 suites)
./gradlew :app:testDebugUnitTest

# Build Release APK (reads optional local keystore.properties, falls back to debug signing otherwise)
./gradlew :app:assembleRelease
```

### Jam Relay Development (`jam-relay/`)

```bash
cd jam-relay
npm install
PORT=8080 node server.mjs   # Local Node.js relay
# OR deploy to Cloudflare Workers:
npx wrangler deploy
```

---

## Open-Source Components & Licence

**musicaholic** is free software licensed under **GNU GPL-3.0-or-later** — see [LICENSE](LICENSE) and [NOTICE](NOTICE) for full legal terms and copyright notices.

| Component | Licence | Usage |
| :--- | :--- | :--- |
| **librespot** | MIT | Native Rust Spotify audio streaming core |
| **Metrolist / innertube** | GPL-3.0 | Authenticated YouTube Music API integration |
| **NewPipeExtractor** | GPL-3.0 | Anonymous YouTube Music metadata & stream resolution |
| **Bungee** | MPL-2.0 | High-quality audio time-stretching & pitch shifting |
| **Spicy Lyrics (Compose port)** | AGPL-3.0 | [`LyricsView.kt`](app/src/main/java/dev/lelonio/square/ui/player/LyricsView.kt) word-synced lyrics renderer (combined per GPL/AGPL Section 13) |
| **AndroidLiquidGlass & shaders** | Apache-2.0 / MIT | Liquid Glass surface rendering & AGSL materials |
| **Phosphor Icons** | MIT | UI iconography |
| **Rive Android & Roboto Flex** | MIT / OFL-1.1 | Rich story cards & variable typography |
| **ebur128** | MIT | ReplayGain / loudness calculation for local audio |
| **Debian glibc (Soloist runtime)** | LGPL-2.1-or-later / GPL-3.0 | Patched userspace loader & C runtime (see [soloist/README.md](soloist/README.md)) |
