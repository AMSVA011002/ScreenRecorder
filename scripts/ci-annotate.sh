#!/usr/bin/env bash
# Publishes build/test failures as GitHub annotations, so the reason for a red
# run is visible on the run page (and through the API) without opening raw logs.
set -u

log="${1:?usage: ci-annotate.sh <log file> [logcat file]}"
logcat="${2:-}"

emit() { # <title> <body>
    local body
    body=$(printf '%s' "$2" | head -c 6000 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    [ -n "$body" ] && echo "::error title=$1::${body}"
}

if [ -f "$log" ]; then
    emit "Compiler errors" "$(grep -E '^e: |: error:|^error:|AAPT|Unresolved reference' "$log" | head -40)"
    emit "Gradle failure" "$(sed -n '/What went wrong/,/Try:/p' "$log" | head -40)"
    emit "Download errors" "$(grep -E 'Could not (GET|HEAD|download)|status code [0-9]+' "$log" | sort -u | head -15)"
    emit "Test failures" "$(grep -E -A10 '(Test|Tests)[^>]*> .* FAILED' "$log" | head -40)"
    emit "Log tail" "$(tail -n 30 "$log")"
fi

for report in app/build/reports/lint-results-*.txt; do
    [ -f "$report" ] && emit "Lint errors" "$(grep -E -A2 ': Error:' "$report" | head -40)"
done
for result in app/build/outputs/androidTest-results/connected/{,*/}*.xml; do
    [ -f "$result" ] && emit "Device test failures" "$(grep -A15 '<failure' "$result" | head -50)"
done

if [ -f "$logcat" ]; then
    emit "Device log" "$(grep -E ' [EW] (AndroidRuntime|RecorderService|AudioCapture|VideoEncoder|TileServices|TileLifecycleManager|CustomTile)| D (RecordTile|CaptureLauncher)|TestRunner: (failed|java|junit|\s+at com\.amsva)' "$logcat" | tail -n 40)"
fi
exit 0
