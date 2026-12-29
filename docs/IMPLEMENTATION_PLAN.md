# FRMLN — Engineering & Signing Implementation Plan

**Repository:** `frmln/` (`com.frmln.camera`, `minSdk = 28`, `targetSdk = 35`, `arm64-v8a`)
**Core Stack:** Kotlin 2.1 + Jetpack Compose, Camera2 (`RAW_SENSOR` + `DngCreator`), Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06`), C2PA (`com.github.contentauth:c2pa-android:0.1.2`)

---

## Project Context — What We Are Building

FRMLN is a native Android manual still camera that captures unprocessed 16-bit Bayer RAW (`.dng`) files and develops hardware-consistent, film-graded companion `.jpg` images on-device. Every sensor difference (bit depth, black pedestal, lens vignetting, Bayer layout, OEM color filter primaries, and noise floor) is normalized into device-independent linear **ProPhoto RGB** inside our banded WebGPU compute pipeline before creative grading runs. Controls live on a machined modular Jetpack Compose HUD featuring a 6-step frameline crop ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`), live preview looks, synthesized mechanical audio/haptics, and end-to-end cryptographic signing for both the app binary and exported photos.

---

## Threading & Concurrency Architecture

| Thread / Dispatcher | Ownership | Rules |
|---|---|---|
| **Main Thread** | Jetpack Compose HUD, `MainActivity.onKeyDown` | Zero blocking I/O, zero bitmap decoding, zero Camera2/WebGPU calls |
| **Camera `HandlerThread`** | `CameraDevice`, `CameraCaptureSession`, `ImageReader` | Single-threaded Camera2 callbacks; copy/handoff `RAW_SENSOR` plane and call `image.close()` immediately |
| **Dedicated WebGPU Dispatcher** | `WebGpuRuntime`, `BandedDevelopEngine`, `GpuSelfTest` | Single-threaded `Executors.newSingleThreadExecutor().asCoroutineDispatcher()` (required by `androidx.webgpu:1.0.0-alpha06`) |
| **`Dispatchers.IO`** | `DngWriter`, `JpegExifWriter`, `MediaStore`, `ProvenanceSigner` | Streams `.dng` via `writeInputStream`, writes EXIF/JPEG, signs C2PA manifests asynchronously |

---

## Milestone 0 — Repo Baseline, Brand Assets & Release Signing

**Goal:** Bootable, branded Compose skeleton with release APK signing wired and all static-analysis gates green.

- [ ] Generate Gradle wrapper (`gradle wrapper --gradle-version 8.11.1`) or complete initial Android Studio sync.
- [ ] Configure `app/src/main/AndroidManifest.xml`:
  - Permissions: `CAMERA`, `VIBRATE`, optional `ACCESS_COARSE_LOCATION` (user opt-in only)
  - `MainActivity` intent filters: `LAUNCHER`, `android.intent.category.APP_CAMERA`, `android.media.action.STILL_IMAGE_CAMERA`
  - `androidx.core.content.FileProvider` (`res/xml/file_paths.xml`) for untouched `.dng`/`.jpg` sharing
- [ ] Verify adaptive launcher icon resources (`ic_launcher_foreground.xml`, `ic_launcher.xml`, `launcher_colors.xml`) and add `ic_launcher_monochrome.xml` matching the 3-primitive Diagonal Frameline + `#FF5A1F` Capture Dot emblem.
- [ ] Bundle `IBM Plex Mono` and `Inter` `.ttf` files in `app/src/main/res/font/` and implement `ui/theme/FrmlnTokens.kt`, `FrmlnTypography.kt`, and `FrmlnTheme.kt`.
- [ ] Implement `MainActivity.kt` with edge-to-edge fullscreen `WindowInsets`, runtime `CAMERA` permission gate, and `onKeyDown` volume-key shutter hook.
- [ ] Generate `../_keys/frmln-release.jks` outside the repo, copy `keystore.properties.example` -> `keystore.properties` (gitignored), and verify `app/build.gradle.kts` signs release builds while debug builds require zero secrets.
- [ ] **Verification Gate:** `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug` passes with 0 errors.

