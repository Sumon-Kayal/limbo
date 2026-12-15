#!/usr/bin/env python3
"""Fail closed when the selected emulator native libraries are missing."""
import re
import sys
import zipfile

apk, abi, guest = sys.argv[1:4]
require_saf = '--require-saf' in sys.argv[4:]
guests = {
    "x86": ("i386", "x86_64"),
    "arm": ("arm", "aarch64"),
    "ppc": ("ppc", "ppc64"),
    "sparc": ("sparc", "sparc64"),
}
required = (
    "libcompat-limbo.so", "libcompat-musl.so", "libglib-2.0.so",
    "libpixman-1.so", "libSDL2.so", "libcompat-SDL2-ext.so", "liblimbo.so",
    "libcompat-SDL2-addons.so",
)
with zipfile.ZipFile(apk) as archive:
    names = set(archive.namelist())
    prefix = f"lib/{abi}/"
    missing = [prefix + name for name in required if prefix + name not in names]
    missing.extend(prefix + f"libqemu-system-{name}.so"
                   for name in guests[guest]
                   if prefix + f"libqemu-system-{name}.so" not in names)
    foreign = sorted({p.split("/")[1] for p in names
                      if re.match(r"lib/[^/]+/[^/]+\.so$", p)
                      and not p.startswith(prefix)})
    if foreign:
        raise SystemExit(f"Unexpected host ABIs: {foreign}")
    if missing:
        raise SystemExit("Native integration incomplete; refusing to publish APK: " + ", ".join(missing))
    if "assets/QEMU_VERSION" not in names:
        raise SystemExit("Native QEMU version asset is missing")
    if require_saf and ("assets/LIMBO_SAF_TREE_ABI" not in names
                        or archive.read("assets/LIMBO_SAF_TREE_ABI") != b"1"):
        raise SystemExit("SAF test ABI marker is missing or invalid")
    print("Required native libraries present. Device runtime testing is still required.")
