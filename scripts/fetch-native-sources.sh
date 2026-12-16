#!/usr/bin/env bash
# Fetch pristine upstream releases selected by the native version manifest.
# Do not apply patches for a different upstream version.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
pins="$root/native-modernization.properties"
version() { sed -n "s/^$1=//p" "$pins"; }
dest="${1:-$root/build/upstream-native}"
mkdir -p "$dest"
dest="$(cd "$dest" && pwd)"
exec 7>"$dest/.fetch.lock"
flock -n 7 || { echo "Source fetch already running in $dest" >&2; exit 1; }
fetch() {
  local component="$1" url="$2" release="$3"
  local archive="$dest/${url##*/}" target="$dest/$component-$release"
  if [[ ! -f "$archive" ]]; then
    curl --fail --location --retry 3 --proto '=https' "$url" -o "$archive.part"
    bash "$root/scripts/verify-source-archive.sh" "$archive.part" "${url##*/}"
    mv "$archive.part" "$archive"
  fi
  bash "$root/scripts/verify-source-archive.sh" "$archive" "${url##*/}"
  if [[ ! -d "$target" ]]; then
    local tmp
    tmp="$(mktemp -d "$dest/.extract.XXXXXX")"
    if ! tar -xf "$archive" --strip-components=1 -C "$tmp"; then
      rm -rf "$tmp"; return 1
    fi
    if ! mv -T "$tmp" "$target"; then
      rm -rf "$tmp"; return 1
    fi
  fi
  printf '%s %s: %s\n' "$component" "$release" "$target"
}
q="$(version qemu)"; s="$(version sdl2)"; g="$(version glib)"
f="$(version libffi)"; p="$(version pixman)"; r="$(version pcre2)"
fetch qemu "https://download.qemu.org/qemu-$q.tar.xz" "$q"
fetch SDL2 "https://www.libsdl.org/release/SDL2-$s.tar.gz" "$s"
fetch glib "https://download.gnome.org/sources/glib/${g%.*}/glib-$g.tar.xz" "$g"
fetch libffi "https://github.com/libffi/libffi/releases/download/v$f/libffi-$f.tar.gz" "$f"
fetch pixman "https://www.cairographics.org/releases/pixman-$p.tar.gz" "$p"
fetch pcre2 "https://github.com/PCRE2Project/pcre2/releases/download/pcre2-$r/pcre2-$r.tar.bz2" "$r"
test "$(cat "$dest/qemu-$q/VERSION")" = "$q"
