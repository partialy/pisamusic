# Pisa Music

[简体中文](./README.md) | English

A cross-platform, multi-source music ecosystem built for learning and technical exchange. It spans a native **Android client**, an **Electron desktop client**, a **Node.js backend service**, a **Web Admin Console**, **embedded business H5 pages**, and a **static official website**, covering multi-source music discovery, lossless playback with software DSP, real-time Listen Together rooms, multi-device cloud sync, operations tooling, and cluster deployment.

---

## Modules Overview

| Module | Directory | Description |
| :--- | :--- | :--- |
| **Android App** | `pm/` | Native Kotlin application featuring dual Classic/Refreshed UI layouts, Media3 playback engine, software DSP, Canvas/Lottie player theme studio, status-bar & Bluetooth car lyrics, and NFC music tags |
| **Desktop App** | `yixi/` | Electron + Vue 3 desktop client with floating desktop lyrics, software DSP, standalone audio analysis lab, local library manager, and auto-updater |
| **Backend Server** | `server/src/` | Node.js + TypeScript service supporting SQLite & MySQL 5.7 dual databases, optional Redis hot cache, Socket.IO real-time rooms, end-to-end encrypted APIs, third-party audio source proxying, and master/worker node separation |
| **Admin Console** | `server/admin/` | React 18 + Ant Design dashboard for live analytics, third-party audio source & credential pool governance, content operations, object storage migration, client diagnostic logs, and schema verification |
| **Embedded H5 & Website** | `server/app-h5/`, `server/frontend-html/` | Client-embedded H5 pages (check-in, quota, redemption, quality guide) and zero-build static official landing/download pages |
| **Shared Protocol** | `shared/pm-action/` | Cross-platform unified action routing and schema validation protocol |

---

## Key Features

### 1. Multi-Source Aggregation & Playback Engine
- **Unified Search & Discovery**: Aggregated track, playlist, and artist search across multiple third-party audio sources, with search suggestions, trending keywords, artist profiles, and album views.
- **Smart Source Fallback & Quality Control**: Multi-tier audio quality selection with dynamic quality catalog inspection; automatic fallback across candidate third-party audio sources when the primary source is unavailable, plus one-tap return to the original source.
- **Resilient Audio Pipeline**: Android Media3 full-speed pre-caching, premature-EOF recovery, and local physical cache-first replay; desktop background full-track completion and automatic skip protection for unavailable tracks.
- **Advanced Queue & Pitch/Speed Control**: Drag-to-reorder main queue, dedicated play-next queue, 100-entry local queue history with one-tap restore, plus independent playback speed (0.5–1.5x) and pitch shifting (±5 semitones).
- **Software DSP V2**: 10-band parametric EQ (with A/B/C banks), high/low-pass filters, tone shaping, stereo field enhancement, 6 algorithmic reverbs, dynamic loudness, and anti-clipping protection with instant dry/wet bypass.

### 2. Lyrics & Visual Experience
- **Multi-Track Lyrics**: Word-by-word and line-by-line synced lyrics with translation and transliteration tracks, spring-physics scrolling, and interlude indicators; manual and batch lyric/cover matching across third-party audio sources for both online and local tracks.
- **Extended Lyrics Surfaces**: Native Android status-bar effect lyrics and AVRCP Bluetooth car lyrics; customizable desktop floating lyrics window.
- **Themes & Audio Visualization**: Light, dark, and system themes; Android player theme center and live custom studio (with online theme packages and ZIP export); desktop AudioWorklet-powered audio analysis lab.

### 3. Real-Time Listen Together & Community
- **Listen Together Rooms**: Socket.IO long-lived rooms with custom names, 4–8 digit room codes, 2–8 participants, toggleable member playback control, low-latency track/seek synchronization, and invite code / link / QR sharing.
- **Comments & Sharing**: Hot/latest comments and threaded replies (supporting images and voice notes) across compatible third-party audio sources, plus QR-enabled track and playlist sharing.
- **Hardware Integration (Android)**: Read and write NFC music stickers to trigger instant full-screen playback.

### 4. Local Library, Cloud Drives & Downloads
- **Local Music Management**: Media library and SAF directory scanning, song/artist/album/folder browsing, JSON backup & incremental restore, and batch lyric/cover matching.
- **Cloud Storage & Shared Library**: Third-party audio source personal cloud drive browsing and playback, alongside a platform-shared cloud music library with user submissions, admin review, and signed asset delivery.
- **Download & Quota System**: Pre-flight quality verification, concurrent download queue, dual account/device quota governance with permanent extra-quota ledger, and automatic cover/tag/lyric embedding.

### 5. Account Sync & Operations
- **Incremental Cloud Sync**: Versioned cursor-based bidirectional sync with tombstones for favorite songs, playlists, and listening history across devices.
- **Operations & Community Tools**: Email/SMS authentication, separated login username and display nickname, native block-based Discover page, 7-day tiered check-in rewards, redemption codes, native FAQ & Q&A comments, and two-way feedback replies.
- **End-to-End Diagnostics**: Dedicated client diagnostic log database with crash spooling, remote policy control, Trace ID timeline inspection, and managed third-party audio source credential pooling with scheduled health checks and contributor rewards.

