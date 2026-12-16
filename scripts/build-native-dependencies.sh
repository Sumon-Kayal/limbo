#!/usr/bin/env bash
# Cross-compile updated native dependencies in an isolated prefix.
# This does not replace the existing QEMU/SDL JNI integration.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
versions="$root/native-modernization.properties"
version() { sed -n "s/^$1=//p" "$versions"; }
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the pinned Android NDK}"
abi="${1:-arm64-v8a}"
api="$(version androidApi)"
case "$abi" in
  arm64-v8a) triple=aarch64-linux-android; host=aarch64-linux-android; family=aarch64; cpu=aarch64 ;;
  armeabi-v7a) triple=armv7a-linux-androideabi; host=arm-linux-androideabi; family=arm; cpu=armv7a ;;
  x86) triple=i686-linux-android; host=i686-linux-android; family=x86; cpu=i686 ;;
  x86_64) triple=x86_64-linux-android; host=x86_64-linux-android; family=x86_64; cpu=x86_64 ;;
  *) echo "Unsupported Android ABI: $abi" >&2; exit 2 ;;
esac
ndk="$(cd "$ANDROID_NDK_HOME" && pwd)"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64"
cc="$toolchain/bin/${triple}${api}-clang"
cxx="$toolchain/bin/${triple}${api}-clang++"
test -x "$cc"
work="${NATIVE_BUILD_DIR:-$root/build/native-modern/$abi-api$(version androidApi)-$(version ndk)-$(version glib)-$(version libffi)-$(version pixman)-$(version pcre2)}"
mkdir -p "$work"
work="$(cd "$work" && pwd)"
exec 8>"$work/.dependencies.lock"
flock -n 8 || { echo "Dependency build already running in $work" >&2; exit 1; }
prefix="$work/prefix"
dependency_identity() {
  { printf '%s\n' "$abi" "$api" "$ndk"; sha256sum "$root/native-modernization.properties" "$root/native-source-checksums.txt" "$ndk/source.properties"; } | sha256sum | awk '{print $1}'
}
identity="$(dependency_identity)"
if [[ ! -f "$work/.dependency-identity" || "$(cat "$work/.dependency-identity")" != "$identity" ]]; then
  # Only remove generated build directories; keep verified downloads reusable.
  rm -rf "$prefix" "$work/src" "$work/libffi-build" "$work/pcre2-build" "$work/pixman-meson" "$work/glib-meson"
