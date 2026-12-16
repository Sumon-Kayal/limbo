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
p.add_argument("abi", choices=("arm64-v8a",))
p.add_argument("guest", choices=("x86", "arm", "ppc", "sparc"))
p.add_argument("destination", type=Path)
p.add_argument("--stage", required=True, type=Path)
args = p.parse_args()
root = Path(__file__).resolve().parent.parent
lib = root / "limbo-android-lib/src/main"
app = root / f"limbo-android-{args.guest}/src/main"
marker = args.destination / "LIMBO_SAF_TREE_ABI"
marker.unlink(missing_ok=True)
common = ("liblimbo.so", "libSDL2.so")
families = {"x86": ("i386", "x86_64"), "arm": ("arm", "aarch64"),
            "ppc": ("ppc", "ppc64"), "sparc": ("sparc", "sparc64")}
paths = {name: args.stage / "jniLibs" / args.abi / name for name in common}
for family in families[args.guest]:
    name = f"libqemu-system-{family}.so"
    paths[name] = args.stage / "jniLibs" / args.abi / name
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
    if not any("Machine:" in line and "AArch64" in line for line in header.splitlines()):
        raise SystemExit(f"Not an ARM64 ELF library: {path}")
    if not any("Type:" in line and "DYN" in line for line in header.splitlines()):
        raise SystemExit(f"Not an ELF shared library: {path}")
    if name.startswith("libqemu-system-"):
        required = {"limbo_qemu_run", "limbo_qemu_request_stop", "limbo_saf_init", "limbo_saf_clear"}
    elif name == "liblimbo.so":
        required = {"limbo_saf_loader_abi",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_start",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_stop"}
    elif name == "libSDL2.so":
        required = {"JNI_OnLoad",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_nativeMouseEvent",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_nativeMouseBounds",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_nativeFullscreen",
                    "Java_com_max2idea_android_limbo_jni_VMExecutor_nativeEnableAaudio"}
    else:
        continue
    absent = required - symbols(path)
    if absent:
        raise SystemExit(f"SAF ABI missing in {path}: {sorted(absent)}")
pins = dict(line.split("=", 1) for line in (root / "native-modernization.properties").read_text().splitlines()
            if "=" in line and not line.startswith("#"))
version = args.stage / "assets/QEMU_VERSION"
if not version.is_file() or version.read_text().strip() != pins["qemu"]:
    raise SystemExit("Modern QEMU firmware/version staging incomplete")
# Refuse versioned or missing runtime dependencies. Android system libraries
# must have a stub for the selected API/ABI in the pinned NDK.
triples = {"arm64-v8a": "aarch64-linux-android"}
syslib = tools.parent / "sysroot/usr/lib" / triples[args.abi] / pins["androidApi"]
import re
for path in paths.values():
    dynamic = run("llvm-readelf", "-d", path)
    for name in re.findall(r"Shared library: \[([^\]]+)\]", dynamic):
        if name not in paths and not (syslib / name).is_file():
            raise SystemExit(f"Unpackaged runtime dependency: {path.name}: {name}")
    headers = run("llvm-readelf", "-W", "-l", path)
    aligns = [int(line.split()[-1], 0) for line in headers.splitlines()
              if line.lstrip().startswith("LOAD ")]
    if not aligns or min(aligns) < 16384:
        raise SystemExit(f"Invalid ELF segment alignment: {path}")
args.destination.mkdir(parents=True, exist_ok=True)
marker.write_bytes(b"1")
print("SAF ABI marker generated for test packaging; device tests still required.")
