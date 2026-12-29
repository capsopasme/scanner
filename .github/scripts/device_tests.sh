#!/usr/bin/env bash
# Runs on a booted emulator. Every part runs even if an earlier one fails, so that one run shows everything.
failed=0
# Emulators are slow, and system apps that hang would cover the app with their dialogs. If the app itself
# crashes, the tests still fail.
adb shell settings put global hide_error_dialogs 1

./gradlew :core:vision:connectedDebugAndroidTest :app:connectedDebugAndroidTest --continue || failed=1
python3 .github/scripts/smoke_test.py \
  app/build/outputs/apk/release/app-release.apk app/build/outputs/smoke || failed=1
exit $failed
