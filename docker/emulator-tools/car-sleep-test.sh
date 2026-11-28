#!/usr/bin/env bash
# Simulate a car stop/start against one track and report what playback did.
#   car-sleep-test.sh <jellyfin item id> <bitrate pref: "Direct stream"|192000|...> <transcode pref: Off|AAC|Opus>
# 1. Writes the app's saved queue (that track, position 60 s) and settings, kills the app.
# 2. Opens the app and presses play: the app resumes the saved queue (the car-startup path).
# 3. At ~80 s: network off, emulator frozen for 120 s (head unit asleep), unfrozen, network back 10 s later.
# 4. Watches for 150 s: reports a restart to ~0, a player error, or continued playback.
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; . "$HERE/ui.sh"
ID=$1; BITRATE=$2; TRANSCODE=$3
PKG=be.bendardenne.jellyfin.aaos; PREFS="shared_prefs/${PKG}_preferences.xml"
MEDIA_ID=$(sed -E 's/^(.{8})(.{4})(.{4})(.{4})(.{12})$/\1-\2-\3-\4-\5/' <<<"$ID")
CONTAINER=sharkmarmalade-emulator
pos() { "$HERE/pos.sh" | sed -E 's/.* ([A-Z_]+) +track=([0-9?]+) pos=([0-9]+)s/\1 \3/'; }

adb shell am force-stop --user 10 $PKG; adb shell am force-stop com.android.car.media
adb shell run-as $PKG --user 10 cat $PREFS > /tmp/prefs.xml
python3 - "$MEDIA_ID" "$BITRATE" "$TRANSCODE" <<'PY'
import sys, re
mid, br, tc = sys.argv[1:]
s = open('/tmp/prefs.xml').read()
def setv(tag, name, val, attr):
    global s
    s = re.sub(r'\s*<(string|int|long) name="%s"[^>]*?(/>|>[^<]*</\1>)' % re.escape(name), '', s)
    el = ('<%s name="%s" value="%s" />' % (tag, name, val)) if attr else ('<%s name="%s">%s</%s>' % (tag, name, val, tag))
    s = s.replace('</map>', '    %s\n</map>' % el)
setv('string', 'playlistIds', mid, False)
setv('int', 'playlistIndex', 0, True)
setv('long', 'playlistTrackPositionMs', 60000, True)
setv('string', 'bitrate', br, False)
setv('string', 'transcode', tc, False)
open('/tmp/prefs.xml', 'w').write(s)
PY
adb exec-in run-as $PKG --user 10 sh -c "cat > $PREFS" < /tmp/prefs.xml
adb logcat -c
open_app; sleep 6
adb shell input tap 813 597; sleep 10   # play button on the mini player => playback resumption
url=$(adb logcat -d -s SharkMarmalade | grep 'Playing ' | tail -1 | grep -oE 'universal\?[^ ]*')
[ -z "$url" ] && { echo "RESULT: SETUP FAILED (playback did not start)"; exit 1; }
if grep -q 'transcodingProtocol=hls' <<<"$url"; then mode=hls-transcode
elif docker logs --since 40s "${JELLYFIN_CONTAINER:-jellyfin}" 2>&1 | grep -q "TranscodeManager: /.*ffmpeg"; then mode=http-transcode
else mode=direct; fi
read -r st p < <(pos); echo "resumed: state=$st pos=${p}s (saved 60s) url-mode=$mode"
resume=$([ "$p" -ge 55 ] && echo "at saved position" || echo "FROM START")
for _ in $(seq 1 30); do read -r st p < <(pos); [ "$p" -ge 80 ] && break; sleep 2; done
before=$p; echo "sleep at pos=${before}s"
adb shell cmd connectivity airplane-mode enable
docker pause $CONTAINER >/dev/null; sleep 120; docker unpause $CONTAINER >/dev/null
sleep 10; adb wait-for-device; adb shell cmd connectivity airplane-mode disable
last=$before; verdict="no restart"; t0=$(date +%s)
while [ $(( $(date +%s) - t0 )) -lt 150 ]; do
  sleep 5; read -r st p < <(pos)
  [ "$st" = ERROR ] && { verdict="PLAYER ERROR at ${p}s"; break; }
  [ "$p" -lt $(( last - 15 )) ] && { verdict="RESTARTED ${last}s -> ${p}s"; break; }
  last=$p
done
echo "RESULT: stream=$mode resume=[$resume] after-sleep=[$verdict] (last pos ${last}s)"
