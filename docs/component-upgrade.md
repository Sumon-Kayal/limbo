# Latest stable component upgrade

Version-first update, 2026-12-15. Preserves the original UI and guest families while adapting Android storage selection, system insets, native integration and host ABI support.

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

The SDL2 version is the latest verified release of the original SDL2 library; SDL3 is a different API and is not substituted. Existing app IDs, Java bytecode level, guest architectures and app release version are retained. APK host support is restricted to arm64-v8a. JDK 25 is the newer LTS runtime; AGP documents JDK 17 as its minimum. The Gradle/AGP combination still requires CI validation.

Run `bash scripts/fetch-native-sources.sh` to retrieve and unpack the selected upstream releases. The existing isolated native-dependency cross-build also uses the new pins. The modern build pins remain QEMU 11.1.4 and NDK r30. The legacy Makefile retains its supported QEMU 5.1.0 and NDK r23b settings; `make -C limbo-android-lib/src/main/jni modern-check` is the independent modern source build, while `make -C limbo-android-lib/src/main/jni limbo` explicitly warns that it uses legacy components. Neither is claimed to produce a modern integrated APK. No new native binaries are packaged. Previous experimental port work is preserved in Git history and removed from the active version-first diff. Original upstream Limbo patches are retained unmodified.

This change is deliberately version-first, not a completed port. Native compilation, integration, Android API 36 compatibility, source checksums, final wrapper validation and device validation remain pending. Do not release an APK as upgraded until all checks pass.

Sources: https://www.qemu.org/download/ ; https://www.libsdl.org/release/ ; https://download.gnome.org/sources/glib/2.90/ ; https://github.com/libffi/libffi/releases ; https://www.cairographics.org/releases/ ; https://github.com/PCRE2Project/pcre2/releases ; https://developer.android.com/ndk/downloads ; https://developer.android.com/build/releases/agp-9-5-0-release-notes ; https://docs.gradle.org/current/release-notes.html ; https://developer.android.com/jetpack/androidx/versions ; https://github.com/material-components/material-components-android/releases.

API 37 is a preview SDK and `platforms;android-37` was unavailable in the stable CI repository. Use stable API 36 and build tools 36.0.0 for now; retain the other upgraded pins. The Gradle 9.9.4 wrapper files are committed from the upstream release tag; Every Gradle CI job checks the committed Gradle 9.9.4 wrapper JAR against the pinned publisher SHA-256 in `gradle/wrapper/gradle-wrapper.jar.sha256` before running Gradle. Source: https://gradle.org/release-checksums/.

## Build checks

Run #8 verified the downloaded upstream source archives and cross-linked the modern libffi, PCRE2, GLib and Pixman dependencies for ARM64, x86 and x86_64. ARMv7 failed on the missing legacy CPU-features header in Pixman; its build now disables ARMv7 SIMD/NEON fast paths, matching the original Limbo Makefile settings. Re-run verification is required. The new native-engine job attempts an independent SDL2/QEMU ARM64 cross-build using the pinned dependencies and current NDK. It does not install any binary into jniLibs or claim JNI compatibility; existing Limbo-specific engine behavior still requires integration and device tests. The standalone check disables KVM only for its build probe, not in the application configuration.

Run #9 passed Java compilation for all five modules with API 36, AGP 9.5.3, Gradle 9.9.4 and JDK 25. Both native build scripts now enforce at least 16 KiB ELF LOAD alignment; that checks ELF binaries only, not final APK ZIP alignment or device runtime compatibility.

## CI workflows

- **Test CI** (`test-ci.yml`): every branch push, pull request and manual dispatch. Consolidates Java compilation, Gradle wrapper validation, upstream downloads, all four host dependency builds, and an independent ARM64 engine build.
- **CodeQL** (`codeql.yml`): all branch pushes, pull requests, manual dispatch and completion of manually triggered Test CI/debug release runs (same-repository only). Automatic push/PR test runs already have a matching scan. Analyzes Java, C/C++ and Actions using no-build mode; generated code or build-dependent findings may be missed.
- **Test Debug Signed Release** (`test-debug-signed-release.yml`): manual only. Choose the branch with GitHub's built-in workflow branch selector and choose guest family (or all); the host ABI is fixed to arm64-v8a. Uses Android's generated debug signing key, not production credentials. Builds one ARM64 APK per selected guest family, checks the signature, ZIP alignment and expected native files, then uploads a tar.gz containing APK and SHA-256 checksum (three days retention). The release job fails if native integration is incomplete; it does not publish an empty Java-only emulator. No public GitHub release or tag is created.

