#!/usr/bin/env bash
# Independent cross-build check of the selected SDL/QEMU sources. Not an APK.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
pins="$root/native-modernization.properties"
version() { sed -n "s/^$1=//p" "$pins"; }
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"
abi="${1:-arm64-v8a}"
targets="${2:-x86_64-softmmu}"
api="$(version androidApi)"
case "$abi" in
  arm64-v8a) triple=aarch64-linux-android; cpu=aarch64 ;;
  armeabi-v7a|x86) echo "QEMU 11.1.4 requires a 64-bit host" >&2; exit 2 ;;
  x86_64) triple=x86_64-linux-android; cpu=x86_64 ;;
  *) echo "Unknown ABI: $abi" >&2; exit 2 ;;
esac
ndk="$(cd "$ANDROID_NDK_HOME" && pwd)"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64"
work="${NATIVE_BUILD_DIR:-$root/build/native-modern/$abi-qemu$(version qemu)-sdl$(version sdl2)-api$(version androidApi)-$(version ndk)-$(version glib)-$(version libffi)-$(version pixman)-$(version pcre2)}"
mkdir -p "$work"
work="$(cd "$work" && pwd)"
exec 9>"$work/.engine.lock"
flock -n 9 || { echo "Native engine build already running in $work" >&2; exit 1; }
export NATIVE_BUILD_DIR="$work"
prefix="$work/prefix"
dependency_identity() {
  { printf '%s\n' "$abi" "$api" "$ndk"; sha256sum "$root/native-modernization.properties" "$root/native-source-checksums.txt" "$ndk/source.properties"; } | sha256sum | awk '{print $1}'
}
identity="$(dependency_identity)"
valid_dependencies() {
  [[ -f "$work/.dependency-identity" && "$(cat "$work/.dependency-identity")" == "$identity" && -f "$prefix/lib/pkgconfig/glib-2.0.pc" ]]
}
if ! valid_dependencies; then
  bash "$root/scripts/build-native-dependencies.sh" "$abi"
fi
# Hold the dependency lock throughout SDL/QEMU configuration, linking and
# verification. Acquire it only after the nested dependency build returns.
exec 8>"$work/.dependencies.lock"
flock -n 8 || { echo "Dependency build already running in $work" >&2; exit 1; }
valid_dependencies || { echo "Dependency prefix changed during engine setup; retry" >&2; exit 1; }
export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig:$prefix/share/pkgconfig"
unset PKG_CONFIG_PATH PKG_CONFIG_SYSROOT_DIR
for pair in "libffi:$(version libffi)" "libpcre2-8:$(version pcre2)" "pixman-1:$(version pixman)" "glib-2.0:$(version glib)"; do
  test "$(pkg-config --modversion "${pair%%:*}")" = "${pair#*:}"
done
if [[ ! -f "$work/.engine-dependency-identity" || "$(cat "$work/.engine-dependency-identity")" != "$identity" ]]; then
  rm -rf "$work/sdl-build" "$work/qemu-build"
fi
rm -f "$work/.engine-dependency-identity"
bash "$root/scripts/fetch-native-sources.sh" "$work/upstream"
sdl="$work/upstream/SDL2-$(version sdl2)"
qemu="$work/upstream/qemu-$(version qemu)"
# Recreate pristine QEMU patch inputs for repeatable upgrades and retries.
# The tarball is kept in the download cache. Reuse other untouched sources.
qemu_archive="$work/upstream/qemu-$(version qemu).tar.xz"
for file in meson.build util/oslib-posix.c block/file-posix.c system/main.c block/meson.build block/vvfat.c util/osdep.c include/ui/console.h ui/console.c ui/sdl2.c ui/vnc.c hw/display/vga.c audio/audio.c ui/sdl2-2d.c hw/core/loader.c hw/i386/x86-common.c; do
  tar -xOf "$qemu_archive" "qemu-$(version qemu)/$file" > "$qemu/$file.pristine"
  mv "$qemu/$file.pristine" "$qemu/$file"
done
for suffix in android-shm android-statx android-engine android-saf android-ui android-disk android-boot android-vvfat-errors; do
  patch --batch --forward --fuzz=0 -d "$qemu" -p1 < "$root/limbo-android-lib/src/main/jni/patches/qemu-$(version qemu)-$suffix.patch"
done
cp "$root/limbo-android-lib/src/main/jni/modern/limbo-saf.c" "$qemu/block/limbo-saf.c"
cp "$root/limbo-android-lib/src/main/jni/modern/limbo-saf.h" "$qemu/block/limbo-saf.h"
# SDL2 still expects the NDK's historic cpufeatures source. Keep the compiler
# on r30; use a separate, explicit compatibility source directory if needed.
cpufeatures="${ANDROID_CPUFEATURES_DIR:-$ndk/sources/android/cpufeatures}"
test -f "$cpufeatures/cpu-features.c"
test -f "$cpufeatures/cpu-features.h"
cpufeatures="$(cd "$cpufeatures" && pwd)"
# Always read the original CMake file from the pinned archive, not a previously
# rewritten cached source. Python's literal replacement also handles path punctuation.
archive="$work/upstream/SDL2-$(version sdl2).tar.gz"
tar -xOf "$archive" "SDL2-$(version sdl2)/src/audio/SDL_audio.c" > "$sdl/src/audio/SDL_audio.c.pristine"
mv "$sdl/src/audio/SDL_audio.c.pristine" "$sdl/src/audio/SDL_audio.c"
patch --batch --forward --fuzz=0 -d "$sdl" -p1 < "$root/limbo-android-lib/src/main/jni/patches/sdl2-$(version sdl2)-android-audio-devices.patch"
tar -xOf "$archive" "SDL2-$(version sdl2)/CMakeLists.txt" > "$sdl/CMakeLists.txt.pristine"
python3 - "$sdl/CMakeLists.txt.pristine" "$sdl/CMakeLists.txt" "$cpufeatures" <<'PY'
from pathlib import Path
import sys
source, dest, cpu = sys.argv[1:]
original = Path(source).read_text()
anchor = "${ANDROID_NDK}/sources/android/cpufeatures"
if anchor not in original:
    raise SystemExit("SDL cpufeatures anchor missing")
