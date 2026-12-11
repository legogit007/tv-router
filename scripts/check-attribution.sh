#!/usr/bin/env bash
# Fails a pull request that carries an AI coding tool's attribution, because a
# squash merge would copy it onto main:
#   - a commit authored or committed with the tool's address (GitHub adds a
#     Co-authored-by line for every commit author other than the person
#     merging, so the tool would be listed as a co-author on main);
#   - a co-author or session trailer, or a session link, in a commit message
#     (squash merges here copy every commit message into the main commit);
#   - a tool footer, session link or "Requested by" line in the description.
#
#   scripts/check-attribution.sh BASE_SHA HEAD_SHA
#
# The description is read from PR_BODY in the environment (may be empty).
set -euo pipefail

base="${1:?usage: check-attribution.sh BASE_SHA HEAD_SHA}"
head="${2:?usage: check-attribution.sh BASE_SHA HEAD_SHA}"

tool_address='@anthropic\.com>?$'
commit_message='^(co-authored-by:.*@anthropic\.com|claude-session:)|claude\.ai/code'
description='claude\.ai/code|generated (by|with) \[?claude|^_?requested by '

# Stop on a commit this clone does not have, instead of checking nothing.
for rev in "$base" "$head"; do
  if ! git rev-parse --quiet --verify "$rev^{commit}" >/dev/null; then
    echo "::error::Commit $rev is not in this clone (check out with fetch-depth: 0)."
    exit 1
  fi
done

# Prints each line of $1 indented, under an error message.
show() {
  local line
  while IFS= read -r line; do echo "  $line"; done <<<"$1"
}

failed=0

while IFS= read -r sha; do
  [[ -n "$sha" ]] || continue
  short="${sha:0:7}"
  who="$(git log -1 --format='%ae%n%ce' "$sha")"
  if grep -qiE "$tool_address" <<<"$who"; then
    echo "::error::Commit $short was authored or committed with an AI tool's address." \
      "Set git user.name and user.email to your GitHub identity, then amend or recommit."
    failed=1
  fi
  lines="$(git log -1 --format=%B "$sha" | grep -iE "$commit_message" || true)"
  if [[ -n "$lines" ]]; then
    echo "::error::Commit $short has AI tool attribution in its message. Remove these lines:"
    show "$lines"
    failed=1
  fi
done <<<"$(git rev-list "$head" "^$base")"

lines="$(printf '%s\n' "${PR_BODY:-}" | tr -d '\r' | grep -iE "$description" || true)"
if [[ -n "$lines" ]]; then
  echo "::error::The pull request description has AI tool attribution. Edit it to remove these lines:"
  show "$lines"
  failed=1
fi

if [[ "$failed" -eq 0 ]]; then
  echo "No AI tool attribution in commits $base..$head or in the description."
fi
exit "$failed"
