#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
archive="${1:?Archive path}"
name="${2:?Exact release name}"
mapfile -t matches < <(awk -v name="$name" '$1 !~ /^#/ && $2 == name {print $1, $3}' "$root/native-source-checksums.txt")
if [[ "${#matches[@]}" -ne 1 ]]; then
  echo "No unique pinned checksum for $name" >&2; exit 1
fi
read -r algorithm expected <<< "${matches[0]}"
case "$algorithm" in
  sha256) tool=sha256sum; pattern='^[0-9a-f]{64}$' ;;
  sha512) tool=sha512sum; pattern='^[0-9a-f]{128}$' ;;
  *) exit 1 ;;
esac
[[ "$expected" =~ $pattern ]] || exit 1
actual="$("$tool" "$archive")"
if [[ "${actual%% *}" != "$expected" ]]; then
  echo "Checksum mismatch: $name" >&2; exit 1
fi
echo "Verified $name ($algorithm)"
