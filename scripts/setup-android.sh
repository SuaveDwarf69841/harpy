#!/usr/bin/env bash
# Installs the Android SDK parts Harpy needs on Linux and points this checkout at them.
# Needs Java 21 (17 also works), curl and unzip.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-$HOME/android-sdk}"
tools="$sdk/cmdline-tools/latest"
if [ ! -x "$tools/bin/sdkmanager" ]; then
  work="$(mktemp -d)"
  curl -fsS -o "$work/tools.zip" https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip
  unzip -q "$work/tools.zip" -d "$work"
  mkdir -p "$sdk/cmdline-tools"
  mv "$work/cmdline-tools" "$tools"
  rm -rf "$work"
fi
(yes 2>/dev/null || true) | "$tools/bin/sdkmanager" --sdk_root="$sdk" --licenses >/dev/null
"$tools/bin/sdkmanager" --sdk_root="$sdk" "platforms;android-37.1" "build-tools;37.0.0" "platform-tools" >/dev/null
echo "sdk.dir=$sdk" > "$repo/local.properties"
echo "Android SDK ready in $sdk"
