#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
patches="$root/limbo-android-lib/src/main/jni/patches"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
qemu="$(sed -n 's/^qemu=//p' "$root/native-modernization.properties")"
sdl="$(sed -n 's/^sdl2=//p' "$root/native-modernization.properties")"
check() {
  local url="$1" name="$2" patchfile="$3"
  mkdir "$work/$name"
  curl --fail --location --retry 3 --proto '=https' "$url" -o "$work/$name.tar"
  tar -xf "$work/$name.tar" -C "$work/$name" --strip-components=1
  patch --batch --forward --fuzz=0 --dry-run -d "$work/$name" -p1 < "$patches/$patchfile"
  patch --batch --forward --fuzz=0 -d "$work/$name" -p1 < "$patches/$patchfile"
}
check "https://download.qemu.org/qemu-$qemu.tar.xz" qemu "qemu-$qemu.patch"
check "https://www.libsdl.org/release/SDL2-$sdl.tar.gz" sdl "sdl2-$sdl.patch"
