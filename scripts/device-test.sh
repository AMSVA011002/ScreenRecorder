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
for name in recording home; do
    adb pull "/data/local/tmp/$name.png" "$name.png" >/dev/null || echo "::warning::No screenshot '$name'"
done
if [ -f recording.png ] && [ -f home.png ]; then
    convert recording.png home.png +append -resize 540x -strip -quality 50 shots.jpg &&
        base64 -w0 shots.jpg | fold -w 3900 | awk '{print "::notice title=Screenshot part " NR "::" $0}'
fi

[ "$status" -ne 0 ] && bash scripts/ci-annotate.sh device.log logcat.txt
exit "$status"
