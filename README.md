<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset="branding/logo-scuro.svg"><img src="branding/logo.svg" width="420" alt="OpenRadioTuner"></picture></p>

<p align="center"><b>Internet radio for Android, Android Auto and Windows.</b> Free, no ads, no account. · <a href="README.it.md">Italiano</a></p>

<p align="center"><a href="https://github.com/jeko1975/OpenRadioTuner/releases/latest"><b>Download for Android and Windows</b></a></p>

<img src="docs/windows.png" width="760" alt="OpenRadioTuner on Windows: player on the left, station list on the right">

- **Every station of your country**, or of several, from the public [Radio Browser](https://www.radio-browser.info) directory: popular, by genre, A–Z, search.
- **Favourites**, station logos and the title of the song when the station sends it.
- **Pause and go back 30 seconds** on live radio, then return to live. On Android turn it on in *Settings → Listening*: it uses data while paused.
- **Twelve looks**: equalizer, magic eye, VU meters, turntable, cassette… moving with the sound.
- English, Italian, French, German, Spanish.

It needs an internet connection: it is not an FM or DAB receiver.

## Android and Android Auto

<img src="docs/auto.png" height="300" alt="Popular stations on the Android Auto screen"> <img src="docs/telefono.png" height="300" alt="OpenRadioTuner, Android">

Android 8 or later. In the car it is a music app: browse favourites, popular stations and genres from the car screen, use the steering wheel
buttons, or ask the assistant for a station. The twelve looks are on the phone: Android Auto draws music apps its own way.

Android Auto hides apps that do not come from the Play Store. To see it: Android Auto settings → tap *Version* ten times → ⋮ → *Developer
settings* → *Unknown sources*, then enable it in *Customize launcher*. On some phones this is not enough: `tools/installa.ps1` installs it from the PC declaring the Play Store as its source.

Build: `android/build.ps1` (JDK 21, Android SDK 35, Gradle 8.14), or `gradle assembleDebug` inside `android`.

## Windows

One file, `OpenRadioTuner.exe`, nothing to install: Windows 10 or 11 with WebView2, already part of the system. Favourites and settings are in
`%LOCALAPPDATA%\OpenRadioTuner`. The program is not signed, so SmartScreen may warn at the first start.

Build: `windows/build.ps1` (Python 3.14). The window is a page served to itself on `127.0.0.1`, behind a random key.

## Privacy

No statistics and no server of ours. The app talks to Radio Browser for the list, to the station you listen to, and to station sites for the logos.
What you listen to is not reported to anybody.

## Layout

| Folder | |
|---|---|
| `android/` | The Android app (Kotlin, Media3) |
| `windows/` | The Windows app (Python, WebView2) and its tests |
| `tools/comuni.py` | Takes texts, genres and looks from the Android sources for Windows, so they stay the same |
| `branding/` | Logo and icons; `genera.py` draws them all |

The tuner was born inside [OpenBoxAuto](https://github.com/jeko1975/OpenBoxAuto). License: [GPL-3.0](LICENSE). Station names and logos belong to their owners.
