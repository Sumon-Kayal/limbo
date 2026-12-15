# Component modernization

## Android build migration

AGP 8.13.2, Gradle 8.13, JDK 17, compile/target API 36, min API 28 and NDK r28c are selected across all five Gradle modules. Existing host ABIs, guest architectures, application IDs and app version are preserved. AndroidX dependencies are updated and JCenter is replaced by Maven Central. Legacy AndroidX support modules remain at their last published versions. The existing wrapper scripts/JAR are retained pending regeneration using Gradle 8.13.

## Native upgrade targets — not yet buildable

See `native-modernization.properties`. The original QEMU 5.1.0 / 2.9.1 patches, SDL2 2.0.8 glue and GLib 2.56.1 Autotools build are version-specific. Do not substitute modern tarballs into the original build and label the result as upgraded. Port GLib and Pixman to Meson, update SDL Java/JNI glue together, port QEMU JNI and configure/build patches to the Meson/Ninja build, update NDK toolchain paths and remove obsolete GCC assumptions. Then rebuild all native libraries with 16 KiB page compatibility and validate each guest/host combination. Until then the legacy native Makefile defaults remain unchanged and the modern targets are not runtime versions.

## Remaining validation

- Run Gradle configuration, Java compilation and lint on JDK 17.
- The existing SAF picker is preferred for non-shared-folder selections on Android 11+, and the foreground service now declares its required type and immutable notification PendingIntent. Raw shared-folder access, legacy path migration, edge-to-edge insets and runtime behavior still require validation or compatibility work before declaring API 36 support.
- Regenerate the Gradle wrapper and verify its distribution checksum.
- Build and boot each guest; verify JNI loading, SDL lifecycle, storage, audio, networking, 4/16 KiB page sizes and VM configuration migration.

No build or device validation is claimed by this change.

Scope: component versions and mandatory compatibility changes only. No feature additions, UI redesign, package changes, guest or host architecture changes, or unrelated refactoring.

## Native dependency cross-compilation

`bash scripts/build-native-dependencies.sh <abi>` cross-compiles libffi, PCRE2 (required by modern GLib), Pixman and GLib against NDK r28c/API 28 in an isolated prefix. The Android component workflow checks all four existing host ABIs and links a native probe against the upgraded libraries. This is a dependency migration build path, not an integrated emulator build. The QEMU and SDL Limbo-specific patches, JNI and native packaging remain to be ported; the legacy Makefile build continues to use its original native source versions. No runtime feature is added or removed. Source checksum pinning and CI/device validation remain outstanding.

## First QEMU/SDL patch port

Version-specific patches now contain the source-level migration of the Limbo entry point, QEMU shared-library Meson target, display refresh, VGA redraw, SDL renderer and resolution callbacks, VNC refresh and keyboard behavior, audio defaults and SDL mouse/AAudio hooks. The JNI loader prefers the version-safe `limbo_qemu_run` entry point and retains its legacy fallback. CI checks exact upstream patch application. Remaining blockers: full QEMU configure and link integration including Android filesystem symbol redirection, breakpoint invalidation hook, exported reset/shutdown symbols, updated SDL Java/JNI bridge and native library packaging. The patch check is not a compile or runtime test; legacy native build remains active until those blockers are resolved. No new user-facing functionality.

## Additional compatibility port

The QEMU patch now includes the existing SAF link-boundary wrappers and a stable reset/shutdown entry point using current QEMU enum values. The SDL audio manager now supports the SDL 2.32.10 JNI audio signatures while retaining the old overloads and Limbo's public audio state and startup delay. Full SDLActivity/SDLSurface JNI migration remains pending (native method signatures and required callbacks), as does full cross-linking and APK packaging. Do not enable the new native binaries yet.
