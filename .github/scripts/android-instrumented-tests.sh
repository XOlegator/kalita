#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
# SPDX-License-Identifier: GPL-3.0-only

set -euo pipefail

log=$(mktemp)
trap 'rm -f "$log"' EXIT
task=:modules:app-android:connectedDebugAndroidTest

for attempt in 1 2 3 4; do
    if ./gradlew --console=plain -Pfdroid "$task" 2>&1 | tee "$log"; then
        break
    else
        status=$?
        if ! grep -Fq 'Received status code 429 from server' "$log" || [ "$attempt" -eq 4 ]; then
            exit "$status"
        fi
        delay=$((attempt * 30))
        echo "Gradle dependency download was rate-limited (HTTP 429). Retrying in ${delay} seconds."
        sleep "$delay"
    fi
done

mkdir -p scenario82-output
adb pull /data/local/tmp/scenario82.mdb scenario82-output/
adb pull /data/local/tmp/scenario82.expected.txt scenario82-output/
