#!/bin/bash
# Development only: push a DEV build of the mod (remote Lua console enabled, see tools/devconsole.py)
# to the device and hot-reload it in the running game. Never ship a DEV build.
#
#   ISAAC_DIR=<Isaac folder on the device>  ANDROID_SERIAL=<adb serial>  tools/deploy-dev.sh [--no-reload]
set -e
cd "$(dirname "$0")/.."
: "${ISAAC_DIR:?set ISAAC_DIR to the Isaac folder on the device}"
python3 tools/luacheck.py mod/main.lua mod/ds/*.lua >/dev/null
rm -rf build/devmod && mkdir -p build/devmod && cp -r mod/* build/devmod/
sed -i 's/^local DEV = false/local DEV = true/' build/devmod/main.lua
adb push build/devmod/. "$ISAAC_DIR/mods/isaacduo/" >/dev/null
if [ "$1" != "--no-reload" ]; then
  python3 tools/devconsole.py lua 'Isaac.ExecuteCommand("luamod isaacduo") return "reload requested"' || true
fi
