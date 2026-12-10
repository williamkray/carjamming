# Containerized build

Build without installing a JDK or Android SDK on the host. Requires Docker (or Podman;
set `CONTAINER_ENGINE=podman` to force it).

```sh
docker/build.sh                                  # ./gradlew :automotive:assemblePublicDebug
docker/build.sh :automotive:lintPublicDebug :automotive:testPublicDebugUnitTest
docker/build.sh --shell                          # shell inside the build container
```

- Debug APK: `automotive/build/outputs/apk/public/debug/automotive-public-debug.apk`
- Lint report: `automotive/build/reports/lint-results-publicDebug.html`
- The image (`sharkmarmalade-build`) is rebuilt automatically when `docker/Dockerfile` changes.
- Gradle's cache and the debug signing key (`android/debug.keystore`) live in
  `~/.cache/sharkmarmalade/gradle`; delete it (and
  `docker rmi sharkmarmalade-build`) to remove everything.
- Image contents: Temurin JDK 17 (AGP 9 does not work with newer JDKs), Android cmdline-tools,
  `platforms;android-36`, `build-tools;36.0.0`. If AGP logs "Installing Android SDK ..." during a
  build, add that package to the Dockerfile so it isn't re-downloaded on every run.

The Gradle wrapper (`gradlew`, `gradle/wrapper/`) was generated with this image and pins
Gradle 9.9.3 by SHA-256.

## Emulator

```sh
docker/emulator.sh                 # Android Automotive (API 34) emulator, headless, in the background
docker/emulator.sh --window        # same, with its window and audio on the host
docker/emulator.sh --stop
adb install -r automotive/build/outputs/apk/public/debug/automotive-public-debug.apk
adb shell am force-stop com.android.car.media   # after every install, or Car Media shows "Loading content..." forever
```

- Debug builds have a test driver (shell only), which goes through the platform `MediaBrowser`/`MediaController`, the same legacy path as the car's media host:
  `adb shell "am broadcast --user 10 -n org.jobmachine.carjamming/be.bendardenne.jellyfin.aaos.debug.DebugControlReceiver --es query 'play the daily podcast'"`
  (`--es action <custom action>` sends a custom action; `--es android.intent.extra.focus|artist|album|title|genre|playlist` are forwarded as search extras; telemetry flavor package: `org.jobmachine.carjamming.testing`).
- It's throttled so the host stays usable: 3 host CPUs, 5 GB, low CPU weight, 2 guest cores and
  3 GB guest RAM (override with `EMU_CPUS`, `EMU_MEM`, `EMU_CORES`, `EMU_RAM_MB`). After boot it
  turns off UI animations and the Google Assistant / hotword services. Measured on a 16-core
  laptop: ~0.5 core idle, ~0.7 core while playing, ~4 GB RAM.
- Without a window, look at it with `adb exec-out screencap -d <id> -p > shot.png`.
- KVM is required. The host's `adb` sees the emulator as `emulator-5554`; inside it the host is
  `10.0.2.2` (e.g. a local Jellyfin at `http://10.0.2.2:8096`).
- `adb exec-out screencap -d <id> -p` needs a display id (`adb shell dumpsys SurfaceFlinger --display-id`).
- The foreground user is 10: use `run-as <pkg> --user 10`.
- The software GPU occasionally stalls the whole UI for a few seconds (ANRs in system bars too).

`docker/emulator-tools/` has test helpers:

- `ui.sh` — `open_app`, `sign_in`, `start_play` (source it).
- `pos.sh` — current playback state and position.
- `car-sleep-test.sh <item id> <bitrate pref> <Off|AAC|Opus>` — closest thing to a car stop/start:
  saves a queue at 60 s, resumes it (the car-startup path), then turns the network off, freezes
  the emulator for 2 min, and brings the network back 10 s after waking. Reports whether it
  resumed at 60 s, and whether the track restarted or errored after the sleep. Needs the server
  container's logs (`JELLYFIN_CONTAINER`, default `jellyfin`) to tell direct from transcoded.
- `outage-test.sh [outage_s] [watch_s]` — cuts the network mid-track with airplane mode and reports
  whether the track restarts or the player errors. Note `docker pause` on the server is *not* an
  outage: connections stay open and resume.
