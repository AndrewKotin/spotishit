<!--
Spotishit - an open music player framework.
Copyright (C) 2026 Spotishit contributors. Portions are derived from the
upstream projects listed in NOTICE.md, whose authors retain their copyright.

This file is part of Spotishit and is distributed under the terms of the
GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
the project root. Spotishit is not affiliated with, endorsed by, or
sponsored by any music streaming service.
-->

# Building & Running Spotishit Desktop

## Requirements

- **JDK 21** (Eclipse Temurin 21 or equivalent; `JAVA_HOME` set or `java` on `PATH`)
  - Quick install on Windows via winget:
    ```powershell
    winget install --id EclipseAdoptium.Temurin.21.JDK --exact
    ```
- **Optional (recommended):** **FFmpeg** on `PATH` (or configured in *Settings → FFmpeg binary path*) to decode AAC/M4A/Opus/ALAC files and HTTP/HTTPS extension streams. WAV, MP3, FLAC, and OGG Vorbis play natively on the JVM without FFmpeg.
- **Optional (for `.msi` / `.exe` packaging on Windows):** WiX Toolset 3.11+ (required by `jpackage`).

---

## Commands (Windows PowerShell)

All commands are run from the `windows/` directory:

```powershell
cd windows
```

### 1. Run all unit tests & compile checks

```powershell
.\gradlew.bat check
```

Runs tests across:
- `:core-domain:test` (queue controller, artist-spaced smart shuffle, repeat modes, session restore, word-synced timing)
- `:core-audio:test` (10-band EQ response, 24 sound scenes, real-time Speed & Pitch WSOLA/varispeed, peak limiter, gapless splicing, DJ crossfade mixer)
- `:core-data:test` (SQLite library/playlists/loudness/play_events stats persistence, JSON settings backup/restore, Smart Cache)
- `:core-lyrics:test` (TTML duet/word-sync, Enhanced LRC, LyricsPlus, BetterLyrics, PaxSenix, NetEase YRC)
- `:core-extensions:test` (Orpheon manifest host-allowlist, GitHub/GitLab/Codeberg URL installer, Mozilla Rhino 1.8.1 hook execution)
- `:core-streaming:test` (5-format Spotify cookie parser, ScrobbleSession, Last.fm MD5 signature, YouTube scorer)
- `:platform-windows:test` (live WinRT Windows 10/11 SMTC COM binding & metadata push)

### 2. Launch the Desktop Application

```powershell
.\gradlew.bat :app-desktop:run
```

### 3. Build Native Windows Installer (MSI / EXE)

```powershell
# MSI installer (requires WiX Toolset on Windows)
.\gradlew.bat :app-desktop:packageMsi

# Portable EXE installer
.\gradlew.bat :app-desktop:packageExe

# Standalone distributable app image (no WiX required)
.\gradlew.bat :app-desktop:createDistributable
```

Outputs are written to `windows/app-desktop/build/compose/binaries/main/`.

---

## Cross-Platform Builds (Linux / macOS)

The same Gradle project builds natively on Linux and macOS:

```bash
cd windows
./gradlew :app-desktop:run
./gradlew :app-desktop:packageDeb   # Linux
./gradlew :app-desktop:packageDmg   # macOS
```

---

## Data & Logs Location

On Windows, Spotishit Desktop stores all user data in:

```text
%LOCALAPPDATA%\SpotishitDesktop\
├── library.db              # SQLite library, playlists, likes, history, measured LUFS
├── settings.json           # Theme, Looks, EQ/FX settings, music folders, cache budget
├── extensions\             # Installed Orpheon JS extensions
├── extensions-data\        # Per-extension sandboxed storage.json & host config
└── cache\
    ├── audio\              # Smart Cache audio streams (LRU managed)
    ├── artwork\            # Extracted album artwork cache
    └── lyrics\             # Cached parsed lyrics documents
```
