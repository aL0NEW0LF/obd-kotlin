#!/usr/bin/env bash
# Installs an APK of the app on the connected phone or emulator, starts it, and fails unless its first
# screen shows up and it is still running a few seconds later. Unlock a phone's screen first.
#
# Usage: start-app.sh <apk>   (needs adb; with several devices connected, set ANDROID_SERIAL)
set -euo pipefail

apk="${1:?Usage: start-app.sh <apk>}"
package=io.github.al0new0lf.carscanner

crashed() {
  [[ "$(adb logcat -d -b crash)" == *"$package"* ]]
}

fail() {
  echo "$1"
  adb logcat -d -b crash
  exit 1
}

# The app's own texts on the screen: none while it starts, or behind another app's window.
texts() {
  adb shell 'f=/data/local/tmp/window.xml; rm -f $f; uiautomator dump $f > /dev/null 2>&1; cat $f' 2> /dev/null |
    grep -o "text=\"[^\"][^>]* package=\"$package\"" | cut -d '"' -f 2
}

adb install -r "$apk"
adb logcat -c -b crash
adb shell am start -W -n "$package/.MainActivity"

deadline=$((SECONDS + 60))
until shown="$(texts)"; do
  if crashed; then fail "The app crashed at launch."; fi
  if ((SECONDS > deadline)); then fail "The app showed nothing for a minute."; fi
  sleep 1
done

# It may also crash just after that, when what it loads in the background arrives.
pid="$(adb shell pidof "$package" || true)"
sleep 5
if crashed || [[ -z "$pid" || "$(adb shell pidof "$package")" != "$pid" ]]; then
  fail "The app stopped just after it started."
fi

echo "The app runs and shows: ${shown//$'\n'/, }"