GitHub manual dispatch and workflow-run triggers require the workflow to exist on the default branch. Native library integration is still incomplete, so debug artifact creation is not yet verified. No runtime features are introduced.

### Node.js policy

Install Node.js only in jobs that actually execute Node.js, npm or other Node-based project tooling. When required, use `actions/setup-node@v7` with `node-version: 'lts/*'` and `check-latest: true`. The current Java/native/Python workflows do not need a separate Node installation. JavaScript actions use their upstream-declared internal runner runtime, independent of setup-node.

### CI regression fixes

Test CI #8 failed resolving AGP from Maven Central (HTTP 429), rather than a Java compiler diagnostic. The root buildscript now exclusively resolves `com.android.tools` and its subgroups from Google Maven. The independent QEMU cross-build failed because Bionic lacks `shm_open` and the separate `librt` library. The pinned Android-only compatibility patch keeps the normal POSIX code on other systems, supplies an empty dependency for Android's unnecessary librt link, and allocates anonymous shared-memory file descriptors using QEMU's existing memfd helper. Unsupported kernels report allocation errors instead of pretending shared memory exists. The patch applies only to the independent cross-build; successful native compilation and JNI integration still require validation.

### Review fixes

SAF save consumers now handle null results; inaccessible legacy disk paths prompt reselection using the existing picker rather than silently changing the saved paths. SDL handles AndroidX Back callbacks, and the launcher applies system-bar/cutout insets on API 35+. On Android 11+, shared-folder selection is restricted to an app-specific external shared directory, because the native backend requires real paths and cannot enumerate SAF trees; arbitrary shared directories remain unsupported under scoped storage. No broad all-files permission was added. The APK verifier requires both guest engines, source extraction is atomic on failure, SDL's CPU-features rewrite starts from the pinned archive, and legacy JNI accepts an explicit CPU-features directory. The separate modern build path does not resolve full JNI integration. Device and CI validation remain required.

Test CI #12 confirmed Java and all four ABI dependency builds pass; SDL2 and QEMU configuration passed, and QEMU reached native compilation. The unrelated uftrace sample plugin failed on API 28 because timespec_get is unavailable at that API. The modern probe now builds only the requested qemu-system targets, rather than all upstream examples/tests. This does not disable application functionality. Revalidation is pending.

### Modern engine integration stage 1

