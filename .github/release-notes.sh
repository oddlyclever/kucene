#!/usr/bin/env bash
# Prints the CHANGELOG.md section of a version, without its heading, for use as GitHub release notes.
# Fails when the section is missing, empty or longer than GitHub accepts, so that publish.yml can check it before it
# publishes anything.
#
# Usage: .github/release-notes.sh <version> [changelog]
set -euo pipefail

VERSION=${1:?usage: release-notes.sh <version> [changelog]}
CHANGELOG=${2:-CHANGELOG.md}
MAX_CHARS=125000

# The section ends at the next version heading or at the link definitions that close the file.
NOTES=$(awk -v heading="## [$VERSION]" '
  index($0, heading) == 1 { inside = 1; next }
  inside && (/^## / || /^\[[^]]+\]: /) { exit }
  inside { print }
' "$CHANGELOG" | sed '/./,$!d')

if [ -z "$NOTES" ]; then
  echo "::error::$CHANGELOG has no notes under a \"## [$VERSION]\" heading." >&2
  exit 1
fi
if [ "${#NOTES}" -gt "$MAX_CHARS" ]; then
  echo "::error::The $VERSION notes are ${#NOTES} characters; GitHub accepts $MAX_CHARS." >&2
  exit 1
fi
printf '%s\n' "$NOTES"
