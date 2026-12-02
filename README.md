# Liquid Player

[![CI](https://github.com/guivillar/liquid-player/actions/workflows/ci.yml/badge.svg)](https://github.com/guivillar/liquid-player/actions/workflows/ci.yml) [![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE) [![Release](https://img.shields.io/github/v/release/guivillar/liquid-player)](https://github.com/guivillar/liquid-player/releases/latest)

**Lossless ALAC music player for cheap Android car head units.**

[Português](README.pt-BR.md) · [Download the APK](https://github.com/guivillar/liquid-player/releases/latest) · [Report your head unit](https://github.com/guivillar/liquid-player/issues/new?template=head-unit-report.yml)

Generic Android head units (the ones that replace a car's original radio) usually run Android
10/11 on weak 32-bit ARM chips. Most of them **have no ALAC decoder**, and the music players that do
work aren't built for a 1280×480 touchscreen you use while driving. Liquid Player plays Apple
Lossless (ALAC) files from a USB stick, from 16-bit/44.1 kHz up to 24-bit/192 kHz. When the device
has no ALAC decoder, it uses a minimal FFmpeg build that is verified bit by bit against Apple's
own decoder.

## Features

- **ALAC from 16/44.1 to 24/192**, decoded losslessly. Uses the device's ALAC decoder if it has
  one, and otherwise a bundled FFmpeg 6.0 built with only the ALAC and AAC decoders. The app shows
  which decoder played each track.
- **Verified decoding:** the decoded PCM must have the same MD5 as Apple's reference decoder
  (`afconvert`). A built-in **Full test** repeats this on the device and writes a report to the
  USB stick.
- **USB stick library**, read in three ways that are tested on every launch: direct file access,
  a folder authorized through the Android picker (Storage Access Framework), or Android's media
  library. Many head units block one or two of these, so the app uses whichever one works.
- **M3U/M3U8 playlists** written on other computers: relative, absolute, Windows `E:\…`
  and `file://` paths, UTF-8 or Windows-1252. Matching ignores case and NFC/NFD accent
  differences (macOS writes file names in NFD). Missing tracks are marked instead of breaking
  the playlist.
- **Made for the car:** full-screen player without system bars, large touch targets (96 dp
  controls, 124 dp play button), and layouts for 1280×480 at 160 and 240 dpi.
- **Background playback** with a Media3 `MediaSessionService` and media notification. The queue,
  position, shuffle and repeat survive app restarts and turning the car off.
- **Diagnostics:** a storage report with the exact system errors, mount types and permissions,
  so you can tell why a particular head unit can't see the USB stick.
- Small: about 5 MB APK and about 52 MB of RAM in use.

## Compatibility

| | |
|---|---|
| Android | 7.0+ (`minSdk` 24); targets Android 11 |
| CPU | 32-bit ARM (`armeabi-v7a`). Also runs on 64-bit devices that still support 32-bit apps. |
| Screen | Designed for 1280×480 landscape; works at 160 and 240 dpi |
| Files | ALAC in `.m4a` (16/44.1 → 24/192), AAC |
| Author's test device | Generic Android 11 head unit, ARM32, 2 GB RAM, 1280×480, no steering-wheel buttons |

Tried it on another head unit? Please [file a head unit report](https://github.com/guivillar/liquid-player/issues/new?template=head-unit-report.yml).
It doesn't matter whether it worked or not: every report helps other people choose a player for
their device.

## Verification

From [docs/ETAPA3-RELATORIO.md](docs/ETAPA3-RELATORIO.md) (in Portuguese):

| Test | Result |
|---|---|
| MP4/ALAC metadata reader vs Apple `afinfo` on 359 real files (codec, rate, bits, channels, duration, packets) | 359/359 identical |
| Full decode of ALAC 16/44.1, 16/48, 24/44.1, 24/48, 24/88.2, 24/96, 24/192: MD5 of PCM vs Apple decoder | 7/7 identical |
| Playback with seeking, every format (Android 11 emulator) | 0 underruns |
| 1,261 entries from 12 real playlists resolved to files on the stick | 1,261/1,261 |

## Install

1. Download `LiquidPlayer-<version>-armeabi-v7a.apk` from
   [Releases](https://github.com/guivillar/liquid-player/releases).
2. Copy it to a USB stick, open it with the head unit's file manager and allow installing
   unknown apps if Android asks.
3. On first launch, allow access to media. If the USB stick doesn't show up, the app walks you
   through the other ways to read it.

Full guide (Portuguese): [docs/INSTALACAO.md](docs/INSTALACAO.md).

## Build

On macOS. The scripts download JDK 21, the Android command-line tools and FFmpeg, and nothing they
download is committed:

```bash
tools/baixar-ferramentas.sh     # JDK 21 + Android SDK tools (once)
tools/compilar-ffmpeg.sh        # FFmpeg ALAC/AAC for armeabi-v7a and x86_64 (once)
./gradlew assembleRelease       # APK in app/build/outputs/apk/release/
./gradlew test                  # JVM tests
```

The signing key is **not** in the repository. To produce APKs that update an existing install,
create `keystore.properties` (ignored by Git):

```properties
storeFile=keystore/liquidplayer.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

Without it, debug builds use the default Android debug key and release builds are unsigned.

## Architecture

Kotlin with Android Views (no Compose, to keep startup and memory low on weak hardware) and Media3
ExoPlayer 1.11.1. Modules:

| Module | What it does |
|---|---|
| `:core-metadata` | Pure-Kotlin MP4 reader: tags, cover art, ALAC/AAC parameters |
| `:core-playlist` | M3U/M3U8 parsing and track matching |
| `:core-stats` | Planned: play-count rules and weekly Top 10 (empty for now) |
| `:decoder-ffmpeg` | Media3 FFmpeg audio decoder (from androidx/media, Apache 2.0) |
| `:app` | Player service, USB library, UI, diagnostics |

Design decisions (Portuguese): [docs/ARQUITETURA.md](docs/ARQUITETURA.md).

**About "bit-perfect":** on Android 11 audio goes through the system mixer, which usually resamples
to the hardware rate (often 48 kHz). Liquid Player decodes losslessly and hands over the highest
precision the system accepts, and it shows "file X → system output Y". It does **not** claim
bit-perfect output.

## Roadmap

- Library index with incremental scanning, search, and artist/album views ([#3](https://github.com/guivillar/liquid-player/issues/3))
- Play counts and a weekly Top 10 (`:core-stats`)
- FLAC ([#4](https://github.com/guivillar/liquid-player/issues/4)) and arm64 builds ([#2](https://github.com/guivillar/liquid-player/issues/2))
- More head units confirmed (see the head unit reports)
- English UI; the UI is in Portuguese today ([#1](https://github.com/guivillar/liquid-player/issues/1))

See the [open issues](https://github.com/guivillar/liquid-player/issues). Contributions are
welcome; start with [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[MIT](LICENSE) © Guilherme Villar.

Third-party code keeps its own license:

- `decoder-ffmpeg/`: code from [androidx/media](https://github.com/androidx/media) 1.11.1, under the
  Apache License 2.0; the original notice is at the top of each file.
- **FFmpeg** is not in the repository. `tools/compilar-ffmpeg.sh` downloads it and builds only the
  ALAC and AAC decoders, without GPL or non-free options, so it is under the
  [LGPL 2.1 or later](https://www.ffmpeg.org/legal.html). The release APKs include this library;
  its source and the build script are available here and on ffmpeg.org.