---

## Phase 1 — Camera2 RAW Capture, 6-Step Normalization & Banded WebGPU MVP

**Goal:** Press shutter -> stream a valid `.dng` + develop a normalized, frameline-cropped companion `.jpg` via original WGSL compute shaders without dropping viewfinder frames.

### 1A. Camera2 Subsystem (`com.frmln.camera.camera`)
- [ ] `CameraCapabilityProbe.kt`: Enumerate rear physical/logical cameras; query `REQUEST_AVAILABLE_CAPABILITIES_RAW`, `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT`, `SENSOR_BLACK_LEVEL_PATTERN`, `SENSOR_INFO_WHITE_LEVEL`, `SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_SENSITIVITY_RANGE`, `LENS_INFO_MINIMUM_FOCUS_DISTANCE`, `LENS_INFO_AVAILABLE_APERTURES`, and `STATISTICS_LENS_SHADING_MAP` support.
- [ ] `CameraSessionController.kt`: Manage `CameraDevice` and `CameraCaptureSession` with decoupled `Preview` surface and `ImageReader.newInstance(w, h, ImageFormat.RAW_SENSOR, 2)`.
  - Explicitly set `CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE = STATISTICS_LENS_SHADING_MAP_MODE_ON`.
  - Implement precapture AE/AF lock sequence with 1.5s timeout fallback before firing `TEMPLATE_STILL_CAPTURE`.
  - Expose `setMode(P/S/M)`, `setExposureCompensation`, `setShutterSpeed`, `setIso`, `setFocusDistance`, `setAperture`, and `setFocusAndMeteringPoint(x, y)`.
  - Enforce single-flight capture lock; assert 1-plane `RAW_SENSOR` layout; copy/stream bytes and call `image.close()` immediately.
- [ ] `RawMetadataExtractor.kt`: Pack `RawCaptureMetadata` (`blackLevel[4]`, `whiteLevel`, `preCorrectionRect`, `cfaPattern[4]`, 4-channel `rawGainMap`, `cameraWhite`, `noiseProfile`, `sensorOrientation`, `colorTransform1/2`, `calibrationTransform1/2`).
- [ ] `DngWriter.kt`: Stream `.dng` via `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)`, optional `setLocation(...)`, and active frameline crop tags into `MediaStore` (`Pictures/FRMLN/FRMLN_yyMMdd_HHmmss.dng`).