### 6. Admin Console & Infrastructure
- **Unified Dashboard**: Three-row theme dashboard (Registrations, Active Devices/Users, Website Visits & Downloads) with animated counters, operational alerts, third-party audio source credential pool health, daily link-cache hit rates, and in-app song download trends.
- **Dual-Engine DB & Storage Tooling**: Standalone SQLite and MySQL 5.7 support, full cross-engine migration, backup/restore, and Schema V2 structural verification; Qiniu & Cloudflare R2 routing by usage type, two-way storage migration, and batch image compression.
- **Scalability & Docs**: Master/worker node separation for link resolution, Redis hot caching, scheduled task engine, and built-in searchable API documentation.

---

## Project Structure

```text
pisamusic/
├── pm/                              # Android Client (Kotlin)
│   ├── app/src/main/java/cn/partialy/pm/
│   │   ├── activity/                # Activities & settings screens
│   │   ├── bluetoothlyric/          # Bluetooth car lyrics
│   │   ├── di/                      # Hilt dependency injection
│   │   ├── download/                # Download queue, storage & quota
│   │   ├── localmedia/              # Local library & batch media matching
│   │   ├── logging/                 # Diagnostic log database & upload
│   │   ├── lyric/                   # Lyric parsing, matching & caching
│   │   ├── network/                 # Gateway & third-party audio source adapters
│   │   ├── nfc/                     # NFC music tag read/write
│   │   ├── player/                  # Media3 engine, DSP & source fallback
│   │   ├── statusbarlyric/          # Status-bar lyrics renderer
│   │   ├── sync/                    # Multi-device incremental sync
│   │   └── ui/                      # Home, Discover, Player & Theme Studio
│   └── build.gradle.kts
├── yixi/                            # Desktop Client (Electron + Vue 3)
│   ├── electron/                    # Electron main process, IPC, SQLite & audio source services
│   ├── src/                         # Vue 3 renderer, DSP, audio analysis & views
│   └── web/                         # Floating desktop lyrics window
├── server/                          # Backend & Web Workspace
│   ├── src/                         # Node.js + TypeScript server (routes, services, DB schema, Socket.IO)
│   ├── admin/                       # React Admin Console source
│   ├── app-h5/                      # Client-embedded H5 pages source
│   ├── frontend-html/               # Static official homepage & download site
│   ├── apidoc/                      # Modular server API documentation
│   └── scripts/                     # Schema checks, config guards & maintenance scripts
└── shared/
    └── pm-action/                   # Shared cross-platform action protocol schema
```

---

## Technology Stack

| Component | Stack |
| :--- | :--- |
| **Android (`pm/`)** | Kotlin, Jetpack (ViewModel / Lifecycle / WorkManager / Navigation), ViewBinding + Jetpack Compose, Hilt, Media3 (ExoPlayer), OkHttp + Retrofit, Socket.IO, Coil / Glide, Lottie, SQLite |
| **Desktop (`yixi/`)** | Electron 37, Vue 3, TypeScript, Vite (`electron-vite`), Pinia, Naive UI, Tailwind CSS, Howler.js, Web Audio / AudioWorklet, PixiJS, Socket.IO, Vitest |
| **Backend (`server/`)** | Node.js (≥ 22.16.0), TypeScript, Express 5, Socket.IO, `node:sqlite` + MySQL 5.7 (`mysql2`), Redis, AES-GCM E2E encryption, Qiniu / Cloudflare R2 |
| **Admin (`server/admin/`)** | React 18, TypeScript, Ant Design 5, React Router 7, Recharts, Tailwind CSS, Vite |
| **Embedded H5 (`server/app-h5/`)** | React 19, TypeScript, HeroUI v3, Tailwind CSS v4, Vite |

---

## Getting Started

### Prerequisites
- **Node.js**: `>= 22.16.0` (with `pnpm`)
- **Android**: JDK 11, Android Studio, Android SDK 36 (`minSdk 29`)
- **Database**: Built-in SQLite by default (zero setup); optional MySQL 5.7 & Redis for production

### 1. Backend, Admin Console & Embedded H5

```bash
# Install dependencies
pnpm --dir server install
pnpm --dir server/admin install
pnpm --dir server/app-h5 install

# Configure environment variables
cp server/.env.example server/.env

# Run Server (53380), Admin (5173/partialy/) and H5 (5174/h5/) concurrently
pnpm --dir server dev-all

# Production release build (outputs to server/dist, server/web-admin, server/web-h5)
pnpm --dir server build:release

# Start production server
pnpm --dir server start
```

### 2. Desktop Client (`yixi/`)

```bash
cd yixi
pnpm install

# Development mode
pnpm dev

# Type-check and build
pnpm build:t

# Package Windows installer
pnpm build:win
```

### 3. Android Client (`pm/`)

```bash
cd pm

# Debug build
./gradlew assembleDebug

# Release build (provide signing config via environment variables)
./gradlew assembleRelease
```

---

## Documentation & Architecture

- Server API specifications live under `server/apidoc/` (see `server/apidoc/index.md`) and are also searchable directly inside the Admin Console's built-in API Docs page.
- The system uses a modular multi-source aggregation and routing architecture that encapsulates search, playback, lyrics, comments, playlists, and downloads behind unified abstractions for learning and verification.

---

## Disclaimer & License

This project is intended solely for personal learning, technical research, and architectural communication. It does not host or distribute copyrighted third-party audio content; all third-party audio source integrations rely on external endpoints or user-supplied configurations. Please respect the terms of service and intellectual property rights of all third-party audio source platforms, and do not use this project for commercial or infringing purposes.
