# Downloads — design

Watch movies and episodes with no connection, the way Netflix downloads work, minus DRM
(Jellyfin files aren't encrypted, so there's no licence server, expiry or device limit).

## What the user gets

- **Download** on a title page (movies) and in the ⋯ / long-press menu of movies and episodes.
  While it runs, the button shows the percentage; afterwards it offers **Delete download**.
- A **Downloads** tab listing every download with its state (waiting, %, done, failed) and size.
  Tap a finished one to play it, with or without a connection; ⋯ deletes it.
- A progress notification while downloads run; they continue with the app in the background.
- Offline viewing keeps your place: the position is saved on the phone and sent to Jellyfin the
  next time the app is online, so Continue Watching stays right on every device.

## How it works

1. **Choose the file, exactly like playback.** The app asks Jellyfin's `PlaybackInfo` with this
   phone's device profile (codecs, 8-bit-only HEVC, …) and reuses `JellyfinClient.plan()`:
   - plays as-is (`DirectPlay`) → download the original file (`/Videos/{id}/stream.{ext}?static=true`).
     Costs the server nothing and resumes after a dropped connection (HTTP ranges).
   - needs converting → download the HLS stream Jellyfin converts for it (MPEG-TS segments, as the
     player uses). The server converts while the phone downloads; segments are fetched one at a time
     so the conversion is never asked to jump around, and an interrupted download resumes per segment.
     When it finishes or is deleted the app tells Jellyfin to stop that conversion.
   - text subtitles Jellyfin delivers as separate files are downloaded too (as WebVTT). Subtitles inside
     an original file come with the file.
2. **Download with Media3.** `DownloadManager` + a foreground `DownloadService` (already part of the
   Media3 library the app uses; no new dependency). Files go to app-private storage
   (`files/downloads`), never deleted automatically. The title's details (name, artwork ids, runtime,
   resume point) are stored with the download so the Downloads tab and the player work offline.
3. **Play offline.** The player reads through a read-only cache layer: a downloaded title is served
   from the phone; anything else streams as before. A downloaded title always plays from the phone,
   even when online.
4. **Sync progress.** Positions from downloaded playback are queued on the phone and sent to Jellyfin
   (`POST /UserItems/{id}/UserData`) when the app next starts or a downloaded title stops while online.
   Near the end (≥ 95 %) it is marked watched instead.

## Decisions and limits (v1)

- **Quality:** the same choice as streaming (original when the phone plays it). No smaller
  "Standard" option yet: a 1080p film is roughly 2–4 GB.
- **Shows:** episodes are downloaded one by one; no "download season".
- **Signing out deletes all downloads**, since their addresses carry the signed-in token.
- **Converted downloads need the server on** until they finish; the i5-7200U converts ~5× faster than real time.
- **Storage:** no free-space check before starting; a full phone makes the download fail (shown in the tab).
- **No Wi-Fi-only switch** (the server is only reachable at home anyway) and downloads resume only
  while the app or its service is running (no restart after reboot).
