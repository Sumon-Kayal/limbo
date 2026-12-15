# Component modernization

## Android build migration

AGP 8.13.2, Gradle 8.13, JDK 17, compile/target API 36, min API 28 and NDK r28c are selected across all five Gradle modules. Existing host ABIs, guest architectures, application IDs and app version are preserved. AndroidX dependencies are updated and JCenter is replaced by Maven Central. Legacy AndroidX support modules remain at their last published versions. The existing wrapper scripts/JAR are retained pending regeneration using Gradle 8.13.

## Native upgrade targets — not yet buildable

See `native-modernization.properties`. The original QEMU 5.1.0 / 2.9.1 patches, SDL2 2.0.8 glue and GLib 2.56.1 Autotools build are version-specific. Do not substitute modern tarballs into the original build and label the result as upgraded. Port GLib and Pixman to Meson, update SDL Java/JNI glue together, port QEMU JNI and configure/build patches to the Meson/Ninja build, update NDK toolchain paths and remove obsolete GCC assumptions. Then rebuild all native libraries with 16 KiB page compatibility and validate each guest/host combination. Until then the legacy native Makefile defaults remain unchanged and the modern targets are not runtime versions.

## Remaining validation

- Run Gradle configuration, Java compilation and lint on JDK 17.
- Migrate scoped storage and foreground services before declaring target API 36 runtime compatibility.
- Regenerate the Gradle wrapper and verify its distribution checksum.
- Build and boot each guest; verify JNI loading, SDL lifecycle, storage, audio, networking, 4/16 KiB page sizes and VM configuration migration.

No build or device validation is claimed by this change.
