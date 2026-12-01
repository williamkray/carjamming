# Releasing CarJamming

CarJamming (`org.jobmachine.carjamming`) is a personal build of this fork for my own car,
distributed through a Google Play testing track. Upstream is Shark Marmalade.

## Build

```sh
docker/build.sh :automotive:bundleRelease
# -> automotive/build/outputs/bundle/release/automotive-release.aab
```

Bump `versionCode` in `automotive/build.gradle.kts` for every upload (Play rejects reused codes).

## Signing

- Upload key: `~/.keystores/carjamming-upload.jks` (mounted read-only into the build container).
- Passwords: `keystore.properties` at the repo root (gitignored). Without it, release builds are unsigned.
- Back up both. Play App Signing holds the real app-signing key; a lost upload key can be reset
  through Play support, but the applicationId can never change after the first upload.

## Telemetry

Datadog RUM credentials go in `datadog.properties` at the repo root (gitignored):
`clientToken`, `applicationId`, `remoteConfigurationId`, `site` (e.g. `US1`). Without it the build has
telemetry disabled.

## Play Console

1. Create the app, enable the Android Automotive OS form factor (Advanced settings).
2. Upload the AAB to internal testing; add the car's Google account as a tester and open the
   opt-in link while signed in to that account. If the car's Play Store doesn't offer it, use a
   closed testing track instead (goes through review).
