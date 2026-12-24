#!/usr/bin/env bash
# Runs every test, then builds the tap-through preview in build/preview-page.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew -q :app:testDebugUnitTest -Ppreview=light
./gradlew -q :app:testDebugUnitTest -Ppreview=dark --tests '*PreviewTourTest'
python3 scripts/build-preview.py
