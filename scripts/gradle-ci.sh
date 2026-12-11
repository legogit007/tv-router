#!/usr/bin/env bash
# Runs ./gradlew for CI, and runs it again after a pause when it failed only
# because a dependency download was refused or timed out.
#
#   scripts/gradle-ci.sh <gradle arguments>   (from the android folder)
#
# Why: Maven Central answers busy shared addresses, such as GitHub's hosted
# runners, with HTTP 429 for a short time (central.sonatype.org/faq/429-error).
# Gradle then stops using that repository for the rest of the build. A new
# Gradle run a minute later usually gets through. Sonatype asks clients not to
# retry hard, so this waits 60 s and then 180 s, and gives up after that.
# Any other failure, such as a test or a compile error, is not retried.
set -uo pipefail

log="$(mktemp)"
trap 'rm -f "$log"' EXIT

# Lines Gradle prints when a download failed on the network, not in the build.
# A refused plugin download shows only as "could not resolve plugin artifact",
# with no status code. A plugin version that really doesn't exist prints the
# same line, so that mistake costs two retries before it fails.
network_error="Received status code (408|429|5[0-9][0-9]) from server|Could not (GET|HEAD) '|(Read|Connect) timed out|Connection reset|could not resolve plugin artifact"

for wait in 60 180 0; do
  ./gradlew "$@" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  [ "$status" -eq 0 ] && exit 0
  if [ "$wait" -eq 0 ] || ! grep -Eq "$network_error" "$log"; then
    exit "$status"
  fi
  echo "::warning::Gradle could not download a dependency (see the log above). Trying again in ${wait} s."
  sleep "$wait"
done