The Android compile check now targets both the standalone emulator and a position-independent shared-library candidate with explicit run/stop ABI symbols. The loader recognizes the modern ABI and preserves legacy fallback. The statx direct-I/O alignment optimization is skipped on Android (QEMU's existing alignment probes remain); memfd failure tries the NDK SharedMemory API and validates a sized, seekable descriptor. No APK is published by this stage. JNI filesystem/SDL compatibility, safe QEMU process lifecycle and runtime validation remain open.

### SAF tree bridge stage

The new SafTreeBridge Java adapter and Android-only vvfat shim support persisted document trees, local paths, directory listing, metadata, seekable file descriptors, creation, file removal (generic SAF directory removal is rejected) and same-directory non-overwriting rename. Unsupported providers/operations fail rather than accessing arbitrary host paths. The picker is gated by the `LIMBO_SAF_TREE_ABI` asset (exact content `1`); this is emitted for modern debug APK inputs after native packaging and exported-symbol checks, not runtime validation. Cross-directory rename, atomic replacement, nonseekable providers, and full provider conformance remain unsupported or unverified. Existing app-specific shared folders remain available as fallback. No upgraded APK is claimed.

### Validation sequence

The shared engine ABI test confirms ET_DYN and run/stop/SAF exports. The native engine workflow remains a compilation test: it does not replace Limbo's original SDL, disk-file and compatibility library packaging. A verified build must include all real native libraries and firmware, resolve DT_NEEDED dependencies, preserve SDL input/audio and QMP operations, and pass on-device start/stop/restart and shared-folder round-trip tests. The SAF ABI marker identifies checked packaging inputs, not device validation. No stable release should be published until runtime tests pass.

### SAF move, replacement and test activation

Cross-directory moves use `DocumentsContract.moveDocument` when the provider advertises move support and the source and destination are in the same persisted tree. Moving and renaming in one request uses two provider operations; rollback is best effort and never deletes another document. Existing destination files are rejected with EEXIST. SAF does not guarantee atomic replacement; ordinary native filesystem paths retain POSIX rename semantics. The optional provider fixture runs instrumented tests on API 28 and 36, including moves, conflicting destinations, unsupported capabilities, rollback and revoked grants. The fixture is included only with `-PlimboSafProviderTests=true`. The debug release workflow generates `LIMBO_SAF_TREE_ABI` only after complete modern native input staging and ABI export checks, then verifies it in the APK. It remains blocked until the real native compatibility libraries and guest engines are staged; these tests do not prove arbitrary cloud-provider or guest runtime compatibility.

### Modern native test packaging

The SDL entry-point patch keeps `main()` for the standalone probe. SDL Java bindings now implement the 2.32 registration signatures; existing private input JNI is built inside SDL2, AAudio uses SDL's native driver, and the engine includes the preserved Limbo display hooks and seekable SAF disk descriptor bridge. The manual debug workflow builds both guest engines for the chosen family and host, builds the actual VMExecutor JNI loader, stages upstream firmware and keymaps, checks exported JNI symbols, ELF alignment, and DT_NEEDED closure, then passes generated assets/libraries to Gradle. GLib, Pixman, libffi, PCRE2 and slirp are statically linked, not fake separate APK libraries. The SAF marker is emitted only after native staging checks. Runtime behavior, all host/guest combinations, KVM and repeat VM lifecycles remain unverified; the independent build still explicitly disables KVM pending a separate compatibility check. The six release archives are checked against a committed SHA-256/SHA-512 lock before extraction. QEMU Meson wrap downloads and additional transitive inputs need separate supply-chain review.

### Review corrections

Modern QEMU requires a 64-bit host. By project policy, APK packaging supports arm64-v8a only; x86_64, x86 and armeabi-v7a host APKs are no longer offered. All four native dependency ABI checks remain. SAF rmdir is rejected for providers without a guaranteed nonrecursive API, even if currently empty; ordinary paths still use POSIX rmdir. Java disk validation uses read-only access for boot inputs and lets Android enforce effective document/tree permissions. Build paths include QEMU/SDL/API versions and locks prevent concurrent mutation. The SHA lock uses publisher or independent package/archive metadata, not a hash obtained from the same download at build time. Source references are in native-source-checksums.txt.

### ARM64-only APK policy

All four Android application modules filter native libraries to `arm64-v8a`, including direct Gradle builds. The manual debug release has only a guest-family selector; `all` produces four ARM64 APKs (x86, ARM, PowerPC and SPARC guest families). Native staging and APK verification reject other host ABIs. This restriction does not remove guest architectures, the x86_64 Android emulator used by Java-only provider tests, or the four native dependency cross-compilation checks. The legacy native build documentation describes historical capabilities, not supported APK outputs.

### Follow-up compatibility corrections

The Makefile passes the shell-expanded NDK path, read-only ISO validation is preserved, and SDL capture/playback use the matching device lists. The engine holds the dependency lock while consuming its prefix. QEMU's common boot loader opens kernel and initrd files through `qemu_open_old`, allowing the modern SAF bridge to provide a seekable descriptor instead of treating an encoded URI as a POSIX path. Actual boot behavior still requires runtime validation, including architecture-specific boot readers.

### Full PR review follow-up

The modern package marker enables the existing shared-folder control only in bridge-capable APKs. Direct x86 kernel and initrd readers use seekable SAF descriptors; local paths retain normal behavior. Failed vvfat host commits return guest I/O errors and quarantine that virtual drive for the remainder of its session rather than aborting QEMU or retrying partially applied changes. Generic SAF directory renames and nonrecursive directory removal remain unsupported; provider operations already committed before an error cannot be rolled back transactionally. Native directory enumeration preserves provider errno. Repeated SDL audio device registration is reconciled against Android's current snapshot and deduplicated by native handle. The display refresh request is consumed atomically, synthetic Shift does not release an already-held modifier, and ashmem initializes its backing mapping before seekability validation. Native cache identity includes pins, ABI, API and selected NDK metadata; staging is validated before publishing. These are compatibility fixes, not a redesign. CI and on-device guest boot, audio, shared-folder failure and lifecycle tests are still required.
