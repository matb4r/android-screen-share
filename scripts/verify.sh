#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
./scripts/check-docs.sh
(
  cd web
  npm ci
  npm run check
  npm test
  npm run test:e2e -- "$@"
)
./gradlew spotlessCheck :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
if command -v adb >/dev/null && adb devices | awk '$2 == "device" { found = 1 } END { exit !found }'; then
  ./gradlew :app:connectedDebugAndroidTest
else
  printf '%s\n' 'No Android device available for instrumentation tests.'
fi
