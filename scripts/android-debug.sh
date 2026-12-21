#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi
studio="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
if [[ -z "${JAVA_HOME:-}" && -x "$studio/bin/java" ]]; then export JAVA_HOME="$studio"; fi
mkdir -p dist/mobile
for role in passenger driver; do
  npm run mobile:sync --prefix "$role-ui"
  (cd "$role-ui/android" && ./gradlew assembleDebug)
  apk="dist/mobile/Shuttle-$role-debug.apk"
  cp "$role-ui/android/app/build/outputs/apk/debug/app-debug.apk" "$apk"
  echo "Created $apk"
done
