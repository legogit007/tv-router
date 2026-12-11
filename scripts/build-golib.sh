#!/usr/bin/env bash
# Builds android/app/libs/golib.aar from golib/ with gomobile, so that one
# commit gives the same bytes on every machine: CI, the maintainer's Mac and
# F-Droid's build server. CI, docs/building.md and release builds all use it.
#
#   scripts/build-golib.sh
#
# Needs go, a JDK 21 javac (JAVA_HOME or PATH) and the Android SDK at
# ANDROID_HOME with platforms;android-37.1 and the NDK below.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
NDK_VERSION=28.2.13676358

# gomobile writes the absolute folder it builds the Go module in into the
# library (a `replace` line it generates, which Go keeps in the build info
# even with -trimpath). Building in the same folder everywhere keeps that
# line, and so the library, the same. It is not under $HOME, so no user name
# ends up in the APK.
BUILD_DIR=/tmp/tvrouter-build

die() { echo "$*" >&2; exit 1; }

: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$NDK_VERSION"
[ -d "$ANDROID_NDK_HOME" ] || die "NDK $NDK_VERSION not found at $ANDROID_NDK_HOME"
if [ -n "${JAVA_HOME:-}" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi
# gomobile compiles its Java classes with the javac on PATH, and other javac
# releases write different class files.
javac_version=$(javac -version 2>&1) || die "javac not found on PATH or in JAVA_HOME"
[[ $javac_version == "javac 21."* ]] ||
  die "Needs javac 21 on PATH or in JAVA_HOME (found: $javac_version)"

# gomobile builds in a module it generates, without go.mod's toolchain line,
# so whatever go is installed would compile the library. Use exactly the
# toolchain go.mod names (Go downloads it if needed).
GOTOOLCHAIN=$(sed -n 's/^toolchain //p' "$ROOT/golib/go.mod")
[ -n "$GOTOOLCHAIN" ] || die "golib/go.mod has no toolchain line"
export GOTOOLCHAIN

# The NDK's clang for macOS and for Linux are built differently, and each
# writes its own build description into every object's .comment section.
# -fno-ident leaves it out, so the C parts of the library are the same from
# either host. -O2 -g are Go's defaults for CGO_CFLAGS.
export CGO_CFLAGS="-O2 -g -fno-ident"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/bin"
cp -R "$ROOT/golib" "$BUILD_DIR/golib"
cd "$BUILD_DIR/golib"

# gomobile and gobind at the version go.mod pins, in a folder of their own
# that comes first on PATH. `gomobile init` is not run: it reinstalls gobind
# at @latest, and binding for Android doesn't need it.
GOBIN="$BUILD_DIR/bin" go install tool
export PATH="$BUILD_DIR/bin:$PATH"

# Only the ABIs the app ships (abiFilters in android/app/build.gradle.kts).
gomobile bind -target=android/arm64,android/arm -androidapi 29 -trimpath -ldflags="-s -w" \
  -o "$BUILD_DIR/golib.aar" ./wgprobe ./tvroute ./phonesend

# The folder gomobile recorded must be the fixed one. On macOS /tmp is a
# link to /private/tmp, and the recorded name depends on how the shell
# reached it.
unzip -p "$BUILD_DIR/golib.aar" jni/arm64-v8a/libgojni.so > "$BUILD_DIR/libgojni.so"
recorded=$(go version -m "$BUILD_DIR/libgojni.so" | sed -n 's/^[[:space:]]*=>[[:space:]]*\([^[:space:]]*\).*/\1/p')
[ "$recorded" = "$BUILD_DIR/golib" ] ||
  die "golib.aar records the build folder as '$recorded', not $BUILD_DIR/golib"

mkdir -p "$ROOT/android/app/libs"
cp "$BUILD_DIR/golib.aar" "$ROOT/android/app/libs/golib.aar"
cd "$ROOT"
rm -rf "$BUILD_DIR"
# Hashes to compare with a build made elsewhere.
shasum -a 256 android/app/libs/golib.aar
for abi in arm64-v8a armeabi-v7a; do
  echo "$(unzip -p android/app/libs/golib.aar "jni/$abi/libgojni.so" | shasum -a 256 | cut -d' ' -f1)  jni/$abi/libgojni.so"
done
