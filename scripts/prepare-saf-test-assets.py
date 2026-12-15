#!/usr/bin/env python3
"""Generate the SAF ABI marker only for a complete modern test APK input set.

A marker is a packaging compatibility assertion, not proof of device behavior.
Do not fabricate shared libraries or enable it for legacy/partial builds.
"""
import argparse
import os
from pathlib import Path
import subprocess

p = argparse.ArgumentParser()
p.add_argument("abi")
p.add_argument("guest", choices=("x86", "arm", "ppc", "sparc"))
p.add_argument("destination", type=Path)
args = p.parse_args()
root = Path(__file__).resolve().parent.parent
lib = root / "limbo-android-lib/src/main"
app = root / f"limbo-android-{args.guest}/src/main"
marker = args.destination / "LIMBO_SAF_TREE_ABI"
marker.unlink(missing_ok=True)
common = ("libcompat-limbo.so", "libcompat-musl.so", "libglib-2.0.so",
          "libpixman-1.so", "libSDL2.so", "libcompat-SDL2-ext.so",
          "liblimbo.so", "libcompat-SDL2-addons.so")
families = {"x86": ("i386", "x86_64"), "arm": ("arm", "aarch64"),
            "ppc": ("ppc", "ppc64"), "sparc": ("sparc", "sparc64")}
paths = {name: lib / "jniLibs" / args.abi / name for name in common}
for family in families[args.guest]:
    name = f"libqemu-system-{family}.so"
    paths[name] = app / "jniLibs" / args.abi / name
missing = [str(path) for path in paths.values() if not path.is_file()]
if missing:
    raise SystemExit("Native packaging incomplete; SAF marker withheld: " + ", ".join(missing))
tools = Path(os.environ["ANDROID_NDK_HOME"]) / "toolchains/llvm/prebuilt/linux-x86_64/bin"
def run(tool, *args):
    return subprocess.check_output([str(tools / tool), *map(str, args)], text=True)
def symbols(path):
    return {line.split()[-1] for line in run("llvm-nm", "-D", "--defined-only", path).splitlines()
            if line.split()}
for name, path in paths.items():
    header = run("llvm-readelf", "-h", path)
    if not any("Type:" in line and "DYN" in line for line in header.splitlines()):
        raise SystemExit(f"Not an ELF shared library: {path}")
    if name.startswith("libqemu-system-"):
        required = {"limbo_qemu_run", "limbo_qemu_request_stop", "limbo_saf_init", "limbo_saf_clear"}
    elif name == "liblimbo.so":
        required = {"limbo_saf_loader_abi",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_start",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_stop"}
    else:
        continue
    absent = required - symbols(path)
    if absent:
        raise SystemExit(f"SAF ABI missing in {path}: {sorted(absent)}")
pins = dict(line.split("=", 1) for line in (root / "native-modernization.properties").read_text().splitlines()
            if "=" in line and not line.startswith("#"))
version = app / "assets/QEMU_VERSION"
if not version.is_file() or version.read_text().strip() != pins["qemu"]:
    raise SystemExit("Modern QEMU firmware/version staging incomplete")
args.destination.mkdir(parents=True, exist_ok=True)
marker.write_bytes(b"1")
print("SAF ABI marker generated for test packaging; device tests still required.")
