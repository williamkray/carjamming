#!/usr/bin/env bash
# Cut the emulator's network mid-track and report whether the track restarts.
#   outage-test.sh [outage_seconds=90] [watch_seconds=150]
P="$(dirname "$0")/pos.sh"
OUT=${1:-90}; WATCH=${2:-150}
read_pos() { "$P" | sed -E 's/.*track=([0-9?]+) pos=([0-9]+)s/\1 \2/'; }
# Wait until the current track is at least 15s in.
for i in $(seq 1 60); do read -r idx pos < <(read_pos); [ "${pos:-0}" -ge 15 ] && break; sleep 2; done
echo "start: track=$idx pos=${pos}s"
adb shell cmd connectivity airplane-mode enable; echo ">>> network off for ${OUT}s"
sleep "$OUT"
adb shell cmd connectivity airplane-mode disable; echo ">>> network on"
last=$pos; t0=$(date +%s); verdict="PASS: no restart within ${WATCH}s after reconnect"
while [ $(( $(date +%s) - t0 )) -lt "$WATCH" ]; do
  sleep 5; read -r i p < <(read_pos); "$P"
  if "$P" | grep -q " ERROR "; then verdict="FAIL: player in ERROR state at ${p}s"; break; fi
  if [ "$i" != "$idx" ]; then verdict="INCONCLUSIVE: track changed ($idx -> $i) before a restart could show"; break; fi
  if [ "$p" -lt $(( last - 10 )) ]; then verdict="FAIL: track $idx restarted (${last}s -> ${p}s)"; break; fi
  last=$p
done
echo "$verdict"
