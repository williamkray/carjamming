#!/usr/bin/env bash
# Run Gradle inside the build container. Usage:
#   docker/build.sh                       -> ./gradlew :automotive:assemblePublicDebug
#   docker/build.sh lint testDebugUnitTest
#   docker/build.sh --shell               -> interactive shell in the container
# Gradle's caches live in ~/.cache/sharkmarmalade (delete it to reclaim disk).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
IMAGE="${SHARK_BUILD_IMAGE:-sharkmarmalade-build:latest}"
ENGINE="${CONTAINER_ENGINE:-$(command -v docker >/dev/null && echo docker || echo podman)}"
CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/sharkmarmalade/gradle"
mkdir -p "$CACHE_DIR"

# Rebuild the image when the Dockerfile changes (cheap no-op when cached).
"$ENGINE" build -q -t "$IMAGE" "$REPO_ROOT/docker" >/dev/null

# Run as the host user so build outputs aren't root-owned.
if [ "$ENGINE" = podman ]; then
  USER_ARGS=(--userns=keep-id)
else
  USER_ARGS=(--user "$(id -u):$(id -g)")
fi

# Release signing keys (see RELEASING.md on the release branch), mounted read-only.
KEY_ARGS=()
[ -d "$HOME/.keystores" ] && KEY_ARGS=(-v "$HOME/.keystores:/keystores:ro,z")

TTY_ARGS=()
[ -t 0 ] && [ -t 1 ] && TTY_ARGS=(-it)

# ANDROID_USER_HOME holds the debug signing key; it must persist, or every build gets a new
# key and can't be installed over the previous one.
RUN=("$ENGINE" run --rm "${TTY_ARGS[@]}" "${USER_ARGS[@]}"
  -e GRADLE_USER_HOME=/gradle-home
  -e ANDROID_USER_HOME=/gradle-home/android
  -e HOME=/tmp
  -v "$REPO_ROOT:/src:z"
  -v "$CACHE_DIR:/gradle-home:z"
  "${KEY_ARGS[@]}"
  "$IMAGE")

if [ "${1:-}" = "--shell" ]; then
  exec "${RUN[@]}" bash
fi

if [ ! -x "$REPO_ROOT/gradlew" ]; then
  echo "error: no ./gradlew in repo; generate it first (see docker/README.md)" >&2
  exit 1
fi

[ $# -eq 0 ] && set -- :automotive:assemblePublicDebug
exec "${RUN[@]}" ./gradlew --no-daemon "$@"
