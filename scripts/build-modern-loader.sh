#!/usr/bin/env bash
# Compile the real VMExecutor JNI library against the modern NDK.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
: "${ANDROID_NDK_HOME:?}"
abi="${1:?ABI}"
work="${2:?Native work directory}"
api="$(sed -n 's/^androidApi=//p' "$root/native-modernization.properties")"
case "$abi" in
  arm64-v8a) triple=aarch64-linux-android ;;
  armeabi-v7a) triple=armv7a-linux-androideabi ;;
  x86) triple=i686-linux-android ;;
  x86_64) triple=x86_64-linux-android ;;
  *) exit 2 ;;
esac
tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
qemu="$work/upstream/qemu-$(sed -n 's/^qemu=//p' "$root/native-modernization.properties")"
jni="$root/limbo-android-lib/src/main/jni"
"$tools/${triple}${api}-clang" -shared -fPIC -O2 -DLIMBO_MODERN_LOADER \
  -D__ANDROID_HAVE_STRCHRNUL__ -I"$qemu/include" -I"$jni/compat" \
  -include "$jni/compat/limbo_logutils.h" \
  "$jni/limbo/vm-executor-jni.c" "$jni/modern/limbo-compat.c" \
  -Wl,-soname,liblimbo.so -Wl,--no-undefined -Wl,-z,max-page-size=16384 -ldl -llog \
  -o "$work/liblimbo.so"
"$tools/llvm-nm" -D --defined-only "$work/liblimbo.so" | grep ' limbo_saf_loader_abi$'
