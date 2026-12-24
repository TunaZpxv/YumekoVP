<div align="center">

<img src="docs/logo.png" alt="YumekoVP Logo" width="140" />

# YumekoVP

**Zero-Plaintext Encrypted Private Video Vault for Android**  
Powered by **Kotlin • Jetpack Compose • Android Keystore AES-256-GCM • [Yumeko Video Player V2.0](https://github.com/TunaZpxv/yumeko-video-player)**

[![License: MIT](https://img.shields.io/badge/License-MIT-E50914.svg)](LICENSE)
[![Release v1.0.0](https://img.shields.io/badge/Release-v1.0.0-brightgreen.svg)](https://github.com/TunaZpxv/YumekoVP/releases)
[![Android API 26+](https://img.shields.io/badge/Android-API%2026%2B-3DDC84.svg)](https://developer.android.com)
[![Kotlin 2.0](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF.svg)](https://kotlinlang.org)

</div>

---

## Overview

**YumekoVP** is an open-source, privacy-first Android video vault. Import any video from your Android Gallery—once encrypted into the vault's sandboxed storage, **your video remains safely inside YumekoVP even if you delete the original from your Gallery**.

Videos are never written to disk in plaintext, even during playback. Instead, YumekoVP streams on-the-fly decrypted byte ranges directly into the embedded [**Yumeko Video Player V2.0**](https://github.com/TunaZpxv/yumeko-video-player).

---

## Security & Playback Features

- **PIN Lock & Brute-Force Protection:**
  - First-run 4–6 digit PIN setup & confirmation.
  - `PBKDF2WithHmacSHA256` (`120,000` iterations + random `16-byte` salt) PIN verification.
  - Vault master AES-256 key wrapped by **Android Keystore** (`AES/GCM/NoPadding`).
  - Automatic `30s` lockout after 5 failed attempts, `FLAG_SECURE` screenshot/recents blocking, and automatic background lock.
- **Seekable Chunked AES-256-GCM Vault:**
  - Videos are encrypted in `64 KiB` chunks (`YMKV` format) with unique per-chunk nonces (`baseNonce XOR chunkIndex`) and authenticated chunk indices (`AAD`).
  - Enables **O(1) instant seeking** across multi-gigabyte encrypted videos without ever decrypting the full file to disk.
  - Encrypted thumbnails (`.ymkt`) and encrypted index (`vault_index.enc`) with `.nomedia` isolation.
- **Embedded Yumeko Video Player V2.1:**
  - Served over a loopback-only (`127.0.0.1`) ephemeral token-authenticated HTTP `206 Partial Content` Range server.
  - Supports YouTube-style **Inline Small Screen ↔ Fullscreen**, **Swipe-Down to Android Picture-in-Picture (PiP)**, **Quality Selector (`Auto` + resolution tiers)**, **External Dub / Audio Track** & **Subtitle** import via Android's native file picker, `±10s` cumulative seeking, and Night Mode DSP.

---

## Architecture

```mermaid
flowchart LR
    Gallery["Android Gallery (Photo Picker)"] -->|"Stream Encrypt (64 KiB Chunks)"| Vault["Sandboxed .ymkv + .ymkt (AES-256-GCM)"]
    PIN["User PIN (PBKDF2 120K)"] -->|"Unlocks"| Keystore["Android Keystore Master Key"]
    Keystore -->|"Unwraps Vault Key"| Server["127.0.0.1 Loopback Range Server (Token Auth)"]
    Vault -->|"On-the-Fly RAM Decrypt (206 Partial Content)"| Server
    Server -->|"HTTPS/HTTP Local Stream"| Player["Embedded Yumeko Video Player V2.0 (WebView + PiP)"]
```

See [SECURITY.md](SECURITY.md) for the cryptographic specification and threat model.

---

## Build & Test

### Prerequisites
- JDK 17+
- Android SDK (API 35)

### Commands
```bash
# Run unit tests (Chunked AES-256-GCM range decrypt, tamper detection, PBKDF2 PIN)
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug
```

The APK will be generated at `app/build/outputs/apk/debug/app-debug.apk` (or download a prebuilt APK from [Releases](https://github.com/TunaZpxv/YumekoVP/releases)).

---

## License

Licensed under the **MIT License** ([LICENSE](LICENSE)).