Path(dest).write_text(original.replace(anchor, cpu))
PY
rm "$sdl/CMakeLists.txt.pristine"
# Keep Limbo input JNI inside SDL2; these functions use private SDL interfaces.
cat >> "$sdl/CMakeLists.txt" <<EOF
if(ANDROID AND TARGET SDL2)
  target_sources(SDL2 PRIVATE
    "$root/limbo-android-lib/src/main/jni/compat/sdl-extensions/SDL_limbomouse.c"
    "$root/limbo-android-lib/src/main/jni/compat/sdl-extensions/SDL_limboscreen.c"
    "$root/limbo-android-lib/src/main/jni/modern/limbo-sdl-audio.c")
  target_include_directories(SDL2 PRIVATE "$sdl" "$sdl/src" "$sdl/include")
endif()
EOF
jobs="${BUILD_THREADS:-$(nproc)}"
cmake -S "$sdl" -B "$work/sdl-build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$api" \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$prefix" \
  -DCMAKE_INSTALL_LIBDIR=lib -DSDL_SHARED=ON -DSDL_STATIC=OFF \
  -DSDL_TEST=OFF -DSDL_TESTS=OFF -DSDL2_DISABLE_SDL2MAIN=ON \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
cmake --build "$work/sdl-build" --parallel "$jobs"
cmake --install "$work/sdl-build"
test -f "$prefix/lib/libSDL2.so"
# Verify every ELF load segment is aligned to at least 16 KiB.
verify_elf() {
  local elf="$1" alignment
  local -a aligns
  "$toolchain/bin/llvm-readelf" -h -l "$elf"
  mapfile -t aligns < <("$toolchain/bin/llvm-readelf" -W -l "$elf" | awk '$1 == "LOAD" {print $NF}')
  (( ${#aligns[@]} > 0 ))
  for alignment in "${aligns[@]}"; do
    if (( alignment < 16384 )); then
      echo "Invalid ELF segment alignment: $elf: $alignment" >&2
      return 1
    fi
  done
}
verify_elf "$prefix/lib/libSDL2.so"
# Create the compiler/binutils prefix expected by QEMU's configure.
mkdir -p "$work/bin" "$work/qemu-build"
for name in ar nm ranlib strip objcopy readelf objdump; do
  ln -sfn "$toolchain/bin/llvm-$name" "$work/bin/android-$name"
done
ln -sfn "$(command -v pkg-config)" "$work/bin/android-pkg-config"
export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig:$prefix/share/pkgconfig"
unset PKG_CONFIG_PATH PKG_CONFIG_SYSROOT_DIR
(
  cd "$work/qemu-build"
  "$qemu/configure" \
    --cross-prefix="$work/bin/android-" --host-cc=gcc \
    --cc="$toolchain/bin/${triple}${api}-clang" \
    --cxx="$toolchain/bin/${triple}${api}-clang++" --cpu="$cpu" \
    --target-list="$targets" --enable-download -Dslirp:default_library=static \
    --disable-docs --disable-tools --disable-guest-agent \
    --disable-gtk --disable-opengl --disable-curses --disable-spice \
    --disable-kvm --enable-tcg --enable-sdl --enable-vnc \
    --enable-slirp --enable-fdt=internal --audio-drv-list=sdl \
    --disable-vnc-jpeg --disable-png --disable-vnc-sasl \
    --disable-linux-aio --disable-linux-io-uring --disable-seccomp \
    --disable-vhost-net --disable-vhost-user --disable-virtfs \
    --disable-gnutls --disable-nettle --disable-capstone \
    --extra-cflags="-I$prefix/include -fPIC -D__LIMBO__" \
    --extra-ldflags="-L$prefix/lib -Wl,-z,max-page-size=16384 -llog"
  # Build the selected emulator targets, not unrelated upstream examples/tests.
  binaries=()
  for target in ${targets//,/ }; do
    binaries+=("qemu-system-${target%-softmmu}" "libqemu-system-${target%-softmmu}.so")
  done
  ninja -j "$jobs" "${binaries[@]}"
)
for target in ${targets//,/ }; do
  binary="$work/qemu-build/qemu-system-${target%-softmmu}"
  test -f "$binary"
  verify_elf "$binary"
  engine="$work/qemu-build/libqemu-system-${target%-softmmu}.so"
  test -f "$engine"
  verify_elf "$engine"
  for symbol in limbo_qemu_run limbo_qemu_request_stop limbo_saf_init limbo_saf_clear; do
    "$toolchain/bin/llvm-nm" -D --defined-only "$engine" | awk -v name="$symbol" '$NF == name {found=1} END {exit !found}'
  done
done
bash "$root/scripts/verify-modern-engine.sh" "$work/qemu-build" "$targets"
bash "$root/scripts/build-modern-loader.sh" "$abi" "$work"
printf '%s\n' "$identity" > "$work/.engine-dependency-identity.part"
mv -T "$work/.engine-dependency-identity.part" "$work/.engine-dependency-identity"
echo "Modern shared engine and JNI loader compile checks passed; APK and runtime testing remain required."
