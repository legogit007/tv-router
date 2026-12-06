# Shared setup for the scripts in this folder. Sourced, not run.
#
# Every path can be overridden from the environment; the defaults are where
# Android Studio puts things on macOS:
#   JAVA_HOME                   Android Studio's bundled JDK
#   ANDROID_HOME                ~/Library/Android/sdk
#   ANDROID_BUILD_TOOLS_VERSION 36.0.0 (as in docs/building.md)
#   ANDROID_SERIAL              the first TV adb lists
# shellcheck shell=bash

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

: "${JAVA_HOME:=/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
: "${ANDROID_HOME:=$HOME/Library/Android/sdk}"
: "${ANDROID_BUILD_TOOLS_VERSION:=36.0.0}"
export JAVA_HOME ANDROID_HOME
export PATH="$JAVA_HOME/bin:$PATH"

ADB="$ANDROID_HOME/platform-tools/adb"
# shellcheck disable=SC2034 # used by sign-and-install.sh
BUILD_TOOLS="$ANDROID_HOME/build-tools/$ANDROID_BUILD_TOOLS_VERSION"

# The package name, read from the build so it's written in one place only.
P=$(sed -n 's/^ *applicationId *= *"\([^"]*\)".*/\1/p' "$ROOT/android/app/build.gradle.kts" | head -1)
if [ -z "$P" ]; then
  echo "Couldn't read applicationId from android/app/build.gradle.kts" >&2
  exit 1
fi

[ -x "$ADB" ] || { echo "adb not found at $ADB (set ANDROID_HOME)" >&2; exit 1; }

# The same TV can be listed twice (adb also auto-connects over wireless
# debugging): use the first one unless ANDROID_SERIAL is set.
pick_tv() {
  if [ -z "${ANDROID_SERIAL:-}" ]; then
    ANDROID_SERIAL=$("$ADB" devices | awk 'NR>1 && $2=="device"{print $1; exit}')
    export ANDROID_SERIAL
  fi
  if [ -z "$ANDROID_SERIAL" ] || ! "$ADB" get-state >/dev/null 2>&1; then
    echo "No TV connected. Run: $ADB connect <TV-IP>:<port>" >&2
    exit 1
  fi
}
