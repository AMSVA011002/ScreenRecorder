#!/usr/bin/env bash
# Runs the on-device tests on the CI emulator, then checks the release APK.
# Publishes what was measured as annotations on the run page.
set -u

adb logcat -G 8M
adb logcat -c
./gradlew --stacktrace connectedDebugAndroidTest 2>&1 | tee device.log
status=${PIPESTATUS[0]}
adb logcat -d > logcat.txt

measurements=$(grep -o 'DeviceTest: .*' logcat.txt | sed 's/^DeviceTest: //' | awk '{printf "%s%%0A", $0}')
[ -n "$measurements" ] && echo "::notice title=Device test measurements::${measurements}"

[ "$status" -ne 0 ] && bash scripts/ci-annotate.sh device.log logcat.txt

if ! bash scripts/smoke-release.sh >smoke.log 2>&1; then
    status=1
    echo "::error title=Release APK check::$(tail -n 20 smoke.log | awk '{printf "%s%%0A", $0}')"
    crashes=$(adb logcat -d | grep -E 'FATAL EXCEPTION|WATCHDOG KILLING|>>> .* <<<' | tail -n 15)
    echo "::error title=Crashes on the emulator::$(awk '{printf "%s%%0A", $0}' <<<"${crashes:-none logged}")"
fi
grep '^::notice' smoke.log
exit "$status"
