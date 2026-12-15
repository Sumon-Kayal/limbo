#!/usr/bin/env bash
# Verify selected Android engine and bridge exports before any packaging.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"
: "${1:?Path to modern QEMU build directory}"
: "${2:?Comma-separated guest targets}"
build="$1"
targets="$2"
tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
for target in ${targets//,/ }; do
  lib="$build/libqemu-system-${target%-softmmu}.so"
  test -f "$lib"
  "$tools/llvm-readelf" -h "$lib" | grep -E 'Type:.*DYN'
  for symbol in limbo_qemu_run limbo_qemu_request_stop limbo_saf_init limbo_saf_clear; do
    "$tools/llvm-nm" -D --defined-only "$lib" | awk -v name="$symbol" '$NF == name {found=1} END {exit !found}'
  done
  "$tools/llvm-readelf" -d "$lib" | grep NEEDED || true
done
echo "Shared engine ABI checks passed. Full APK/runtime validation remains mandatory."
