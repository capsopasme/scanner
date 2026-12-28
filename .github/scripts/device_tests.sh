#!/usr/bin/env bash
# Runs on a booted emulator. Every part runs even if an earlier one fails, so that one run shows everything.
failed=0
./gradlew :core:vision:connectedDebugAndroidTest :app:connectedDebugAndroidTest --continue || failed=1
python3 .github/scripts/smoke_test.py \
  app/build/outputs/apk/release/app-release.apk app/build/outputs/smoke || failed=1
exit $failed
