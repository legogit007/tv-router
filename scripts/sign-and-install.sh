#!/usr/bin/env bash
# Signs the release APK with your own key and installs it on the TV.
# Build it first (docs/building.md): cd android && ./gradlew assembleRelease
#
#   scripts/sign-and-install.sh
#
# apksigner asks for your keystore password (typing shows nothing); it's
# never stored or passed on the command line. Paths can be overridden:
#   TVROUTER_KEYSTORE    default ~/.tvrouter/release.jks
#   TVROUTER_KEY_ALIAS   default tvrouter
#   TVROUTER_SIGNED_APK  default ~/.tvrouter/tvrouter-release.apk
# and the SDK and JDK as described in scripts/lib.sh.
set -euo pipefail
# shellcheck source=scripts/lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

KEYSTORE="${TVROUTER_KEYSTORE:-$HOME/.tvrouter/release.jks}"
ALIAS="${TVROUTER_KEY_ALIAS:-tvrouter}"
SIGNED="${TVROUTER_SIGNED_APK:-$HOME/.tvrouter/tvrouter-release.apk}"
UNSIGNED="$ROOT/android/app/build/outputs/apk/release/app-release-unsigned.apk"

[ -f "$UNSIGNED" ] || { echo "No release build at $UNSIGNED. Run: cd android && ./gradlew assembleRelease" >&2; exit 1; }
[ -f "$KEYSTORE" ] || { echo "No keystore at $KEYSTORE. See docs/building.md, section 4, or set TVROUTER_KEYSTORE." >&2; exit 1; }

# --alignment-preserved keeps every entry as built, as release.sh does.
"$BUILD_TOOLS/apksigner" sign --alignment-preserved --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --out "$SIGNED" "$UNSIGNED"
"$BUILD_TOOLS/apksigner" verify --print-certs "$SIGNED" | grep -i "SHA-256"

pick_tv
"$ADB" install -r --no-incremental "$SIGNED"

# A sideloaded APK is installed only verified (dumpsys package dexopt:
# status=verify, reason=install) and runs interpreted/JIT until Android's
# idle-time compile (bg-dexopt), often the next night. Compile it now with
# its baseline profile instead, as Google's JetStream TV sample says to for
# sideloads (baseline-profiles.md: ProfileInstaller, then
# `cmd package compile -f -m speed-profile`). Measured on a Google TV
# Streamer (release build): cold start 0.92 s -> 0.63 s, fewer
# janky frames. Doesn't restart the running app or its VPN (same PID before
# and after). A failure here leaves the app installed and working, just slower.
"$ADB" shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE \
  -n "$P/androidx.profileinstaller.ProfileInstallReceiver" >/dev/null || true
"$ADB" shell cmd package compile -f -m speed-profile "$P" || echo "Compile step failed; Android will compile the app when idle."
