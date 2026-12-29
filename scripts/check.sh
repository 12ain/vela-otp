#!/usr/bin/env bash
# Runs every local check documented in CONTRIBUTING.md. Android checks need the Android SDK.
set -euo pipefail
cd "$(dirname "$0")/.."

echo "==> version consistency"
scripts/version.sh check

echo "==> watch-app vector tests"
(cd watch-app && node test/run.mjs)

echo "==> tools unit tests"
python3 -m unittest discover -s tests

if [ "${SKIP_ANDROID:-0}" != "1" ] && [ -x android-companion/gradlew ]; then
  echo "==> android unit tests + debug build"
  (cd android-companion && ./gradlew testDebugUnitTest assembleDebug --console=plain -q)
else
  echo "==> android checks skipped (SKIP_ANDROID=1 or gradlew missing)"
fi

echo "all checks passed"
