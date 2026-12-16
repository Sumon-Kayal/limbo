#!/usr/bin/env bash
# Stage a real Android build into an isolated generated directory.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
abi="${1:?Host ABI}"
if [[ "$abi" != arm64-v8a ]]; then
  echo "Limbo APK packaging supports only arm64-v8a hosts" >&2
  exit 2
fi
guest="${2:?Guest family}"
stage="${3:?Output directory}"
case "$guest" in
  x86) targets=i386-softmmu,x86_64-softmmu ;;
  arm) targets=arm-softmmu,aarch64-softmmu ;;
  ppc) targets=ppc-softmmu,ppc64-softmmu ;;
  sparc) targets=sparc-softmmu,sparc64-softmmu ;;
  *) echo "Invalid guest family" >&2; exit 2 ;;
esac
mkdir -p "$stage"
stage="$(cd "$stage" && pwd)"
work="$stage/native-build"
NATIVE_BUILD_DIR="$work" bash "$root/scripts/build-native-engine.sh" "$abi" "$targets"
version="$(sed -n 's/^qemu=//p' "$root/native-modernization.properties")"
out="$stage/package"
tmp="$(mktemp -d "$stage/.package.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/jniLibs/$abi" "$tmp/assets/roms"
cp "$work/liblimbo.so" "$work/prefix/lib/libSDL2.so" "$tmp/jniLibs/$abi/"
for target in ${targets//,/ }; do
  cp "$work/qemu-build/libqemu-system-${target%-softmmu}.so" "$tmp/jniLibs/$abi/"
done
# Copy the exact upstream installable blob list, rather than source files.
python3 - "$work/upstream/qemu-$version/pc-bios" "$tmp/assets/roms" <<'PY'
import bz2
import re
import shutil
import sys
from pathlib import Path
source, target = map(Path, sys.argv[1:])
meson = (source / "meson.build").read_text()
blobs = re.search(r"(?m)^blobs = \[([\s\S]*?)^\]", meson)
if not blobs:
    raise SystemExit("QEMU firmware list not found")
for name in re.findall(r"'([^']+)'", blobs.group(1)):
    shutil.copy2(source / name, target / name)
# EDK2 release blobs are compressed in upstream tarballs.
for blob in source.glob("edk2-*.fd.bz2"):
    with bz2.open(blob, "rb") as inp, (target / blob.name.removesuffix(".bz2")).open("wb") as out:
        shutil.copyfileobj(inp, out)
for subdir in ("keymaps", "descriptors", "dtb"):
    src = source / subdir
    if src.is_dir():
        dest = target / subdir
        dest.mkdir(exist_ok=True)
        for path in src.rglob("*"):
            if path.is_file() and path.name not in ("meson.build", "Makefile") and path.suffix not in (".c", ".h", ".dts", ".dtsi"):
                output = dest / path.relative_to(src)
                output.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(path, output)
PY
cp "$work/upstream/qemu-$version/VERSION" "$tmp/assets/QEMU_VERSION"
mkdir -p "$tmp/assets/roms/etc"
printf 'nameserver 8.8.8.8\n' > "$tmp/assets/roms/etc/resolv.conf"
# Do not expose a partially staged package.
if [[ -e "$out" ]]; then
  echo "Staging directory already exists: $out" >&2
  exit 1
fi
python3 "$root/scripts/prepare-saf-test-assets.py" "$abi" "$guest" "$tmp/assets" --stage "$tmp"
mv -T "$tmp" "$out"
trap - EXIT
echo "Verified modern native staging: $out"
