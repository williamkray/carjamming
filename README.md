# CarJamming

![CarJamming browsing a music library](assets/carjamming/play/screenshots/2-album.png)

CarJamming is a music player for [Jellyfin](https://jellyfin.org) or Subsonic servers, built for cars with
Android Automotive OS (Google built-in). Sign in to your own server and browse, play and shuffle
your library from the car's screen.

CarJamming is a fork of [Shark Marmalade](https://github.com/bendardenne/sharkmarmalade) by
Benoît Dardenne. All the core of the app is his work; this fork adds changes made while getting it
to behave on a Volvo V60, most of which are intended for upstream.

## What's different from Shark Marmalade

- **Streaming format** setting: stream as AAC or Opus over HLS, so transcoded tracks can be
  seeked, resume at the right position, and survive the network dropping (instead of restarting).
- Keeps working on a flaky connection: waits for the network when the car wakes, retries, keeps
  showing the last loaded lists, and refreshes when the connection comes back.
- **Voice control**: "Hey Google, play …" plays an artist, album, playlist, song or genre from
  your library, e.g. "play the album Abbey Road", "play Queen on shuffle" or "shuffle my music".
- **Play** and **Shuffle** rows at the top of albums and playlists; shuffle survives a restart.
- Fixes: requests silently failing on slow connections, album art going missing after a failed
  download or a restart, playback stopping for good after a connection drop.
- A 96 kbps bitrate option.

## Requirements

- A car with Android Automotive OS and Google Play.
- A Jellyfin or Subsonic server reachable from the car (over the internet, e.g. via a reverse proxy).

## Building

See [RELEASING.md](RELEASING.md). Builds and the Android Automotive emulator run in containers
(`docker/`), so nothing needs to be installed locally besides Docker.

## Privacy

CarJamming only talks to the Jellyfin or Subsonic server you sign in to. See [PRIVACY.md](PRIVACY.md).

## Credits

- **Benoît Dardenne** — author of [Shark Marmalade](https://github.com/bendardenne/sharkmarmalade),
  which this app is based on.
- Shark Marmalade contributors, including schredder (account settings and logout) and
  jampez77 (vehicle list).
- The [Finale](https://github.com/lizwinn/sharkmarmalade) fork by lizwinn, whose notes and approach
  (HLS transcoding, pinned shuffle rows) informed several changes here.
- Changes in this fork were developed with the help of Claude Code (Anthropic).
- Uses the [Jellyfin Kotlin SDK](https://github.com/jellyfin/jellyfin-sdk-kotlin), AndroidX
  Media3 and other open-source libraries; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

CarJamming is not affiliated with or endorsed by the Jellyfin project, Volvo Cars, Polestar or
Google.

## License

GPL-2.0, like Shark Marmalade. See [LICENSE](LICENSE). Source: https://github.com/williamkray/carjamming
