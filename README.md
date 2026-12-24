# Marquee for Android

A native Android app for [Jellyfin](https://jellyfin.org), the free self-hosted media server — the Android
sibling of Marquee for iOS and the Marquee web app. Bring your own server: Marquee doesn't come with one and
doesn't send anything anywhere else.

- **Sign in**: enter your server's address, then pick a "Who's watching?" profile (password if it has one).
- **Home**: a billboard, Continue Watching, Next Up, My List, and New in each movie/TV library. Pull to refresh.
- **Title pages**: Play/Resume, add to My List, overview, seasons and episodes, More Like This.
- **Search** and **My List** tabs.
- **Downloads**: download movies and episodes (title page button, or ⋯ / long-press) and watch them with no
  connection from the **Downloads** tab. Your place is sent to Jellyfin when you're back online. Files the phone
  can't play as-is are converted by the server while downloading. Design and limits: [docs/DOWNLOADS.md](docs/DOWNLOADS.md).
- **Long-press a card** (or ⋯ on a title page / episode) for *Mark as Watched* and *Remove from Continue Watching*.
- **Player** (Media3 / ExoPlayer): plays most files directly (MKV, MP4, WebM; H.264, and HEVC/VP9/AV1 when the
  phone can decode them), otherwise asks Jellyfin for HLS. If direct play fails it retries as a conversion by itself.
  Resumes where you left off, reports progress to Jellyfin every 10 s and on pause/exit, Next Episode button and
  autoplay at the end, audio tracks, subtitles (inside the file, or text subtitles fetched from Jellyfin), playback
  speed, Fit / Fill, Picture in Picture, and headset / media-key controls. The subtitle language you pick is
  remembered for the next title.

Requires Android 8.0+ and Jellyfin 10.9 or newer.

## Connecting to your server

| Your setup | Address to enter |
| --- | --- |
| Same Wi-Fi as the server | `http://192.168.1.10:8096` (your server's local IP; 8096 is Jellyfin's default port) |
| Through the Marquee web container | `http://192.168.1.10:8099/jellyfin` |
| Reverse proxy / domain | `https://jellyfin.example.com`, plus any sub-path |
| VPN (Tailscale, WireGuard, ...) | the server's VPN address, e.g. `http://100.x.y.z:8096` |

`http://` is added if you leave it out. Plain HTTP is allowed because most home servers don't have HTTPS.
The app remembers the address; sign out to change it.

## Build

Needs JDK 17 and the Android SDK (platform 35, build-tools 35). `local.properties` must point at the SDK
(`sdk.dir=/home/you/Android/Sdk`), or set `ANDROID_HOME`.

```bash
./gradlew testDebugUnitTest      # unit tests (API client, playback plan, device profile, formatting)
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`assembleRelease` builds an APK signed with the debug key so it installs on your own phones. Set up a real
signing config before publishing it anywhere.

GitHub runs the unit tests and the debug build on every push to `main` and every pull request.

## Layout

- `app/src/main/java/app/marquee/player/core`: Jellyfin API client, models, device profile, formatting. No Android
  dependencies; covered by the JVM unit tests in `app/src/test`.
- `.../ui`: Compose screens (sign-in, home, title page, search, My List) and shared components.
- `.../player/PlayerActivity.kt`: the ExoPlayer-based player.
- `.../downloads/Downloads.kt`: offline downloads (Media3 DownloadManager and its background service).
- `Session.kt`: signed-in state, stored in app-private preferences (backups disabled so the token isn't copied).

## Not in this version yet

- Downloads: a smaller-quality option, "download season", a Wi-Fi-only switch and resuming after a reboot.
- Skip Intro, trickplay thumbnails, cast pages, genre rows.
- Picture-based subtitles (PGS/VobSub) work when the file plays directly; when Jellyfin has to convert the stream
  they're not offered (the app never asks Jellyfin to burn subtitles into the video).
- Background audio with the screen off, and a lock-screen media notification.
- Android TV / D-pad navigation.

## License

[MITNA-1.0](LICENSE) (MIT + No Anthropic): MIT terms for everyone except Anthropic, PBC and the other parties excluded in Section 2.
