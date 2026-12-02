# Changelog

All notable changes to Liquid Player. Dates are YYYY-MM-DD.

## [Unreleased]

- Licensed under MIT; third-party notices for androidx/media (Apache 2.0) and FFmpeg (LGPL 2.1+).
- The signing key is no longer in the repository (read from a local `keystore.properties`).
- English README, contributing guide, and issue templates (including a head unit report).

## [0.4.1] - 2026-11-17

- Bigger buttons and touch areas for use while driving: 96 dp player controls and 124 dp play
  button (at 160 dpi), taller seek bar with time on both sides, and bigger side menu, list rows,
  mini player and Play/Shuffle buttons.

## [0.4.0] - 2026-11-17

- The USB stick is read in three ways, tested on every launch: direct access (now requesting the
  read permission that 0.3.0 was missing), a folder authorized through the Android picker (SAF),
  and the Android media library. A method that shows folders but no music is rejected.
- New home screen (Playlists, Folders, Tools) with mini player, and a full-screen player
  without system bars.
- Background playback via Media3 `MediaSessionService` with media notification; the queue,
  position, shuffle, repeat and playlist name are restored after restarts.
- M3U/M3U8: UTF-8 with or without BOM, Windows-1252, relative/absolute/Windows/`file://` paths,
  case- and NFC/NFD-insensitive matching, missing tracks marked.
- Storage diagnostics with exact system errors, mount types and permissions.

## [0.3.0] - 2026-11-17

- Audio engine: Media3 ExoPlayer with the device ALAC decoder when available, otherwise FFmpeg 6.0
  built with only the ALAC and AAC decoders.
- Bit-exact verification: decoded PCM MD5 compared with Apple's decoder (7/7 formats from
  16/44.1 to 24/192).
- Pure-Kotlin MP4/ALAC metadata reader (359/359 real files match Apple `afinfo`).
- Built-in Full test and diagnostic reports written to the USB stick.

[Unreleased]: https://github.com/guivillar/liquid-player/compare/v0.4.1...HEAD
[0.4.1]: https://github.com/guivillar/liquid-player/releases/tag/v0.4.1
