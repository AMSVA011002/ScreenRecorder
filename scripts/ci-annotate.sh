#!/usr/bin/env bash
# Publishes build/test failures as GitHub annotations, so the reason for a red
# run is visible on the run page (and through the API) without opening raw logs.
set -u

log="${1:?usage: ci-annotate.sh <log file>}"

emit() { # <title> <body>
    local body
    body=$(printf '%s' "$2" | head -c 6000 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    [ -n "$body" ] && echo "::error title=$1::${body}"
}

if [ -f "$log" ]; then
    emit "Compiler errors" "$(grep -E '^e: |: error:|^error:|AAPT|Unresolved reference' "$log" | head -40)"
    emit "Gradle failure" "$(sed -n '/What went wrong/,/Try:/p' "$log" | head -40)"
    emit "Test failures" "$(grep -E -A6 '(Test|Tests)[^>]*> .* FAILED' "$log" | head -40)"
    emit "Log tail" "$(tail -n 30 "$log")"
fi

for report in app/build/reports/lint-results-*.txt; do
    [ -f "$report" ] && emit "Lint errors" "$(grep -E -A2 ': Error:' "$report" | head -40)"
done
exit 0
