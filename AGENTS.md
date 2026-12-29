# FRMLN — Repository Agent Instructions

## Project Context
**FRMLN (`com.frmln.camera`)** is a native Android manual still camera built in **Kotlin + Jetpack Compose**, **Camera2 (`ImageFormat.RAW_SENSOR` + `DngCreator`)**, **Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06` / Dawn Vulkan)**, and **C2PA Content Credentials (`c2pa-android:0.1.2`)**.

The goal is to bypass OEM ISP over-sharpening and HDR flattening by capturing unprocessed 16-bit Bayer RAW (`.dng`) files and developing consistent, film-graded companion `.jpg` images on-device through a banded WebGPU compute pipeline, controlled via a machined modular single-screen HUD.

## Authoritative Documentation
Read these before modifying architecture, dependencies, shaders, UI, or signing:
- `docs/SRS.md` — Complete requirements, 6-step RAW normalization math, error handling, and signing security model.
- `docs/IMPLEMENTATION_PLAN.md` — Threading model, package-level tasks, verification gates, and dual signing architecture.
- `docs/UI_SPEC.md` — Machined modular HUD, design tokens, mode state machine, compact 3-primitive logo, 6-step ratio math, vernier physics, and synthesized mechanical audio.

## Git & GitHub Account Policy (Mandatory)
This machine switches between multiple GitHub accounts. **Every commit, push, PR, and `gh` command for this repository MUST use the personal account `Omprakash-p06` over HTTPS:**
- Before any `git commit`, verify repo-local identity (`git config --local user.name` == `Omprakash-p06` and repo-local `user.email` is set — never rely on global work identity).
- Before any `git push` or `gh` CLI call, verify `gh auth status` shows `Omprakash-p06` as the active `github.com` account (protocol: `https`). If another account is active, run `gh auth switch --hostname github.com --user Omprakash-p06` first.
- Never print, log, or commit GitHub tokens (`gho_*`), keystores, or passwords.

## Technical Invariants

### 1. Cross-Device 6-Step RAW Normalization
All creative grading (`grade.wgsl`, 3D LUTs) must operate strictly on device-independent linear **ProPhoto RGB** produced by:
1. Per-channel `blackLevel` (`SENSOR_BLACK_LEVEL_PATTERN`) subtraction and `(whiteLevel - blackLevel)` normalization on 1-plane 16-bit `RAW_SENSOR` buffers aligned to `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`.
2. Per-CFA-channel bilinear application of `STATISTICS_LENS_SHADING_MAP` (`STATISTICS_LENS_SHADING_MAP_MODE_ON`).
3. Deterministic 5x5 edge-aware Bayer demosaic (Malvar-He-Cutler) respecting runtime CFA layout (`RGGB`/`GRBG`/`GBRG`/`BGGR`).
4. White-balance neutralization (`SENSOR_NEUTRAL_COLOR_POINT` / `COLOR_CORRECTION_GAINS`).
5. CCT-interpolated `SENSOR_COLOR_TRANSFORM1/2` + `SENSOR_CALIBRATION_TRANSFORM1/2` -> CIE XYZ (D50) -> linear **ProPhoto RGB**.
6. `SENSOR_NOISE_PROFILE`-scaled chroma denoise and frame-percentile-anchored tone roll-off.

### 2. Camera2, EXIF & Memory Safety
- Handle full precapture AE/AF lock sequencing with timeout fallback before firing `RAW_SENSOR` capture requests.
- Stream `.dng` files using `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)` and active frameline crop tags.
- Guard JPEG EXIF / APP1 segment serialization against the 64 KB APP1 segment limit and preserve exact unsigned rational EXIF tags without stripping provenance segments.
- Always call `image.close()` immediately after copying/handing off the `RAW_SENSOR` plane to prevent `ImageReader` session stalls.
- Support `setFocusAndMeteringPoint`, live preview looks (`NEUT`, `CHRM`, `MONO`), and `setAperture` when `LENS_INFO_AVAILABLE_APERTURES` exposes multiple stops.

### 3. Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06`)
- Pin all `GPUDevice` and `GPUQueue` calls to a single dedicated `CoroutineDispatcher` (`createWebGpu`).
- Use nested `.Builder` descriptor classes and wrap shader compilation/dispatch in `pushErrorScope()` / `popErrorScope()`.
- Process high-MP frames in horizontal strips (`bandRows = 64` + 2-row halo) and release transient GPU buffers on `ComponentCallbacks2` (`onTrimMemory` / `onLowMemory`).
- Run a deterministic synthetic Bayer `GpuSelfTest` on startup before enabling GPU development.

### 4. UI, Branding & Audio (`docs/UI_SPEC.md`)
- Machined modular deck: `#0D0E11` chassis, `#181A1F` `8dp`-rounded cards, `5dp` recessed gutters, `1dp` `#262930` bevel, `#FF5A1F` International Orange active accent, `#F2F2F0` Bone White readouts, `IBM Plex Mono` tabular numerals (`tnum`), `Inter` micro-labels.
- Horizontal vernier scrubbing inside modular tiles (`EV`, `SS`, `ISO`, `FOCUS`), concentric dual-ring shutter, illuminated corner framelines across the 6-step ratio ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`).
- Compact 3-primitive logo (top-left `┌` + bottom-right `┘` bone-white brackets framing a centered solid `#FF5A1F` dot; full poster in `assets/logo/frmln-poster.svg`).
- Original synthesized mechanical `.wav` sound effects via `SoundPool` for shutter, module clicks, vernier ticks, and all 6 frameline ratio transitions.

### 5. Dual Signing Rules
- **APK/AAB Signing:** `app/build.gradle.kts` reads gitignored `keystore.properties` or `FRMLN_KEYSTORE_*` env vars pointing to `../_keys/frmln-release.jks`. Never commit keystores, certificates, or passwords; keep debug builds compiling without release credentials.
- **C2PA Photo Signing:** Use `c2pa-android` (`Builder`, `Signer`, `StrongBoxSigner`, `KeyStoreSigner`, ES256) with claim generator `FRMLN/<versionName>`. Surface honest UI badges (`StrongBox Local`, `KeyStore Local`, `C2PA Verified`, `Unsigned`).

### 6. Quality Gates
Every milestone and PR must pass:
```bash
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest
```