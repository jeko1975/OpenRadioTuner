<p align="center"><img src="branding/logo.svg" width="420" alt="OpenRadioTuner"></p>

<p align="center"><b>Internet radio for Android, Android Auto and Windows.</b> Free, no ads, no account. · <a href="README.it.md">Italiano</a></p>

<p align="center"><a href="https://github.com/jeko1975/OpenRadioTuner/releases/latest"><b>Download for Android and Windows</b></a></p>

<p align="center">
  <img src="docs/demo/openradiotuner-demo.webp" width="800" alt="Animated demo of OpenRadioTuner: stations by genre, search, animated styles, equalizer and 30 seconds back on Windows, then the phone app and Android Auto">
  <br><a href="https://github.com/jeko1975/OpenRadioTuner/raw/main/docs/demo/openradiotuner-demo.mp4">Download the video</a> (MP4, no sound)
</p>

- **Every station of your country**, or of several, from the public [Radio Browser](https://www.radio-browser.info) directory: popular, by genre, A–Z, search.
- **Themed channels**: when a broadcaster has more channels in the directory, a button under the large animation lists them all.
- A few themed channels Radio Browser lacks (RTL 102.5 Caliente, Napulè…) come with the app.
- **Add a station**: those missing from the directory, by their stream address or just the address of their website (in the settings): the app looks for the stream in the page, in its player and in the directory, and finds it for most stations, not all. On Android you can also share the page from the browser.
- **Favourites** in the order you like (drag them), also in groups, with station logos and the title of the song when the station sends it.
- **Sleep timer**: the volume fades out and the radio stops.
- **Alarm** with your own station, once or on the days you choose: the volume rises slowly, and *10 more minutes* puts it off. If the station does not answer, a tone plays. On Windows the program must be open and the computer awake.
- **Chromecast**: the station plays on the speaker or TV in your network, and the phone or the computer is the remote control. There you get no song titles, no equalizer and no going back 30 seconds, and a few stations may refuse. New, and so far tried only with a simulated Chromecast: [tell us](https://github.com/jeko1975/OpenRadioTuner/issues) how it goes with yours.
- **Resumes with your car's Bluetooth** (Android, off until you turn it on in *Settings → Listening*): if the radio was playing when you left the car, it starts again when you come back.
- **Home screen widget** (Android), and your stations as icons on the Home screen.
- **Recent stations and songs heard**, to search on the web or copy; **Surprise me** when you cannot decide.
- **Save your favourites** to a file that works on both Android and Windows. It also reads M3U, PLS and OPML lists from other players, and saves M3U.
- **Pause and go back 30 seconds** on live radio, then return to live. On Android turn it on in *Settings → Listening*: it uses data while paused.
- **Media keys** of the keyboard and headset buttons: pause, play, next and previous station.
- **Equalizer**: seven bands and ready-made settings, on Android (also while in the car) and Windows.
- **Twenty-two animated styles**: sound bars, magic eye, VU meters, turntable, cassette, flames, city at night, piano, lava lamp… moving with the sound.
- English, Italian, French, German, Spanish.

It needs an internet connection: it is not an FM or DAB receiver.

## Android and Android Auto

<img src="docs/telefono.png" height="330" alt="OpenRadioTuner, Android: popular stations with the player bar, full player with the turntable, equalizer, 80s car stereo style"> <img src="docs/auto.png" height="330" alt="Popular stations on the Android Auto screen">

Android 8 or later. In the car it is a music app: browse favourites, popular stations and genres from the car screen, use the steering wheel
buttons, or ask the assistant for a station. The bar at the bottom opens the full player, with the animated style and the equalizer; with the phone on
its side, and on tablets, the style also shows large next to the stations. The twenty-two styles are on the phone: Android Auto draws music apps its own way.

Android Auto hides apps that do not come from the Play Store. To see it: Android Auto settings → tap *Version* ten times → ⋮ → *Developer
settings* → *Unknown sources*, then enable it in *Customize launcher*. On some phones this is not enough: `tools/installa.ps1` installs it from the PC declaring the Play Store as its source. In some cars Android Auto hides it even so, because it asks the Play Store whether the app really came from there (seen on a Pixel 7).

Build: `android/build.ps1` (JDK 21, Android SDK 35, Gradle 8.14), or `gradle assembleDebug` inside `android`.

## Windows

<img src="docs/windows.png" width="760" alt="OpenRadioTuner on Windows: favorites on the left, stations in the middle, large animated style on the right, player at the bottom with a small one">

One file, `OpenRadioTuner.exe`, nothing to install: Windows 10 or 11 with WebView2, already part of the system. Favourites and settings are in
`%LOCALAPPDATA%\OpenRadioTuner`. The program is not signed, so SmartScreen may warn at the first start.

Build: `windows/build.ps1` (Python 3.14). The window is a page served to itself on `127.0.0.1`, behind a random key.

## Privacy

No statistics and no server of ours. The app talks to Radio Browser for the list, to the station you listen to, and to station sites for the logos.
What you listen to is not reported to anybody. Details in the [privacy policy](PRIVACY.md).

## Layout

| Folder | |
|---|---|
| `android/` | The Android app (Kotlin, Media3) |
| `windows/` | The Windows app (Python, WebView2) and its tests |
| `tools/comuni.py` | Takes texts, genres and looks from the Android sources for Windows, so they stay the same |
| `branding/` | Logo and icons; `genera.py` draws them all |

The tuner was born inside [OpenBoxAuto](https://github.com/jeko1975/OpenBoxAuto). License: [GPL-3.0](LICENSE). Station names and logos belong to their owners. Flags on Windows: Noto Color Emoji by Google, [SIL OFL 1.1](windows/web/bandiere-licenza.txt).
