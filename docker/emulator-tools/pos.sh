#!/usr/bin/env bash
# Needs a debuggable build (run-as). The position comes from the preference the app saves every
# second, because the media session reports -1 (unknown) for unseekable transcoded streams.
# Print the app's playback state and the track position it persists every second.
pkg=${PKG:-be.bendardenne.jellyfin.aaos}
st=$(adb shell dumpsys media_session | grep -A20 "androidx.media3.session.id. $pkg" | grep -m1 'state=PlaybackState' | sed -E 's/.*state=([A-Z_]+)\(.*/\1/')
x=$(adb shell run-as $pkg --user 10 cat shared_prefs/${pkg}_preferences.xml 2>/dev/null)
ms=$(grep -oE 'playlistTrackPositionMs" value="[0-9]+' <<<"$x" | grep -oE '[0-9]+$')
idx=$(grep -oE 'playlistIndex" value="[0-9]+' <<<"$x" | grep -oE '[0-9]+$')
printf '%s %-8s track=%s pos=%ss\n' "$(date +%H:%M:%S)" "$st" "${idx:-?}" "$(( ${ms:-0} / 1000 ))"
