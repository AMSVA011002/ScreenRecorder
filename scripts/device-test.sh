#!/usr/bin/env bash
# Runs the on-device tests on the CI emulator. Publishes what they measured, and
# small screenshots of the app, as annotations on the run page.
set -u

adb logcat -G 8M
adb logcat -c
./gradlew --stacktrace connectedDebugAndroidTest 2>&1 | tee device.log
status=${PIPESTATUS[0]}
adb logcat -d > logcat.txt

measurements=$(grep -o 'DeviceTest: .*' logcat.txt | sed 's/^DeviceTest: //' | awk '{printf "%s%%0A", $0}')
[ -n "$measurements" ] && echo "::notice title=Device test measurements::${measurements}"

# The app while recording and afterwards, side by side. Annotations are limited
# in size, so the image is sent in pieces.
if adb pull /data/local/tmp/recording.png . >/dev/null && adb pull /data/local/tmp/home.png . >/dev/null; then
    command -v convert >/dev/null ||
        { sudo apt-get update -qq && sudo apt-get install -y -qq imagemagick >/dev/null; }
    convert recording.png \( -size 40x1 xc:white \) home.png +append -resize 720x -strip -quality 60 shots.jpg &&
        base64 -w0 shots.jpg | fold -w 30000 | awk '{print "::notice title=Screenshot part " NR "::" $0}'
fi

[ "$status" -ne 0 ] && bash scripts/ci-annotate.sh device.log logcat.txt

if ! bash scripts/smoke-release.sh >smoke.log 2>&1; then
    status=1
    echo "::error title=Release APK check::$(tail -n 20 smoke.log | awk '{printf "%s%%0A", $0}')"
fi
grep '^::notice' smoke.log
exit "$status"
