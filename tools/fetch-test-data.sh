#!/usr/bin/env bash
# Downloads what the end-to-end tests patch: free apps from F-Droid and a public patch bundle.
# Everything is pinned, so a failure is a change of ours. Usage: tools/fetch-test-data.sh <dir>
set -euo pipefail
dir="${1:?usage: $0 <dir>}"
mkdir -p "$dir"

fetch() { # url sha256 name
  local file="$dir/$3"
  if [ ! -f "$file" ] || ! echo "$2  $file" | sha256sum -c --status; then
    curl -fsSL --retry 4 --retry-all-errors -o "$file" "$1"
  fi
  echo "$2  $file" | sha256sum -c
}

fetch https://f-droid.org/repo/org.quantumbadger.redreader_119.apk 94ae92ce67a90aee4fdb05dbe2847f5eae6a312ce5fc4a1f7799e2772b797093 redreader.apk
fetch https://f-droid.org/repo/org.fossify.calendar_25.apk 2825816d0a972bd85eb289e556221293fadecfd3179a4a2531bde6f89c6f0238 calendar.apk
fetch https://github.com/hxreborn/morphe-patches/releases/download/v1.110.0/patches-1.110.0.mpp 1fcdf301a1d90565c0656204d70c9614aafa4b83d1f8b70cb3dbab9cd735f7cc bundle.mpp
