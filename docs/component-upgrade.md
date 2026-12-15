# Latest stable component upgrade

Version-first update, 2026-12-15. No new user-facing features or UI/architecture changes.

| Component | Version |
| --- | --- |
| Android Gradle Plugin | 9.5.3 |
| Gradle | 9.9.4 |
| JDK (CI runtime) | 25 LTS |
| Java source / bytecode | 17 |
| Compile and target SDK | 36 |
| Minimum SDK | 28 |
| Android SDK Build Tools | 36.0.0 |
| NDK | r30 (30.0.16248370) |
| AppCompat | 1.8.0 |
| Material Components (Views) | 1.14.0 |
| ConstraintLayout | 2.2.2 |
| RecyclerView | 1.4.0 |
| Preference | 1.2.1 |
| Lifecycle | 2.11.1 |
| AndroidX Multidex | 2.0.1 |
| AndroidX legacy support | 1.0.0 |
| QEMU | 11.1.4 |
| SDL2 | 2.32.10 |
| GLib | 2.90.2 |
| libffi | 3.8.1 |
| Pixman | 0.46.4 |
| PCRE2 | 10.50 |

The SDL2 version is the latest verified release of the original SDL2 library; SDL3 is a different API and is not substituted. Existing app IDs, Java bytecode level, host and guest architectures and app release version are retained. JDK 25 is the newer LTS runtime; AGP documents JDK 17 as its minimum. The Gradle/AGP combination still requires CI validation.

Run `bash scripts/fetch-native-sources.sh` to retrieve and unpack the selected upstream releases. The existing isolated native-dependency cross-build also uses the new pins. The native Makefile now selects QEMU 11.1.4 and NDK r30 by default, but the old QEMU configuration explicitly rejects unsupported versions; it must not fall back silently to QEMU 5.1.0. No new native binaries are packaged. Previous experimental port work is preserved in Git history and removed from the active version-first diff. Original upstream Limbo patches are retained unmodified.

This change is deliberately version-first, not a completed port. Native compilation, integration, Android API 36 compatibility, source checksums, final wrapper validation and device validation remain pending. Do not release an APK as upgraded until all checks pass.

Sources: https://www.qemu.org/download/ ; https://www.libsdl.org/release/ ; https://download.gnome.org/sources/glib/2.90/ ; https://github.com/libffi/libffi/releases ; https://www.cairographics.org/releases/ ; https://github.com/PCRE2Project/pcre2/releases ; https://developer.android.com/ndk/downloads ; https://developer.android.com/build/releases/agp-9-5-0-release-notes ; https://docs.gradle.org/current/release-notes.html ; https://developer.android.com/jetpack/androidx/versions ; https://github.com/material-components/material-components-android/releases.

API 37 is a preview SDK and `platforms;android-37` was unavailable in the stable CI repository. Use stable API 36 and build tools 36.0.0 for now; retain the other upgraded pins. The Gradle 9.9.4 wrapper files are committed from the upstream release tag; CI checks the upstream wrapper SHA-256 before Java compilation.

## Build checks

Run #8 verified the downloaded upstream source archives and cross-linked the modern libffi, PCRE2, GLib and Pixman dependencies for ARM64, x86 and x86_64. ARMv7 failed on the missing legacy CPU-features header in Pixman; its build now disables ARMv7 SIMD/NEON fast paths, matching the original Limbo Makefile settings. Re-run verification is required. The new native-engine job attempts an independent SDL2/QEMU ARM64 cross-build using the pinned dependencies and current NDK. It does not install any binary into jniLibs or claim JNI compatibility; existing Limbo-specific engine behavior still requires integration and device tests. The standalone check disables KVM only for its build probe, not in the application configuration.

Run #9 passed Java compilation for all five modules with API 36, AGP 9.5.3, Gradle 9.9.4 and JDK 25. Both native build scripts now enforce at least 16 KiB ELF LOAD alignment; that checks ELF binaries only, not final APK ZIP alignment or device runtime compatibility.
