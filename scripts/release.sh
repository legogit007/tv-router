#!/usr/bin/env bash
# Publishes a GitHub Release of the current version: signs the release APK
# with your key, writes SHA256SUMS, tags main and uploads both to a draft
# release, then publishes the draft once you've looked at it.
#
#   scripts/release.sh
#
# Before running it:
#   1. versionCode and versionName are bumped in android/app/build.gradle.kts,
#      and CHANGELOG.md has a "## [X.Y.Z] - date" section for that version.
#   2. That commit is on main and pushed, and your checkout is clean.
#   3. The release APK is built from it (docs/building.md, sections 1-3).
#
# The steps follow GitHub's docs: the tag is pushed first and
# `gh release create --verify-tag` refuses to make one itself; assets are
# attached to a draft and only then published, as GitHub recommends when
# release immutability is on ("create releases as drafts first, attach all
# assets, and then publish"). Nothing is published without your "y".
#
# apksigner asks for the keystore password (typing shows nothing); it's never
# stored. TVROUTER_KEYSTORE and TVROUTER_KEY_ALIAS work as in
# sign-and-install.sh.
set -euo pipefail
# shellcheck source=scripts/lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
cd "$ROOT"

KEYSTORE="${TVROUTER_KEYSTORE:-$HOME/.tvrouter/release.jks}"
ALIAS="${TVROUTER_KEY_ALIAS:-tvrouter}"
BUILD_DIR="$ROOT/android/app/build/outputs/apk/release"
UNSIGNED="$BUILD_DIR/app-release-unsigned.apk"

die() { echo "$*" >&2; exit 1; }
ask() { read -r -p "$1 [y/N] " a; [ "$a" = y ] || [ "$a" = Y ]; }

command -v gh >/dev/null || die "Needs the GitHub CLI (gh): https://cli.github.com"
gh api user --jq .login >/dev/null 2>&1 || die "gh isn't logged in. Run: gh auth login"

VERSION=$(sed -n 's/^ *versionName *= *"\([^"]*\)".*/\1/p' android/app/build.gradle.kts | head -1)
[ -n "$VERSION" ] || die "Couldn't read versionName from android/app/build.gradle.kts"
TAG="v$VERSION"
APK_NAME="tv-router-$VERSION.apk"

# --- The checkout is exactly what's on GitHub's main -------------------------
[ "$(git rev-parse --abbrev-ref HEAD)" = main ] || die "Switch to main first."
[ -z "$(git status --porcelain)" ] || die "The checkout has uncommitted changes."
git fetch --quiet origin main --tags
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] ||
  die "main differs from origin/main. Push or pull first."
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  die "Tag $TAG already exists. Bump versionName for a new release."
fi

# --- The changelog has this version, and its text becomes the notes ----------
NOTES_BODY=$(awk -v v="$VERSION" '
  $0 ~ "^## \\[" v "\\]" { on = 1; next }
  on && /^## / { exit }
  on { print }' CHANGELOG.md)
[ -n "$(printf '%s' "$NOTES_BODY" | tr -d '[:space:]')" ] ||
  die "CHANGELOG.md has no \"## [$VERSION]\" section."

# --- The APK was built from this commit, for this version --------------------
[ -f "$UNSIGNED" ] || die "No release build. See docs/building.md, sections 1-3."
grep -q "\"versionName\": \"$VERSION\"" "$BUILD_DIR/output-metadata.json" ||
  die "The release build isn't version $VERSION. Build it again."
[ "$(stat -f %m "$UNSIGNED")" -ge "$(git log -1 --format=%ct)" ] ||
  die "The release build is older than the last commit. Build it again."
[ -f "$KEYSTORE" ] || die "No keystore at $KEYSTORE (docs/building.md, section 4)."

# --- Sign, check, and hash ---------------------------------------------------
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
APK="$OUT/$APK_NAME"

# --alignment-preserved: without it apksigner re-pads every stored entry, so
# the signed APK no longer matches an independent build of the same commit
# apart from the signature, which is what F-Droid's reproducible-build check
# copies the signature onto.
"$BUILD_TOOLS/apksigner" sign --alignment-preserved --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --out "$APK" "$UNSIGNED"
rm -f "$APK.idsig" # v4 signature file, only used by incremental adb installs

CERTS=$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK")
[ "$(printf '%s\n' "$CERTS" | grep -c 'certificate SHA-256 digest')" = 1 ] ||
  die "Expected exactly one signer:"$'\n'"$CERTS"
CERT_SHA=$(printf '%s\n' "$CERTS" | sed -n 's/.*certificate SHA-256 digest: //p')
grep -q "Android Debug" <<<"$CERTS" && die "Signed with a debug key."
"$BUILD_TOOLS/zipalign" -c -P 16 4 "$APK" || die "zipalign check failed (16 KB pages)."

(cd "$OUT" && shasum -a 256 "$APK_NAME" > SHA256SUMS)
APK_SHA=$(cut -d' ' -f1 "$OUT/SHA256SUMS")

# The signing certificate must stay the same from release to release, or
# Android won't install the update over the old version.
# shellcheck disable=SC2016 # the backticks are literal Markdown
PREV_CERT=$(gh release view --json body --jq .body 2>/dev/null |
  sed -n 's/.*Signing certificate SHA-256: `\([0-9a-f]*\)`.*/\1/p' | head -1 || true)
if [ -n "$PREV_CERT" ] && [ "$PREV_CERT" != "$CERT_SHA" ]; then
  die "Signing certificate differs from the latest release ($PREV_CERT)."
fi

cat > "$OUT/notes.md" <<EOF
${NOTES_BODY}

### Install

Download \`$APK_NAME\` and sideload it with \`adb install $APK_NAME\` or a file
manager on the TV. Needs Android TV or Google TV on Android 10 or later.

### Verify

- APK SHA-256: \`$APK_SHA\`
- Signing certificate SHA-256: \`$CERT_SHA\`

\`\`\`bash
shasum -a 256 -c SHA256SUMS
\`\`\`

\`\`\`bash
apksigner verify --print-certs $APK_NAME
\`\`\`

The certificate digest is the same for every release. If it isn't, don't
install the APK.
EOF

echo
echo "Release $TAG from $(git rev-parse --short HEAD)"
echo "  $APK_NAME  $APK_SHA"
echo "  signing certificate  $CERT_SHA"
echo
ask "Tag $TAG, push the tag and upload a draft release?" || die "Stopped. Nothing was tagged or uploaded."

git tag -a "$TAG" -m "TV Router $VERSION"
git push origin "refs/tags/$TAG"
gh release create "$TAG" --verify-tag --draft \
  --title "TV Router $VERSION" --notes-file "$OUT/notes.md" \
  "$APK" "$OUT/SHA256SUMS"

echo
echo "Draft: $(gh release view "$TAG" --json url --jq .url)"
echo "Check it on GitHub (the notes and both files), then come back."
if ask "Publish $TAG now?"; then
  gh release edit "$TAG" --draft=false
  echo "Published: $(gh release view "$TAG" --json url --jq .url)"
else
  echo "Left as a draft. Publish it later with: gh release edit $TAG --draft=false"
fi
