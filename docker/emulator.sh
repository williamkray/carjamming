#!/usr/bin/env bash
# Run an Android Automotive emulator in a container, throttled so the host stays usable.
#   docker/emulator.sh              start headless in the background, wait for boot
#   docker/emulator.sh --window     same, but show the emulator window (audio out and microphone in)
#   docker/emulator.sh --wipe       start with a factory-reset device (combinable)
#   docker/emulator.sh --assistant  keep Google Assistant enabled, for voice tests (combinable)
#   docker/emulator.sh --stop       stop it
#   docker/emulator.sh --logs       follow the emulator's own output
#
# Resource limits (override with env vars):
#   EMU_CPUS=3        host CPUs the container may use
#   EMU_MEM=5g        container memory limit
#   EMU_CORES=2       guest vCPUs
#   EMU_RAM_MB=3072   guest RAM
# The container also gets a low CPU weight, so the desktop wins under contention.
#
# The host's adb sees the emulator as emulator-5554 (container uses host networking).
# Inside the emulator, the host is 10.0.2.2 (e.g. Jellyfin at http://10.0.2.2:8096).
# AVD state lives in ~/.cache/sharkmarmalade/android-user.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENGINE="${CONTAINER_ENGINE:-$(command -v docker >/dev/null && echo docker || echo podman)}"
BUILD_IMAGE="sharkmarmalade-build:latest"
IMAGE="sharkmarmalade-emulator:latest"
NAME="sharkmarmalade-emulator"
AVD_NAME="${AVD_NAME:-aaos34}"
AVD_DEVICE="${AVD_DEVICE:-automotive_1024p_landscape}"   # e.g. AVD_NAME=aaos34p AVD_DEVICE=automotive_portrait
STATE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/sharkmarmalade/android-user"
EMU_CPUS="${EMU_CPUS:-3}"
EMU_MEM="${EMU_MEM:-5g}"
EMU_CORES="${EMU_CORES:-2}"
EMU_RAM_MB="${EMU_RAM_MB:-3072}"
SERIAL=emulator-5554

WINDOW=0; WIPE=0; ASSISTANT=0
for arg in "$@"; do
  case "$arg" in
    --window) WINDOW=1 ;;
    --wipe) WIPE=1 ;;
    --assistant) ASSISTANT=1 ;;
    --stop) exec "$ENGINE" stop -t 20 "$NAME" ;;
    --logs) exec "$ENGINE" logs -f "$NAME" ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done

[ -e /dev/kvm ] || { echo "error: /dev/kvm missing; the emulator needs KVM" >&2; exit 1; }
if "$ENGINE" ps -q -f "name=^${NAME}$" | grep -q .; then
  echo "already running (docker/emulator.sh --stop to stop it)"; exit 0
fi
mkdir -p "$STATE_DIR"

"$ENGINE" build -q -t "$BUILD_IMAGE" "$REPO_ROOT/docker" >/dev/null
"$ENGINE" build -q -t "$IMAGE" "$REPO_ROOT/docker/emulator" >/dev/null

if [ "$ENGINE" = podman ]; then
  USER_ARGS=(--userns=keep-id)
else
  USER_ARGS=(--user "$(id -u):$(id -g)" --group-add "$(stat -c %g /dev/kvm)")
fi

# -no-snapshot-save: a stop that interrupts saving a snapshot leaves locks that block every later boot.
EMU_ARGS=(-avd "$AVD_NAME" -gpu swiftshader_indirect -no-boot-anim -no-metrics -no-snapshot-save
  -cores "$EMU_CORES" -memory "$EMU_RAM_MB")
# Clear locks left behind by an emulator that was killed.
find "$STATE_DIR/avd/$AVD_NAME.avd" -maxdepth 3 -name '*.lock' -exec rm -rf {} + 2>/dev/null || true
[ "$WIPE" = 1 ] && EMU_ARGS+=(-wipe-data)

DISPLAY_ARGS=()
if [ "$WINDOW" = 1 ]; then
  DISPLAY_ARGS=(-e DISPLAY="${DISPLAY:-:0}" -e QT_QPA_PLATFORM=xcb -v /tmp/.X11-unix:/tmp/.X11-unix)
  PULSE_SOCK="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/pulse/native"
  if [ -S "$PULSE_SOCK" ]; then
    DISPLAY_ARGS+=(-v "$PULSE_SOCK:/run/pulse/native" -e PULSE_SERVER=unix:/run/pulse/native)
    EMU_ARGS+=(-allow-host-audio)   # microphone input, for voice tests
  else
    EMU_ARGS+=(-no-audio)
  fi
else
  EMU_ARGS+=(-no-window -no-audio)
fi

"$ENGINE" run -d --rm --name "$NAME" \
  "${USER_ARGS[@]}" "${DISPLAY_ARGS[@]}" \
  --cpus "$EMU_CPUS" --memory "$EMU_MEM" --cpu-shares 128 \
  --network host \
  --device /dev/kvm \
  -e HOME=/tmp \
  -e ANDROID_USER_HOME=/android-user \
  -e ANDROID_AVD_HOME=/android-user/avd \
  -v "$STATE_DIR:/android-user" \
  "$IMAGE" bash -ec '
    if [ ! -d "/android-user/avd/'"$AVD_NAME"'.avd" ]; then
      echo "Creating AVD '"$AVD_NAME"'..."
      echo no | avdmanager -s create avd -n "'"$AVD_NAME"'" -k "$SYSTEM_IMAGE" -d '"$AVD_DEVICE"'
      printf "hw.keyboard=yes\n" >> "/android-user/avd/'"$AVD_NAME"'.avd/config.ini"
    fi
    exec emulator '"${EMU_ARGS[*]}"'
  ' >/dev/null

echo -n "booting"
for _ in $(seq 1 180); do
  if [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then break; fi
  if ! "$ENGINE" ps -q -f "name=^${NAME}$" | grep -q .; then
    echo; echo "error: emulator exited during boot" >&2; exit 1
  fi
  echo -n "."; sleep 2
done
echo

# Trim what the guest renders and runs in the background.
adb -s "$SERIAL" shell settings put global window_animation_scale 0
adb -s "$SERIAL" shell settings put global transition_animation_scale 0
adb -s "$SERIAL" shell settings put global animator_duration_scale 0
for pkg in $(adb -s "$SERIAL" shell pm list packages | tr -d '\r' | sed 's/^package://' |
             grep -E 'carassistant|googlequicksearchbox|hotword|com\.google\.android\.apps\.maps'); do
  if [ "$ASSISTANT" = 1 ] && [[ "$pkg" == *carassistant* || "$pkg" == *googlequicksearchbox* ]]; then action=enable; else action=disable-user; fi
  adb -s "$SERIAL" shell pm "$action" --user 0 "$pkg" >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell pm "$action" --user 10 "$pkg" >/dev/null 2>&1 || true
done

echo "ready: $SERIAL (limits: ${EMU_CPUS} CPUs, ${EMU_MEM}; docker/emulator.sh --stop to stop)"
