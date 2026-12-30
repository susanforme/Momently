#!/usr/bin/env bash
# Use only the disposable emulator started for this workflow run.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
adb install "$RUNNER_TEMP/optimized.apk"
adb shell am start -W -n app.momently/.MainActivity
python3 .github/android-smoke.py --optimized
for screenshot in android-*.png; do
    mv "$screenshot" "android-optimized-${screenshot#android-}"
done
# Leave the debug instrumentation suite a fresh installation.
adb uninstall app.momently
