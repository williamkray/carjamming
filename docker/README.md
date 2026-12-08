# Containerized build

Build without installing a JDK or Android SDK on the host. Requires Docker (or Podman;
set `CONTAINER_ENGINE=podman` to force it).

```sh
docker/build.sh                                  # ./gradlew :automotive:assembleDebug
docker/build.sh :automotive:lintDebug :automotive:testDebugUnitTest
docker/build.sh --shell                          # shell inside the build container
```

- Debug APK: `automotive/build/outputs/apk/debug/automotive-debug.apk`
- Lint report: `automotive/build/reports/lint-results-debug.html`
- The image (`sharkmarmalade-build`) is rebuilt automatically when `docker/Dockerfile` changes.
- Gradle's cache and the debug signing key (`android/debug.keystore`) live in
  `~/.cache/sharkmarmalade/gradle`; delete it (and
  `docker rmi sharkmarmalade-build`) to remove everything.
- Image contents: Temurin JDK 17 (AGP 9 does not work with newer JDKs), Android cmdline-tools,
  `platforms;android-36`, `build-tools;36.0.0`. If AGP logs "Installing Android SDK ..." during a
  build, add that package to the Dockerfile so it isn't re-downloaded on every run.

The Gradle wrapper (`gradlew`, `gradle/wrapper/`) was generated with this image and pins
Gradle 9.9.3 by SHA-256.