fi
# A failed or interrupted build must never advertise a complete prefix.
rm -f "$work/.dependency-identity"
mkdir -p "$prefix" "$work/src" "$work/downloads"
jobs="${BUILD_THREADS:-$(nproc)}"
export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig:$prefix/share/pkgconfig"
unset PKG_CONFIG_PATH PKG_CONFIG_SYSROOT_DIR
download() {
  local url="$1" name="$2" archive="$work/downloads/${1##*/}"
  if [[ ! -f "$archive" ]]; then
    curl --fail --location --retry 3 --proto '=https' "$url" -o "$archive.part"
    bash "$root/scripts/verify-source-archive.sh" "$archive.part" "${url##*/}"
    mv "$archive.part" "$archive"
  fi
  bash "$root/scripts/verify-source-archive.sh" "$archive" "${url##*/}"
  if [[ ! -d "$work/src/$name" ]]; then
    local tmp
    tmp="$(mktemp -d "$work/src/.$name.XXXXXX")"
    if ! tar -xf "$archive" --strip-components=1 -C "$tmp"; then
      rm -rf "$tmp"
      return 1
    fi
    if ! mv -T "$tmp" "$work/src/$name"; then
      rm -rf "$tmp"
      return 1
    fi
  fi
}
cross="$work/android.ini"
cat > "$cross" <<EOF
[binaries]
c = '$cc'
cpp = '$cxx'
ar = '$toolchain/bin/llvm-ar'
strip = '$toolchain/bin/llvm-strip'
pkg-config = 'pkg-config'
[host_machine]
system = 'android'
cpu_family = '$family'
cpu = '$cpu'
endian = 'little'
[properties]
needs_exe_wrapper = true
pkg_config_libdir = ['$prefix/lib/pkgconfig', '$prefix/share/pkgconfig']
[built-in options]
c_args = ['-fPIC']
cpp_args = ['-fPIC']
c_link_args = ['-Wl,-z,max-page-size=16384']
cpp_link_args = ['-Wl,-z,max-page-size=16384']
EOF
ffi="$(version libffi)"
pixman="$(version pixman)"
glib="$(version glib)"
pcre2="$(version pcre2)"
download "https://github.com/libffi/libffi/releases/download/v$ffi/libffi-$ffi.tar.gz" libffi
download "https://www.cairographics.org/releases/pixman-$pixman.tar.gz" pixman
download "https://download.gnome.org/sources/glib/${glib%.*}/glib-$glib.tar.xz" glib
download "https://github.com/PCRE2Project/pcre2/releases/download/pcre2-$pcre2/pcre2-$pcre2.tar.bz2" pcre2
autotools() {
  local name="$1"; shift
  mkdir -p "$work/$name-build"
  (
    cd "$work/$name-build"
    CC="$cc" CXX="$cxx" AR="$toolchain/bin/llvm-ar" RANLIB="$toolchain/bin/llvm-ranlib" \
      STRIP="$toolchain/bin/llvm-strip" CFLAGS="-O2 -fPIC" \
      "$work/src/$name/configure" --host="$host" --build="$(gcc -dumpmachine)" \
      --prefix="$prefix" --libdir="$prefix/lib" --disable-shared --enable-static "$@"
    make -j"$jobs"
    make install
  )
}
autotools libffi
autotools pcre2 --disable-pcre2-16 --disable-pcre2-32 --disable-jit
meson_build() {
  local name="$1"; shift
  local wipe=()
  if [[ -f "$work/$name-meson/meson-private/coredata.dat" ]]; then wipe=(--wipe); fi
  meson setup "${wipe[@]}" "$work/$name-meson" "$work/src/$name" --cross-file "$cross" \
    --prefix="$prefix" --libdir=lib --buildtype=release --default-library=static \
    -Db_staticpic=true "$@"
  meson compile -C "$work/$name-meson" -j "$jobs"
  meson install -C "$work/$name-meson"
}
# The original Limbo build disabled ARMv7 SIMD fast paths. Preserve that
# behavior when the modern NDK no longer ships the old cpu-features header.
pixman_arm=()
if [[ "$abi" == armeabi-v7a ]]; then
  pixman_arm=(-Darm-simd=disabled -Dneon=disabled)
fi
meson_build pixman -Dtests=disabled -Ddemos=disabled -Dgtk=disabled -Dlibpng=disabled "${pixman_arm[@]}"
meson_build glib -Dtests=false -Dinstalled_tests=false -Dintrospection=disabled -Dlibmount=disabled -Dselinux=disabled -Dxattr=false -Dnls=disabled
# Verify versions and link an Android shared object against the new archives.
pkg-config --modversion libffi libpcre2-8 pixman-1 glib-2.0
for pair in "libffi:$ffi" "libpcre2-8:$pcre2" "pixman-1:$pixman" "glib-2.0:$glib"; do
  test "$(pkg-config --modversion "${pair%%:*}")" = "${pair#*:}"
done
cat > "$work/probe.c" <<'EOF'
#include <ffi.h>
#include <glib.h>
#include <pixman.h>
int limbo_dependency_probe(void) {
    ffi_cif cif;
    ffi_status status = ffi_prep_cif(&cif, FFI_DEFAULT_ABI, 0, &ffi_type_void, 0);
    gchar *value = g_strdup("limbo");
    g_free(value);
    return pixman_version() + status;
}
EOF
"$cc" -shared -fPIC -Wl,--no-undefined -Wl,-z,max-page-size=16384 \
  "$work/probe.c" $(pkg-config --static --cflags --libs libffi pixman-1 glib-2.0) \
  -o "$work/liblimbo-dependency-probe.so"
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
verify_elf "$work/liblimbo-dependency-probe.so"
printf '%s\n' "$identity" > "$work/.dependency-identity.part"
mv -T "$work/.dependency-identity.part" "$work/.dependency-identity"
