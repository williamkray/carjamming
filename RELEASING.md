# Releasing CarJamming

CarJamming is this fork's app on Google Play. Upstream is Shark Marmalade.

## Two builds

| Flavor | Package | Telemetry | Where |
|---|---|---|---|
| `public` | `org.jobmachine.carjamming` | none (Datadog SDK not included) | Play Store (all tracks) |
| `telemetry` | `org.jobmachine.carjamming.testing` ("CarJamming Testing") | Datadog RUM | separate Play app, internal testing only |

They're separate Play apps, so the public app's data-safety answer can be "no data collected".
The telemetry flavor exists only on the `feat/datadog-rum-2` branch (merged into the integration branch).
It streams through OkHttp (`OkHttpDataSource`), not the public build's `DefaultHttpDataSource`, so streaming behaviour can differ slightly between the two apps.

## Build

```sh
docker/build.sh :automotive:bundlePublicRelease      # -> automotive/build/outputs/bundle/publicRelease/
docker/build.sh :automotive:bundleTelemetryRelease   # -> automotive/build/outputs/bundle/telemetryRelease/
```

Bump `versionCode` in `automotive/build.gradle.kts` for every upload; the version name is set by hand
(e.g. `1.2.0`) and shows in Settings → App version.

## Signing and credentials

- Upload key: `~/.keystores/carjamming-upload.jks` (mounted read-only into the build container).
- `keystore.properties` (repo root, gitignored): key passwords. Without it, release builds are unsigned.
- `datadog.properties` (repo root, gitignored): `clientToken`, `applicationId`,
  `remoteConfigurationId`, `site` — only used by the telemetry flavor.
- Back up the keystore and both files. Play App Signing holds the real signing key; a lost upload key
  can be reset via Play support. The package name can never change after the first upload.

## Play Console

1. App → Test and release → Advanced settings → Form factors: add **Android Automotive OS** with a
   dedicated track. Upload bundles to the Automotive OS tracks.
2. Store listing: text, icon, feature graphic and screenshots are in `assets/carjamming/play/`
   (`listing.md`). Privacy policy URL: PRIVACY.md on GitHub.
3. App content: answers in `assets/carjamming/play/data-safety.md`.

## Going public (production)

- **Personal developer accounts** created after Nov 2023 must run a **closed test with at least
  12 testers opted in for 14 consecutive days** before applying for production access.
- **Reviewers need to sign in**: under App content → App access, give them the Jellyfin public
  demo server (https://demo.jellyfin.org/stable, user `demo`, empty password); exact wording in
  `assets/carjamming/play/data-safety.md`. Its "Latest" tab is empty, so point them at Random.
- Production Automotive OS releases are reviewed against the car app quality guidelines.

## Attribution

Keep the credits (README, THIRD_PARTY_NOTICES.md, Settings → Credits) and the GPL-2.0 license.
The Play listing links to the source code, which satisfies the GPL's source-availability terms.
