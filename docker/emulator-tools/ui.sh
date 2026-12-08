#!/usr/bin/env bash
# UI helpers for the automotive emulator. Source this file, then call the functions.
# Tap coordinates assume the default 1024x768 "automotive_1024p_landscape" AVD and the
# Car Media app's Latest tab; the emulator is slow, so taps can land late. Each helper
# verifies its effect through logcat where it can.
#
#   open_app      open Shark Marmalade in the Car Media app
#   sign_in       sign in with ~/.cache/sharkmarmalade/jellyfin-test-user (server/username/password)
#   start_play    tap the first album on the Latest tab until playback starts (logs the stream URL)

# PKG selects the installed app, e.g. PKG=org.jobmachine.carjamming for the CarJamming build.
PKG=${PKG:-be.bendardenne.jellyfin.aaos}

open_app() {
  adb shell am start -a android.car.intent.action.MEDIA_TEMPLATE \
    --es android.car.intent.extra.MEDIA_COMPONENT "$PKG/be.bendardenne.jellyfin.aaos.JellyfinMusicService" >/dev/null
  sleep 3
}

sign_in() {
  # shellcheck disable=SC1090
  . "${XDG_CACHE_HOME:-$HOME/.cache}/sharkmarmalade/jellyfin-test-user"
  server=${SERVER:-$server}   # e.g. SERVER=http://10.0.2.2:8097 to go through a fault-injection proxy
  open_app; sleep 2
  adb shell input tap 510 376; sleep 1; adb shell input text "$server"; adb shell input keyevent 4; sleep 1
  adb shell input tap 510 482; sleep 4
  adb shell input tap 676 296; sleep 1; adb shell input text "$username"; adb shell input keyevent 61; sleep 0.5
  adb shell input text "$password"; adb shell input keyevent 4; sleep 1
  adb shell input tap 676 447; sleep 5
}

start_play() {
  for a in 1 2 3 4; do
    m=$(date -u '+%m-%d %H:%M:%S.000'); adb shell input tap 245 305; sleep 8
    l=$(adb logcat -d -T "$m" -s SharkMarmalade | grep 'Playing ' | tail -1)
    if [ -n "$l" ]; then echo "${l#*Playing }"; return 0; fi
    echo "attempt $a: playback not started" >&2
  done
  return 1
}