### 1B. Color Science Subsystem (`com.frmln.camera.color`)
- [ ] `ColorMatrixSolver.kt`: Implement dual-illuminant CCT inversion from `SENSOR_NEUTRAL_COLOR_POINT`, matrix interpolation, Bradford adaptation, and `cameraToProPhoto` (3x3) derivation.
- [ ] `FramelineRatio.kt`: Enum for the 6-step ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`) with even-pixel center-crop math.
- [ ] Unit tests: `ColorMatrixSolverTest.kt` (white-point invariance $\pm 10^{-4}$ across 2856K–6500K) and `FramelineRatioTest.kt` (even-pixel alignment & aspect accuracy).

### 1C. Single-Threaded Banded WebGPU Engine (`com.frmln.camera.gpu` + `assets/shaders/`)
- [ ] `WebGpuRuntime.kt`: Initialize `androidx.webgpu:1.0.0-alpha06` (`createWebGpu`) on a single dedicated `CoroutineDispatcher`. Use nested `.Builder` descriptors and wrap pipeline compilation and dispatches in `device.pushErrorScope()` / `device.popErrorScope()`. Register `ComponentCallbacks2` (`onTrimMemory` / `onLowMemory`) to release transient GPU staging resources.
- [ ] `BandedDevelopEngine.kt`: Process 16-bit Bayer buffers in horizontal strips (`bandRows = 64` + 2-row overlap halo) keeping peak GPU memory $< 64\ \text{MB}$ even on 50 MP sensors.
- [ ] `assets/shaders/develop.wgsl`:
  1. Unpack 16-bit Bayer pixel, subtract `blackLevel[c]`, divide by `(whiteLevel - blackLevel[c])`.
  2. Bilinearly apply 4-channel `rawGainMap` per CFA channel.
  3. 5x5 Malvar-He-Cutler edge-aware demosaic respecting runtime CFA layout.
  4. Apply `cameraWhite` and `cameraToProPhoto` 3x3 -> linear `rgba16float` strip.
- [ ] `assets/shaders/grade.wgsl`:
  1. Exposure push (`2^ev`) + percentile-anchored filmic S-curve roll-off.
  2. Linear ProPhoto RGB -> linear sRGB -> sRGB transfer -> `rgba8unorm` strip.
  3. Atomic 256-bin luminance histogram accumulation.
- [ ] `JpegExifWriter.kt`: Read back graded strips via `BufferUsage.MapRead` + `mapAsync`, crop to active `FramelineRatio`, encode JPEG, and write unsigned rational EXIF tags with a strict **64 KB APP1 segment overflow guard**.
- [ ] `GpuSelfTest.kt`: Synthesize a deterministic 16-bit RGGB test pattern in Kotlin at startup, run `develop.wgsl` + `grade.wgsl`, and verify pixel checksums within tolerance ($< 250\ \text{ms}$).

### 1D. Machined Modular Compose HUD (`com.frmln.camera.ui`)
*Follow `docs/UI_SPEC.md` tokens, layout, and mode state machine.*
- [ ] `ViewfinderScreen.kt`, `FramelineOverlay.kt`, `TelemetryBar.kt`, `FocusReticleOverlay.kt`.
- [ ] `ModuleCard.kt`, `VernierScrubTile.kt` (`18dp`/detent, inline tick ruler, double-tap reset), `RatioLadderPill.kt`, `ShutterButton.kt`, `ControlDeck.kt`.
- [ ] **Phase 1 Verification Gate:**
  - `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest` passes with 0 errors.
  - Physical device test: `.dng` opens cleanly in Darktable/Lightroom; companion `.jpg` matches all 6 frameline crops; `GpuSelfTest` passes $< 250\ \text{ms}$; 5-shot burst completes with 0 stalls or OOMs.

---

## Phase 2 — Spatial Restoration, Live Preview Look & Tactile Audio

**Goal:** Desktop-grade local contrast and high-ISO chroma cleanup, real-time look previews in the viewfinder, and distinct mechanical feedback.

### 2A. Spatial Compute Kernels (`assets/shaders/spatial.wgsl`)
- [ ] Separable horizontal/vertical box-blur compute passes (`[256, 1, 1]` / `[64, 1, 1]`).
- [ ] Edge-preserving **Guided Image Filter** on log-luminance for halo-free Highlights/Shadows recovery and Clarity.
- [ ] Multi-scale **Chroma-Only Denoise** scaled dynamically by `SENSOR_NOISE_PROFILE` (`[shot, read]`), suppressing color blotches while preserving natural luminance grain.

### 2B. Original Looks, Live Preview Look & Histogram
- [ ] Author 3 original declarative looks + 3D LUTs (`NEUT`, `CHRM`, `MONO`) in `assets/luts/` with trilinear LUT sampling in `grade.wgsl`.
- [ ] `PreviewLookRenderer.kt`: Render live 60 fps viewfinder frames with the active look (`NEUT`, `CHRM`, `MONO`) directly on the GPU.
- [ ] Wire live 256-bin histogram data into `TelemetryBar.kt`.

### 2C. Synthesized Mechanical Audio, Haptics & Film-Roll Gallery
- [ ] Synthesize original 48 kHz mono 16-bit `.wav` assets (`frmln_shutter.wav`, `frmln_module_click.wav`, `frmln_dial_tick.wav`, 6 pitch-stepped `frmln_ratio_*.wav` cues, `frmln_discard.wav`) and wire `MechanicalAudioEngine.kt` (`SoundPool`) + `HapticFeedbackController.kt`.
- [ ] `FilmRollScreen.kt` + `PhotoDetailSheet.kt`: `MediaStore`-backed gallery, SHA-256 thumbnail cache (`thumbv3_`), EXIF strip, C2PA badge, and untouched `FileProvider` share.
- [ ] **Phase 2 Verification Gate:** Visual A/B check (zero strip seams, clean high-ISO chroma, accurate live preview match); audio/haptic latency $< 20\ \text{ms}$.

---

## Phase 3 — Dual Signing Completion (C2PA Photos) & Multi-Device Hardening

**Goal:** Cryptographically sign exported captures under FRMLN's identity and harden against fragmented Android OEM Camera2 stacks.

### 3A. C2PA Photo Provenance (`com.frmln.camera.provenance`)
- [ ] `ProvenanceSigner.kt`: Interface wrapping `c2pa-android` (`org.contentauth.c2pa.Builder`, `Signer`, `FileStream`, `StrongBoxSigner`, `KeyStoreSigner`, `SigningAlgorithm.ES256`).
- [ ] Embed `c2pa.created` capture assertions (`claim_generator = "FRMLN/${BuildConfig.VERSION_NAME}"`, camera make/model, capture UTC timestamp) into exported JPEGs and DNGs on a background worker.
- [ ] **Tier 1 (Local Device Signing):** On-device StrongBox / Keystore EC P-256 key + local X.509 certificate chain (`StrongBox Local` / `KeyStore Local`).
- [ ] **Tier 2 (Attested CA-Backed Signing):** `AttestationCertificateClient.kt` generating a CSR + **Android Key Attestation** chain verified by an FRMLN attestation backend (validating our release APK signing certificate digest) to issue short-lived leaf certificates chained to a C2PA Trust List CA (`C2PA Verified`).

### 3B. Multi-Device Hardening & Release Automation
- [ ] Validate OEM quirk matrix across Pixel, Samsung, Nothing, and OnePlus/Xiaomi devices (missing `RAW_SENSOR`, missing lens-shading maps, quantized shutter speeds, fixed vs. variable aperture).
- [ ] Verify R8 release builds (`./gradlew assembleRelease bundleRelease`) with ProGuard keep rules for `androidx.webgpu.**`, `org.contentauth.c2pa.**`, and `com.sun.jna.**`.
- [ ] Configure GitHub Actions CI running `ktlintCheck`, `detekt`, `lintDebug`, and `testDebugUnitTest` on every push and PR.

---

## Dual Signing Reference Summary

| Layer | Artifact | Key / Authority | Storage & CI | Verification Outcome |
|---|---|---|---|---|
| **App Binary (Direct)** | `frmln-release.apk` | PKCS12 RSA-4096 (`../_keys/frmln-release.jks`) | Local gitignored `keystore.properties` or CI secrets (`FRMLN_KEYSTORE_*`) | APK v2/v3 verified ownership & seamless updates for `com.frmln.camera` |
| **App Binary (Play Store)** | `frmln-release.aab` | Same keystore as **Upload Key** | Play App Signing manages distribution key | Play verifies upload key on every release |
| **Photos (Tier 1 — Local)** | `.jpg` and `.dng` | On-device ES256 StrongBox / Keystore key + local cert | Hardware Keystore / StrongBox | Tamper-evident C2PA chain; labeled `StrongBox Local` / `KeyStore Local` |
| **Photos (Tier 2 — Public CA)** | `.jpg` and `.dng` | StrongBox ES256 key + Key Attestation CSR -> C2PA Trust List CA | Short-lived leaf cert from FRMLN attestation backend | Publicly trusted green check (`C2PA Verified`) in external verifiers |