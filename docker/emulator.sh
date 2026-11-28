#!/usr/bin/env bash
# Run an Android Automotive emulator in a container, with its window on the host display.
#   docker/emulator.sh            start (creates the AVD on first run)
#   docker/emulator.sh --wipe     start with a factory-reset device
# The host's adb sees it as emulator-5554 (container uses host networking).
# Inside the emulator, the host is 10.0.2.2 (e.g. Jellyfin at http://10.0.2.2:8096).
# AVD state lives in ~/.cache/sharkmarmalade/android-user.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENGINE="${CONTAINER_ENGINE:-$(command -v docker >/dev/null && echo docker || echo podman)}"
BUILD_IMAGE="sharkmarmalade-build:latest"
IMAGE="sharkmarmalade-emulator:latest"
AVD_NAME="${AVD_NAME:-aaos34}"
STATE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/sharkmarmalade/android-user"
mkdir -p "$STATE_DIR"

[ -e /dev/kvm ] || { echo "error: /dev/kvm missing; the emulator needs KVM" >&2; exit 1; }

"$ENGINE" build -q -t "$BUILD_IMAGE" "$REPO_ROOT/docker" >/dev/null
"$ENGINE" build -q -t "$IMAGE" "$REPO_ROOT/docker/emulator" >/dev/null

if [ "$ENGINE" = podman ]; then
  USER_ARGS=(--userns=keep-id)
else
  USER_ARGS=(--user "$(id -u):$(id -g)" --group-add "$(stat -c %g /dev/kvm)")
fi

AUDIO_ARGS=()
PULSE_SOCK="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/pulse/native"
if [ -S "$PULSE_SOCK" ]; then
  AUDIO_ARGS=(-v "$PULSE_SOCK:/run/pulse/native" -e PULSE_SERVER=unix:/run/pulse/native)
fi

EMU_ARGS=(-avd "$AVD_NAME" -gpu swiftshader_indirect -no-boot-anim -no-metrics)
[ "${1:-}" = "--wipe" ] && EMU_ARGS+=(-wipe-data)

exec "$ENGINE" run --rm --name sharkmarmalade-emulator \
  "${USER_ARGS[@]}" "${AUDIO_ARGS[@]}" \
  --network host \
  --device /dev/kvm \
  -e HOME=/tmp \
  -e ANDROID_USER_HOME=/android-user \
  -e ANDROID_AVD_HOME=/android-user/avd \
  -e DISPLAY="${DISPLAY:-:0}" \
  -e QT_QPA_PLATFORM=xcb \
  -v /tmp/.X11-unix:/tmp/.X11-unix \
  -v "$STATE_DIR:/android-user" \
  "$IMAGE" bash -ec '
    if [ ! -d "/android-user/avd/'"$AVD_NAME"'.avd" ]; then
      echo "Creating AVD '"$AVD_NAME"'..."
      echo no | avdmanager -s create avd -n "'"$AVD_NAME"'" -k "$SYSTEM_IMAGE" -d automotive_1024p_landscape
      # Give it more headroom than the default for the host media stack.
      printf "hw.ramSize=4096\nhw.keyboard=yes\n" >> "/android-user/avd/'"$AVD_NAME"'.avd/config.ini"
    fi
    exec emulator '"${EMU_ARGS[*]}"'
  '
