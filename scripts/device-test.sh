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

for name in recording home; do
    if adb pull "/data/local/tmp/$name.png" "$name.png" >/dev/null 2>&1; then
        convert "$name.png" -resize 360x -strip -quality 60 "$name.jpg" &&
            echo "::notice title=Screenshot $name::$(base64 -w0 "$name.jpg")"
    fi
done

[ "$status" -ne 0 ] && bash scripts/ci-annotate.sh device.log logcat.txt
exit "$status"
