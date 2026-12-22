#!/usr/bin/env bash
# Installs the release APK (the one people download), records a few seconds
# through its own UI and checks that a video was saved.
set -euo pipefail

apk=app/build/outputs/apk/release/ScreenRecorder-release.apk
app=com.amsva.screenrecorder

# Prints the center of the first view whose attribute $1 equals $2.
center() {
    local point
    for _ in $(seq 1 30); do
        adb shell rm -f /sdcard/window.xml
        adb shell uiautomator dump /sdcard/window.xml >/dev/null 2>&1 || true
        point=$(adb exec-out cat /sdcard/window.xml | python3 -c '
import re, sys, xml.etree.ElementTree as ET
for node in ET.fromstring(sys.stdin.read()).iter("node"):
    if node.get(sys.argv[1]) == sys.argv[2]:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
' "$1" "$2" 2>/dev/null || true)
        if [ -n "$point" ]; then
            echo "$point"
            return 0
        fi
        sleep 1
    done
    echo "Nothing with $1=$2 on screen" >&2
    return 1
}

tap() {
    local point
    point=$(center "$1" "$2")
    # shellcheck disable=SC2086 # Two arguments: x and y.
    adb shell input tap $point
}

# The emulator can be busy right after the tests; wait until Android answers.
for _ in $(seq 1 60); do
    adb shell service check package 2>/dev/null | grep -q ': found' && break
    sleep 2
done
adb install -r "$apk"
adb shell pm grant "$app" android.permission.RECORD_AUDIO
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$sdk" -ge 33 ]; then
    adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
fi
adb shell am start -W -n "$app/.MainActivity"

tap content-desc "Start recording"
tap resource-id android:id/button1
sleep 6
tap content-desc "Stop recording"
sleep 5

video=$(adb shell content query --uri content://media/external_primary/video/media \
    --projection duration:_size:relative_path | grep 'relative_path=Movies/ScreenRecorder/' | head -n 1)
duration=$(sed -n 's/.*duration=\([0-9]*\).*/\1/p' <<<"$video")
size=$(sed -n 's/.*_size=\([0-9]*\).*/\1/p' <<<"$video")
echo "Saved video: $video"
if [ "${duration:-0}" -lt 3000 ] || [ "${size:-0}" -lt 10000 ]; then
    echo "The release build did not save a usable recording" >&2
    exit 1
fi
echo "::notice title=Release APK check::Recorded $((duration / 1000)) s, $((size / 1024)) KB"
