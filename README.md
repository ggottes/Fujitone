<div align="center">

<img src="Logo.png" alt="Fujitone icon" width="160" />

# Fujitone

### An Apple Music client for Android

**Lossless. Spatial. Beautiful.**

Built on **[BitChord](https://github.com/kushagrasinghx/BitChord)** — thank you to Kushagra Singh and the BitChord contributors.

<br/>

[![Latest release](https://img.shields.io/github/v/release/ggottes/Fujitone?include_prereleases&style=for-the-badge&labelColor=0d1117)](https://github.com/ggottes/Fujitone/releases)
[![Beta](https://img.shields.io/badge/status-beta-orange?style=for-the-badge&labelColor=0d1117)](#beta)
[![License](https://img.shields.io/github/license/ggottes/Fujitone?style=for-the-badge&labelColor=0d1117)](https://github.com/ggottes/Fujitone/blob/main/LICENSE)
[![Downloads](https://img.shields.io/github/downloads/ggottes/Fujitone/total?style=for-the-badge&labelColor=0d1117)](https://github.com/ggottes/Fujitone/releases)

<br/>

[**Download**](#download) · [**Screenshots**](#screenshots) · [**Features**](#features) · [**Building**](#building) · [**Disclaimer**](#disclaimer)

</div>

> [!IMPORTANT]
> Fujitone is an independent, community-built Apple Music client for Android. It is **not** affiliated with, endorsed by, or connected to Apple Inc. in any way. You need your own Apple Music subscription, and you are responsible for how you use the app.

---

## Screenshots

<div align="center">

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/home.jpg" alt="Fujitone Home screen" width="330" />
      <br/><sub><b>Home</b> — personalized shelves, recents, and top picks</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/now-playing.jpg" alt="Fujitone Now Playing screen" width="330" />
      <br/><sub><b>Now Playing</b> — Dolby Atmos, synced lyrics, and output info</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/radio.jpg" alt="Fujitone Radio screen" width="330" />
      <br/><sub><b>Radio</b> — Apple Music 1, live stations, and latest episodes</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/search.jpg" alt="Fujitone Search screen" width="330" />
      <br/><sub><b>Search</b> — songs, albums, artists, and playlists</sub>
    </td>
  </tr>
  <tr>
    <td align="center" colspan="2" width="100%">
      <img src="docs/screenshots/artist.jpg" alt="Fujitone Artist screen" width="330" />
      <br/><sub><b>Artist</b> — essential albums, singles, and more</sub>
    </td>
  </tr>
</table>

</div>

---

<h1 id="features" align="center">Features</h1>

<table>
  <tr>
    <td width="50%" valign="top">

#### 🎧 Apple Music, the way it should sound
- **Native Apple Music catalogue** — search, browse, charts, radio, playlists, artists, albums and your library.
- **Lossless & Hi-Res Lossless** — ALAC up to studio masters when your subscription and the track support it.
- **Dolby Atmos** — E-AC-3/JOC decoding with binaural, downmix and multichannel output modes.
- **Bit-perfect USB output** — send lossless audio to a USB DAC at the track's own rate and bit depth.
- **Built-in Go PCM engine** — decodes and renders audio on-device, with scope-aware disk caching and offline playback.
- **Apple Digital Master, Dolby Atmos, Lossless and Hi-Res badges** throughout the catalogue.

#### ☁️ Offline & library
- **Downloads 2.0** — Standard, High, Lossless and Hi-Res Lossless quality tiers, plus Atmos mode choices (off, headphone binaural, speaker downmix, EC-3 capable devices).
- **Smart offline storage** — per-format storage breakdown, upgrade-to-lossless, prefetch heating and one-tap cache controls.
- **Playlists** — create, rename, reorder, pin and edit your own playlists, with optimistic updates and rollback on failure.
- **Pinned library** — pin your favourite songs, albums, artists and playlists to the top of your library.
- **Local music** — bring your own files into your library alongside Apple Music.
- **Persistent queue** — your queue, position, shuffle state and playback window survive app restarts.

    </td>
    <td width="50%" valign="top">

#### 📝 Lyrics & Now Playing
- **Apple TTML lyrics** — word-by-word synced lyrics with karaoke highlighting.
- **Lyrics tools** — translation, romanization, lyric sharing and multiple provider fallbacks.
- **Motion artwork** — animated album covers on the Now Playing screen.
- **Dynamic theming** — Material colour palettes extracted from your current artwork.
- **Frosted glass UI** — translucent, edge-to-edge Material 3 design.
- **Playback controls** — shuffle, repeat, crossfade, automix, sleep timer, equalizer, playback speed and skip silence.
- **Stats for nerds** — codec, bit depth, sample rate, channels and signal path at a glance.
- **Output picker** — local device, Bluetooth, USB DAC and more.

#### 🔗 Integrations
- **Last.fm & ListenBrainz scrobbling**
- **Discord Rich Presence** — live track, artist and progress.
- **Listen Together** — listen in sync with friends.
- **Apple Music account** — sign in with your Apple ID; multiple accounts supported.
- **22 languages** — Turkish, English, German, Spanish, French, Japanese and many more.
- **Phone, TV and Wear OS builds** in the same repository.

    </td>
  </tr>
</table>

---

<div align="center">

<h1 id="download">Download</h1>

**Fujitone 0.7.0 Beta** is the first public beta release.

<a href="https://github.com/ggottes/Fujitone/releases">
  <img src="https://img.shields.io/badge/Download-APK-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=0d1117" alt="Download APK" />
</a>

</div>

Grab the latest APK from the **[Releases](https://github.com/ggottes/Fujitone/releases)** page:

- `Fujitone-0.7.0-beta_arm64-v8a.apk` - signed release build for modern 64-bit ARM phones (smaller download).
- `Fujitone-0.7.0-beta_universal.apk` - signed release build containing all packaged ABIs; use this if the arm64 build does not install on your device.

**Requirements:** Android 8.0 (API 26) or newer, an active Apple Music subscription, and an internet connection for streaming (unless you have downloaded your music).

To install, enable **Install unknown apps** for your browser or file manager, open the APK and confirm. Fujitone checks GitHub for updates on launch and can install newer beta builds from inside the app.

---

<h1 id="building" align="center">Building from source</h1>

### Prerequisites

- **JDK 17**
- **Android SDK** with platform 37 (compile) and build-tools
- **Go 1.24+** with `gomobile` for the Go core (`core/`)
- **CMake 3.22.1** for the native audio bridge

### Steps

```bash
# 1. Clone
git clone https://github.com/ggottes/Fujitone.git
cd Fujitone

# 2. Configure local.properties (SDK path, optional Last.fm/Listen Together credentials)
#    or set ANDROID_HOME in your environment.

# 3. Build the Go core AAR if you changed core/ (optional, prebuilt AAR is checked in)
./tools/build-core.sh   # or tools/build-core.ps1 on Windows

# 4. Run unit tests
./gradlew :shared:jvmTest :sharedUi:jvmTest :app:testDevDebugUnitTest

# 5. Build the debug app
./gradlew :app:assembleDevDebug

# 6. Build a signed release (needs keystore.properties + your own keystore)
./gradlew :app:assembleProdRelease
```

Signing details live in `keystore.properties` (see `keystore.properties.example`). **Never commit your keystore or passwords** — both are ignored by git.

---

<h1 id="beta" align="center">Beta notes</h1>

Fujitone is in **beta**. Expect rough edges and occasional regressions as newer Apple Music features are still being matched.

- Current version: **0.7.0-beta** (version code 49).
- The app targets Android 16 (API 36) and runs on Android 8.0+.
- Feedback, bug reports and device compatibility reports are welcome in [Issues](https://github.com/ggottes/Fujitone/issues). Please include your phone model, Android version and whether the track was lossless or Dolby Atmos.

---

<div align="center">

<h1 id="credits" align="center">Built on BitChord</h1>

Fujitone is a fork and continuation of **[BitChord](https://github.com/kushagrasinghx/BitChord)** by Kushagra Singh, with a complete Apple Music playback stack, Go PCM engine and a redesigned UX added on top. BitChord is the base of this app — thank you to Kushagra Singh and all upstream contributors.

Lyrics provider and open-source credits are preserved in the source headers and in the app's About screen.

---

<h1 id="disclaimer" align="center">Disclaimer & Legal</h1>

- **No affiliation:** Fujitone is not affiliated with, endorsed by, sponsored by, or connected to Apple Inc., Dolby Laboratories, or any music rights holder. Apple Music and related marks are trademarks of Apple Inc.
- **No media hosting:** Fujitone does not host, upload or distribute copyrighted music. It acts as a client for Apple's music service using an account you own, and can play media stored on your own device.
- **Personal use:** The app is provided for personal, educational and interoperability purposes. You are responsible for complying with Apple's terms and the copyright laws in your jurisdiction.
- **No warranty:** Fujitone is free software provided "as is", without warranty of any kind.

---

<h1 id="license" align="center">License</h1>

Fujitone is free software licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE). Components adapted from AGPL-3.0 licensed projects remain under AGPL-3.0 as noted in their source headers.

</div>
