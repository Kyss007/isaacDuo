#!/bin/bash
# Builds isaacDuo.apk without Gradle. The APK contains the app, the Isaac mod (mod/) and the official
# REPENTOGON Launcher, but no game art (that is read from the player's own install at runtime).
#
# Signing key: $ISAACDUO_KEYSTORE (+ password file $ISAACDUO_KEYPASS), default ~/.android/isaacduo-release.*
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_SDK:-$HOME/Android/Sdk}"
BT="$SDK/build-tools/36.1.0"
JAR="$SDK/platforms/android-36/android.jar"
KEYSTORE="${ISAACDUO_KEYSTORE:-$HOME/.android/isaacduo-release.jks}"
KEYPASS="${ISAACDUO_KEYPASS:-$HOME/.android/isaacduo-release.pass}"
B=build/apk

python3 tools/luacheck.py mod/main.lua mod/ds/*.lua >/dev/null
grep -q '^local DEV = false' mod/main.lua || { echo "refusing to build: DEV is enabled in mod/main.lua"; exit 1; }

rm -rf "$B"; mkdir -p "$B/classes" "$B/dex" "$B/assets/mod"
cp -r app/assets/. "$B/assets/"
cp -r mod/. "$B/assets/mod/"

# Official REPENTOGON Launcher (GPL-2.0, https://github.com/TeamREPENTOGON/Launcher), pinned and hash-checked.
LAUNCHER_TAG=v0.4.9-beta
LAUNCHER_SHA=7e4a45d8b9f099ea79e42f86bc24c2a05b35e239d7bc4d597c11b5bceaccfd6a
mkdir -p build/cache
if ! echo "$LAUNCHER_SHA  build/cache/REPENTOGONLauncher.zip" | sha256sum -c --status 2>/dev/null; then
  curl -fsSL -o build/cache/REPENTOGONLauncher.zip \
    "https://github.com/TeamREPENTOGON/Launcher/releases/download/$LAUNCHER_TAG/REPENTOGONLauncher.zip"
  echo "$LAUNCHER_SHA  build/cache/REPENTOGONLauncher.zip" | sha256sum -c --status || { echo "launcher hash mismatch"; exit 1; }
fi
cp build/cache/REPENTOGONLauncher.zip "$B/assets/"

"$BT/aapt2" compile --dir app/res -o "$B/res.zip"
"$BT/aapt2" link -0 zip -I "$JAR" --manifest app/AndroidManifest.xml -A "$B/assets" "$B/res.zip" -o "$B/base.apk"
javac -Xlint:-options -source 11 -target 11 -cp "$JAR" -d "$B/classes" $(find app/src -name '*.java')
"$BT/d8" --min-api 31 --lib "$JAR" --output "$B/dex" $(find "$B/classes" -name '*.class')
(cd "$B/dex" && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f 4 "$B/base.apk" "$B/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$KEYPASS" \
  --out build/isaacDuo.apk "$B/aligned.apk"
ls -la build/isaacDuo.apk
