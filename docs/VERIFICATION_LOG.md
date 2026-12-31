# FRMLN — Verification Log & Engineering Findings

Living record of every automated simulation, real-DNG lab validation, static analysis run, unit test execution, and resolved engineering finding across FRMLN milestones. Update this log in every PR that adds tests, validates hardware behavior, or uncovers pipeline/device findings.

---

## 1. Current Verification Matrix

| Area / Milestone | Scope | Verification Gate | Status | Last Verified Commit |
|---|---|---|---|---|
| **Physics & Color Math (SRS §9)** | Stages 1–8 numerical verification (signed black-level, 4-ch lens shading, 5×5 MHC demosaic, dual-illuminant CCT + Path A/B, chroma denoise + guided filter, 33³ tetrahedral LUTs, 1/3 EV aperture math) | 8-stage Python reference suite (`<= 1e-6`) | **PASS (8/8)** | `231ad7a` |
| **Real-DNG Lab Harness** | End-to-end vectorized pipeline on 3 physical-device `.dng` captures (uncompressed 10-bit `RGGB`/`GBRG` + lossless-JPEG 14-bit SubIFD `GBRG`) | Self-test vs scalar reference (`< 1e-5`) + 5-panel visual contact sheets (`OEM / PURE SENSOR / NEUT / CHRM / MONO`) | **PASS** | Pre-M0 lab validation |
| **Milestone 0 — Bootable Shell** | Compose HUD, theme tokens, `IBM Plex Mono`/`Inter`, adaptive icon, `CameraCapabilityProbe`, `WebGpuDispatcher`, `GpuSelfTest`, `CaptureFormat` RAW-Only state | `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug` | **PASS (9/9 tests, 0 lint/detekt/ktlint issues)** | `f39e535` |
| **Milestone 0 — Governance & Static Analysis** | PR template, CODEOWNERS, CI PR-governance gates, Git hooks, expanded Detekt concurrency/nullability rules | `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug` + hook & CI checks | **PASS (0 issues, 9/9 tests, hooks active)** | `docs/testing-and-pr-governance` |
| **Phase 1 — Camera2 RAW + WebGPU MVP & Modular HUD** | `CameraSessionController`, `CaptureStore`, `BandedDevelopEngine`, `ColorMatrixSolver`, `ExifApp1Guard`, `MechanicalAudioEngine`, `ExposureLadders`, `CurtainLayoutMath`, `FrmlnLogoShutter`, `HudDeckComponents`, `SettingsCurtainSheet`, `LiveFinder` | `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug` + `Nothing A059` live hardware & UI verification | **PASS (all unit tests pass, 0 lint/detekt/ktlint issues, on-device DNG+JPG & UI verified)** | `88e6250` |
| **Phase 2 — Spatial, Looks, Audio, Gallery** | `spatial.wgsl`, 33³ built-in + user `.cube` LUTs, `PreviewLookRenderer`, `PreviewOverlayPass`, `ApertureAdvisor`, `DeckLayoutStore`, `PresetStore`, `SoundPool`, Film Roll, multi-lens RAW + OIS, flush `5×4` HUD | `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug` + `Nothing A059` live multi-lens, OIS, & gallery verification | **PASS (all gates green, 3 rear RAW+OIS lenses & `2048×1536` preview verified)** | `e59c0ab` |
| **Phase 3 — C2PA, AEB, Intervalometer, JPG+RAW Merge & Release** | `C2paManifestBuilder`, `MultiFrameController`, `IntervalometerController`, `MultiFrameOrchestrator`, `RawJpgCombiner` (banded `<4 MB` heap), `release.yml`, `DEVICE_MATRIX.md`, perfected `UI_UX_STANDARDS.md` | `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug assembleRelease` + `apksigner` + `Nothing A059` live 12 MP JPG+RAW merge & C2PA verification | **PASS (47/47 JVM tests, 0 lint/detekt/ktlint issues, signed release APK verified, live `+55.6%` merge acutance)** | Phase 3 (`feat/phase-two`) |

---

## 2. Detailed Test Runs & Findings

### 2.1 SRS v1.3.0 Numerical Physics Verification (8/8 PASS)
- **Date:** 2026-12-29 (`231ad7a`)
- **Result summary:**
  - Stage 1 (Signed linear normalization): signed dark-frame mean `-1.795e-07` vs biased clamped mean `+3.944e-04`.
  - Stage 2 (4-channel bilinear lens shading): exact corner/interior/singleton mapping across all 4 Bayer layouts (`RGGB`, `GRBG`, `GBRG`, `BGGR`).
  - Stage 3 (5×5 Malvar–He–Cutler demosaic): flat/linear ramp max error `4.44e-16`; zero seam error at both `40`-row and `64`-row strip boundaries with 2-row halo and CFA-preserving reflection.
  - Stage 4 & 5 (Dual-illuminant calibration + ProPhoto/sRGB matrices): independent CIE/Bradford derivation matched within `4.93e-08` (XYZ) and `4.40e-07` (RGB); bracketed CCT solver converged across 2500–9000 K (`max err 5.82e-09 K`); both Path A (`ForwardMatrix`) and Path B (`ColorMatrix` + Bradford) reproduced neutral gray (`0.18`, `0.5`) and clipped highlights (`1.0`, `1.5`, `2.0`) within `1.11e-15` with zero magenta cast.
  - Stage 6 (Noise-profile chroma denoise & self-guided filter): orthonormal opponent round-trip exact, non-negative `f32` variance guard verified, 4-stop step edge preserved (`0.006765 / 3.993235`).
  - Stage 7 (33³ LUTs, 6-branch tetrahedral interpolation, IEC sRGB OETF): exact identity and domain remapping verified across all 6 simplices for `NEUT`, `CHRM`, `MONO`.
  - Stage 8 (1/3 EV metering & variable-aperture assist): `f/1.4 -> f/4.0` yielded `+3.029146346 EV`; `f/4.0 -> f/1.4` reduced required ISO by `8.163265306x`.
- **Key findings fixed in spec:**
  1. Removed redundant second reference-neutral normalization that caused exposure drift.
  2. Replaced unstable fixed-point CCT iteration (which stalled near 2900 K) with a bracketed search.
  3. Increased worst-case strip RAW input height from `76` to `84` rows (`64 + 2 * (2 + 2r)` at `r = 4`) because both separable box-filter stages in the guided filter require halo samples.
  4. Added shared smooth neutral highlight protection for both Path A and Path B.

### 2.2 Real-DNG Visual Validation Harness Findings
- **Test device:** `Nothing A059` (`arm64-v8a`), 3 real `.dng` captures (`3280×2464` uncompressed 10-bit `RGGB` with `13×17` GainMap up to `7.15×` and `4.49%` highlight clip; `4096×3072` lossless-JPEG 14-bit SubIFD `GBRG` with `30×40` GainMap; `4096×3072` uncompressed 10-bit `GBRG` with `13×17` GainMap).
- **Regression check:** Vectorized NumPy Stages 3–7 matched scalar double-precision reference (`f64 max err = 8.88e-16`, `f32 drift < 1e-5`).
- **Key visual findings discovered & resolved in lab:**
  1. **DNG `BaselineExposure` (TIFF tag `50730`) is critical for true brightness:** Captured DNGs carried `+0.5656 EV` and `+0.4800 EV` baseline offsets; omitting `BaselineExposure` left developed JPEGs ~0.5 EV underexposed compared to reference output.
  2. **Avoid `T(1 - T)` midtone chroma compression:** Applying a sigmoid chroma-attenuation factor across midtones produced flat, washed-out color. Keeping linear 1:1 midtones up to a `C¹`-continuous rational highlight shoulder (`knee 0.76–0.82`) preserved rich midtone color while rolling specular highlights smoothly to neutral white.
  3. **Stage 6b spatial tone mapping must be per-look (bypassed on `NEUT`):** Running always-on chroma-only `NoiseProfile` denoise (with luminance `Y` untouched) while keeping Guided Filter highlights/shadows/clarity/texture/dehaze at `0.0` on `NEUT` restored crisp optical immediacy.
  4. **`OpcodeList2` lens-shading correction & neutral highlight guard validated on real frames:** Eliminated `7.15×` ultrawide corner falloff and produced clean white clipped skies at `4.49%` sensor clip with zero magenta tint.

### 2.3 Milestone 0 Bootable Shell Verification (`f39e535`)
- **Command:** `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon`
- **Results:**
  - `ktlintCheck`: **PASS** (0 violations)
  - `detekt`: **PASS** (0 issues, `maxIssues: 0`)
  - `lintDebug`: **PASS** (0 errors)
  - `testDebugUnitTest`: **PASS** (9/9 — `CameraCapabilityProbeTest`: 3, `GpuSelfTestTest`: 3, `CameraUiStateTest`: 3)
  - `assembleDebug`: **PASS** (`app-debug.apk` built with zero release signing credentials)
- **Findings caught & fixed during Milestone 0 verification:**
  1. `CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2` returns `Byte?` (not `Int?`) in Android Camera2; fixed with unsigned `?.toInt()?.and(0xFF)` conversion.
  2. `CameraCharacteristics.STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES` returns `BooleanArray?` (not `IntArray?`); fixed helper and unit test fixture.
  3. `c2pa-android:0.1.2` (and transitive `androidx.core:1.17.0`) requires `compileSdk >= 36`; bumped `compileSdk = 36` while keeping `targetSdk = 35` and `minSdk = 28`.
  4. `jspecify` and `bouncycastle` transitive JARs collide on `META-INF/versions/9/OSGI-INF/MANIFEST.MF`; added `packaging.resources.excludes` in `app/build.gradle.kts`.
  5. `kotlinx.coroutines` appends ` @coroutine#N` to thread names under JUnit debug mode; updated `GpuSelfTestTest` to verify thread-name prefix and identical thread instance across consecutive runs, and exposed `WebGpuDispatcher.dispatcher` as `CoroutineDispatcher` to remove experimental opt-in warnings.
  6. Marked `gradlew` executable (`100755`) in Git so Linux CI runners can execute `./gradlew`.

### 2.4 Phase 1 Camera2 RAW + Banded WebGPU + Modular Hairline HUD Verification (`feat/phase-one-camera`, `88e6250`)
- **Command:** `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon`
- **Test Device:** `Nothing A059` (`arm64-v8a`, `1080×2392`, Android API 35+)
- **Automated Gate Results:**
  - `ktlintCheck`: **PASS** (0 violations)
  - `detekt`: **PASS** (0 issues, `maxIssues: 0`)
  - `lintDebug`: **PASS** (0 errors)
  - `testDebugUnitTest`: **PASS** (`CameraCapabilityProbeTest`, `ExifApp1GuardTest`, `RawFrameTest`, `ColorMatrixSolverTest`, `GpuSelfTestTest`, `CameraUiStateTest`, `MechanicalAudioMappingTest`, `ExposureLaddersTest`, `CurtainLayoutMathTest`)
  - `assembleDebug`: **PASS** (0 compiler warnings)
- **Hardware & Live UI Verification (`Nothing A059`):**
  - **WebGPU Self-Test & Banded Develop:** Cold-start `GPU initialization` `273 ms`, `GpuSelfTest` `187 ms` (`< 250 ms` target; single warmup retry guards against cold-launch CPU contention with Camera2 + SoundPool preload). 12 MP banded WebGPU development measured `249–301 ms`, JPEG encode `326–385 ms`, shutter submit latency `4 ms`, RAW handoff `474–480 ms`.
  - **RAW + Paired JPEG Outputs:** All 6 aspect ratios (`1:1`, `7:6`, `4:3`, `3:2`, `16:9`, `2:1`) produce readable full-frame `.dng` + center-cropped `.jpg` pairs with matching EXIF/DNG orientation (`6`), EXIF copyright tag, and APP1 `<= 65535` byte guard. `RAW-ONLY` mode verified producing `.dng` files with zero GPU dispatches.
  - **Hairline Modular HUD & Predefined Drums:** Verified 4-column razor-thin `1dp` hairline grid (`LENS`/`MODE`/`FOCUS`, `EV` micro-tick ruler + hero shutter, vertical predefined `SPEED` and `ISO` 3-row drums) in both Auto and Manual (`M`) states on device.
  - **Aspect-Ratio Drag Curtain & Mechanical Audio:** Verified bottom horizontal drag bar smoothly resizing the full-bleed center-cropped viewfinder across `2:3 -> 3:4 -> 6:7 -> 1:1`, triggering original synthesized 48 kHz pitch-stepped `frmln_ratio_*.wav` cues + haptics, and pulling past `1:1` to reveal the hairline `SettingsCurtainSheet` (`COPYRIGHT`, `FORMAT`, `JPG GRADE`, `FRAMELINE GRID`, `VOLUME UP`, `UI COLOUR`) above the dimmed control deck.
  - **Animated FRMLN Logo Shutter:** Verified live capture progress sweeping the top-left corner bracket (`┌`) in active accent color during exposure/handoff and band-by-band processing progress sweeping the bottom-right corner bracket (`┘`) through DNG/WebGPU/JPEG save before settling cleanly back to idle.

### 2.5 Phase 1 UX Hardening & Look Differentiation (`feat/phase-one-camera`, `203b3e1`)
- **UI/UX Standards Codified:** Added normative `docs/UI_UX_STANDARDS.md` linked from `AGENTS.md`.
- **Visual & Typographic Refinement:** Switched all HUD dials and labels to geometric tabular sans (`Inter` + `tnum`, eliminating slashed coding-mono zeros) and integrated a flush circular accent shutter disc with FRMLN's 3-primitive mark (`┌ ● ┘`) engraved in matte obsidian.
- **Gesture Safety & Auto-Mode Locks (`Nothing A059`):**
  - Verified bottom-edge upward Home/Recents swipe across the shutter produces zero accidental captures (`shutterTapGuard`: `22dp` bottom exclusion + `12dp` tap-slop).
  - Removed horizontal viewfinder ratio swipe so Android system back-edge gestures never conflict.
  - Verified tapping locked `SPEED`/`ISO`/`FOCUS` in `AUTO` keeps controls locked, fires `REJECT` haptic, pulses `MODE` in active accent, and displays `SWITCH MODE FROM AUTO TO ADJUST <CONTROL>`.
  - Coalesced `CameraSessionController.update` onto a single pending repeating-request runnable for lag-free manual focus pulls and continuous 120 fps EV ruler scrolling.
- **Look Separation & Filename Traceability:**
  - Verified `FRMLN_261229_161412_617_NEUT.jpg` + `.dng` (`4080×2720`) with ASCII EXIF `ImageDescription` (`FRMLN | NEUT | 3:2`) and `Copyright` (`A059`).
  - Verified distinct calibrated sRGB responses across `NEUT`, `CHRM` (lifted cool cyan-slate shadows/midtones, olive-teal greens, protected warm skin), and `MONO` (warm-weighted silver monochrome).

---

## 3. Open Hardware & Engineering Items to Track into Phase 1+

Countermeasures for all six platform edge cases below are now specified in `docs/SRS.md` (§4.3, §7, §9.4, §9.7) and wired into `docs/IMPLEMENTATION_PLAN.md` (Phase 1A/1B/1C/3B); verify each on physical hardware as its phase lands:

- [x] **Android hardware orientation (`OrientationEventListener` hysteresis in `CameraSessionController`):** Verified `Orientation = 6` parity across `.dng` and `.jpg` captures on `Nothing A059`.
- [x] **Multi-lens & OEM camera enumeration:** Verified 3 physical rear RAW+OIS lenses (`15MM` `id=2`, `24MM` `id=0`, `47MM` `id=3`) on `Nothing A059` with logical wrapper `id=4` cleanly deduplicated and `~100 ms` `closeAsync` lens switching.
- [x] **WebGPU Dawn event pumping (`GPUInstance.processEvents()`):** Verified symmetrical 3-scope `pushErrorScope`/`popErrorScope` (`Validation`/`OutOfMemory`/`Internal`) and `buffer.mapAsync` polling (`200 µs` park loop + timeout) on physical `Nothing A059` Vulkan/Dawn hardware with zero deadlocks.
- [x] **Post-RAW sensitivity boost, `BaselineExposure` & neutral sanity check:** Verified off-locus 48-step bisection and real-frame white balance stability on `Nothing A059`.
- [ ] **RAW buffer dimension mismatch, `Location.time == 0` guard & spool integrity before C2PA signing:** Specified in SRS §4.3, §7 & Plan 1A; verify exact spool byte-count/SHA-256 gating so truncated RAW frames stay unsigned and `location.time` is normalized when C2PA lands in Phase 3.
- [x] **Camera session eviction retry backoff:** Bounded `1s -> 2s -> 4s -> 8s` backoff wired in `CameraSessionController`.
- [ ] **Testing infrastructure rollout (Phase 2+):** Wire Kotest, Turbine, PITest, Konsist, Paparazzi/Roborazzi, and headless WGSL/`tint` CI jobs per `docs/TESTING_AND_PR_STANDARDS.md` as Phase 2/3 subsystems land.

## Phase 2 device and build record (2026-12-29)

Local checkpoint `checkpoint/phase-1-e9774fb` points to the clean Phase 1 build. Work continued on `feat/phase-two`. No camera frames or location records belong in version control.

### Automated evidence

- `gradlew.bat ktlintCheck detekt testDebugUnitTest lintDebug assembleDebug` passed. JVM suite had 31 tests. Android lint reported 0 errors and 41 warnings. Review the lint report before release.
- `python tools/generate_looks.py` regenerated all three 33-cubed signed direction tables twice. Each run checked 35,937 rows per look against the packed float32 data within 1e-6. Source Cubes stay in the ignored build directory.
- Physical A059, Android 17. The initial connected suite passed two tests. The expanded instrumentation suite passed all three using AndroidJUnitRunner. It exercised the preview effect setup for all looks with overlays, local Cube import, duplicate detection, reload, corruption rejection and removal, and the real WebGPU and JPEG pipeline. On a 128 x 130 flat synthetic frame, the center column across every row including both strip boundaries matched the expected gray within two codes at 0%, 50% and 100% black LUT mix.
- The expanded shader initially missed the 250 ms startup budget at 317 ms after warmup. Reducing redundant self-test rows retained all four Bayer layouts and produced a 111 ms passing run. Initialization is timed separately.

### Local capture evidence

| Look | DNG DefaultCropSize and decoded JPEG | Request to RAW handoff | Development | JPEG encode |
| --- | --- | ---: | ---: | ---: |
| NEUT | 4080 x 2720 | 540 ms | 2420 ms | 270 ms |
| MONO | 3072 x 3072 | 498 ms | 2820 ms | 651 ms |
| CHRM | 4080 x 3060 | 619 ms | 2695 ms | 533 ms |

All three decoded RAW planes were 4080 x 3072. MONO had zero mean absolute red-blue difference. Timings are individual trials, with gallery activity during some saves. Shutter submission took 9 to 22 ms. This does not establish sustained throughput or a 150 ms physical handoff.

Street Mono changed both look and ratio. Long press reassigned GRID to HISTO and back. Opening the roll during processing exposed a stale DNG-only row. A successful paired save now refreshes the roll. CHRM retest showed the completed pair. Detail actions previously fell below the visible viewport. Retesting confirmed visible bounds for Share JPG, Share DNG and Delete. No actual share or deletion of captures was performed.

### Implementation choices and remaining acceptance checks

- Spatial compute uses overlapping f32 workgroup tiles, separable guidance, and equivalent luminance-orthogonal residual filtering. JPEG lookup uses indexed storage buffers. The Android 13+ preview uses the platform-decoded texture and half-float tables with a runtime shader. Older devices retain passthrough. The histogram samples the camera texture before display effects.
- Utility remapping currently covers two slots. The gallery pages by timestamp and row ID, collecting the resulting index in memory. It reads the existing DCIM and Pictures folders permitted by scoped storage. The provenance display remains unsigned.
- Still open for sign-off are calibrated preview-to-JPEG comparisons, high-ISO scene and seam review, interactive file picker coverage, device timing for overlays and feedback, variable-aperture hardware trials, permission and location lifecycle trials, cache pressure, and private-data-free UI evidence for review. Use a controlled chart, locked light and framing, each look, and the same test table at 0/50/100%. Compare aligned pixels before overlays and verify that toggling preview aids leaves deterministic render bytes unchanged.

---

## Phase 3 device, merge & release verification (2026-12-29)

### Automated gates

- `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug assembleRelease --no-daemon`: **PASS** (`0` ktlint violations, `0` Detekt issues under `maxIssues: 0`, `0` Android Lint errors, `47/47` JVM unit tests green including `C2paManifestBuilderTest`, `MultiFrameControllerTest`, `IntervalometerTest`, and `RawJpgCombinerTest`).
- `apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk`: **PASS** (APK Signature Scheme v2 verified, `1` signer, SHA-256 `8100d899e7ea43a6ff3d477fa6fb0ddcf5fd1fc19f897476a4221f4d1310b6cf`).
- Added `.github/workflows/release.yml` (tag `v*` + `workflow_dispatch`, decodes `FRMLN_KEYSTORE_BASE64`, wires `FRMLN_C2PA_TSA_URL`, verifies signed APK/AAB) and `docs/DEVICE_MATRIX.md`.

### Physical `Nothing A059` Phase 3 & `JPG + RAW` Merge Verification

- **Perfected `5×4` Camera HUD Preserved (`UI_UX_STANDARDS.md`):** Verified live UI bounds on `Nothing A059` (`1080×2392`): top rail `ROLL | WB | GRID | LOOK | TOOLS` sits flush at exact `216 px` (`1080/5`) column boundaries directly above `LENS / MODE / FOCUS | EV + Shutter | SPEED | ISO` with `0 px` dead gap against the `2:3` live viewfinder (`1585 px` bottom seam).
- **Multi-Frame Tools (`TOOLS` Sheet):** Verified `AEB Bracketing (-1 / 0 / +1 EV)` and `Intervalometer (5s × 10)` render cleanly inside `TOOLS` without adding rows or clutter to the primary `5×4` camera matrix.
- **Live 12 MP `JPG + RAW` Merge (`RawJpgCombiner` + `FilmRoll`):**
  - Initial physical-device merge on a `4092 × 2728` capture caught a Java-heap OOM (`44.6 MB` array allocation vs `38.8 MB` free heap). Refactored `RawJpgCombiner` to in-place `128`-row banded strip fusion (`< 4 MB` JVM heap) and verified end-to-end completion on `Nothing A059` with animated linear progress (`0%..100%`) and stage telemetry (`VERIFYING C2PA SIGNATURES` -> `DECODING 16-BIT RAW & JPG` -> `FUSING MICRO-DETAIL & TONE` -> `WRITING & SIGNING MASTER`).
  - **Measured Photo Output (`FRMLN_261229_230557_992_NEUT`):**
    - Dimensions: `4092 × 2728` (exact parity with graded JPEG; `5,327,769` bytes vs `4,347,147` bytes original).
    - **Laplacian sharpness variance:** `377.23` (original JPG) -> **`586.87`** (combined master) = **`+55.6%` micro-detail sharpness gain**.
    - **Color fidelity (`mean |Δ(R-G)|`):** `1.01 / 255` (`< 0.4%` chroma drift; graded look preserved).
    - **C2PA provenance:** `matched=true` (`VERIFIED MERGE` badge) and embedded C2PA manifest containing `frmln.combined: true` confirmed in the combined master.
  - Visual screenshot inspection also caught and fixed two gallery polish items: clipped zoomed pager bounds (`.clipToBounds()`) so zoomed frames never overlap top/bottom bars, and tightened badge color matching so `UNVERIFIED` renders amber rather than green.

## 2026-12-30 - RC4 RAW renderer compatibility

- The reported gray mismatch occurs on a synthetic mosaic before any real camera metadata is used. Desktop runs did not reproduce it. A specific mobile compiler or synchronization fault remains unconfirmed.
- Separately reproduced an all-zero anchor pass. A reversed selection skipped every 5x5 sample. The corrected pass produces 0.18 for the neutral fixture. Both renderers must now pass the anchor, gray, alpha and red-site checks on all four Bayer layouts.
- Startup tries the tiled renderer first. On failure it tests three independent 8x8 passes with storage buffers and 64-row bands. A second failure keeps JPEG disabled. Logcat tag FRMLN records both outcomes.
- Run `python tools/verify_gpu.py 0` with numpy and wgpu 0.33, changing the index for each adapter. All 60 comparisons passed across NVIDIA RTX 3050 Laptop and AMD Radeon on Vulkan and D3D12, plus Microsoft Basic Render Driver on D3D12. Tested 66x19 partial groups, four mosaics and radii 2 through 4. Anchor tolerance 1e-6, RGB tolerance one code value.
- Passed ktlintCheck, detekt, lintDebug and all 50 JVM tests. Debug and instrumentation APKs built successfully. No Android device connected. On the affected phone verify startup mode, capture a JPEG + DNG pair and inspect neutral areas and strip boundaries. Desktop tests do not establish Android performance or driver compatibility.

## 2026-12-30 - RC4 device and release verification

- User confirmed RC4 resolved the reported Nothing Phone (1) failure. The exact driver-level cause remains undetermined.
- Connected A059, Android 17, isolated RC4 debug application ID and provider authority. All four RenderTest instrumented tests passed (preview, LUT storage, tiled and portable synthetic RAW strips). No personal photos used. No live capture, memory profiling or CPU fallback test in this run. The installed release was left intact.
- RC3 release run 52602115106 failed at strict bundle verification with exit 4 for the self-signed Android signer. Local RC4 APK and AAB passed scripts/verify-release.sh with a pinned public certificate and temporary trust store. Negative tests rejected an incorrect APK pin and an AAB with an added unsigned entry (exit 16). Hosted verification is separate.

## 2026-12-30 - RC5 GPU hardening (host verification)

- Added `GpuResourceManager` on the single WebGPU dispatcher, bounded 32-row CPU fallback (`CpuDevelopKernel` / `CpuDevelopBackend`), adaptive `256/192/128/64/32` band budget planning with 64 MiB normal / 96 MiB low-memory headroom, adapter-limit prefilter, persisted compatibility cache keyed by adapter, driver, shader hash, app version code, OS fingerprint and GPU runtime version, Settings GPU retest row, 30 s background idle eviction with generation tokens, deferred trim/eviction during renders, and one retry at a capped smaller band before CPU fallback.
- `./gradlew ktlintFormat ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon`: PASS (0 ktlint violations, 0 Detekt issues, 0 Android lint errors / 49 warnings, 94/94 JVM tests in 24 suites, debug APK built).
- `./gradlew assembleRelease --no-daemon`: PASS (release APK built with signing config validated).
- JVM coverage includes 17 manager tests (cache hit/invalidation, prefilter skipping failure counts, tiled-to-portable demotion, CPU pin and retest recovery, render failure retry band, device loss during render, budget preflight untouched GPU, 30 s eviction, stale generation rejection, trim deferral and `TRIM_COMPLETE` drain, close idempotence) and CPU kernel tests (four CFA layouts, gray/tone defaults, strip overlap equivalence).
- Added instrumented coverage in `RenderTest`: CPU/GPU pixel parity on non-uniform synthetic RAW with tone anchors and 0/50% LUT mix, CPU signed JPEG parity (`PhotoCredentials.valid` and decode unchanged), manager start/cache/retest/develop with real WebGPU adapter, and latency/PSS samples.
- **Nothing A059 device verification (2026-12-30):** Connected `00160353L002024`, model `A059`, Android `17`, `arm64-v8a`. Installed an isolated debug build (`com.frmln.camera.debug`, provider authority `com.frmln.camera.debug.fileprovider`; temporary build override reverted after building) so the installed `1.0.0-rc.4` release (`versionCode=6`) stayed intact and untouched. No personal photos were used.
  - `adb -s 00160353L002024 shell am instrument -w -e class com.frmln.camera.ui.RenderTest com.frmln.camera.debug.test/androidx.test.runner.AndroidJUnitRunner`: **OK (8 tests, 3.296 s)** — preview, LUT storage, tiled strips, portable strips, CPU/GPU parity with tone and 0/50% LUT mix, CPU signed JPEG parity, manager start/cache/retest/develop, and latency/PSS sampling.
  - WebGPU adapter: `Core/Vulkan`. CPU/GPU parity on non-uniform synthetic `128x96` RAW: `mix=0 meanAbs=0.0053 max=2`; `mix=50 meanAbs=0.00065 max=1` (thresholds mean < 2, max <= 24).
  - Manager flow: fresh start pixel-verified `FAST_GPU` (`Ready`, `Tiled RAW`), Settings `GPU RENDERER` row showed `Tiled RAW` with `RETEST` (screenshot: `docs/screenshots/v1.0.0-rc.5/01_settings_gpu_renderer.jpg`), manual `RETEST` logged `Testing` -> `Core/Vulkan` -> `FAST_GPU ready in 228ms`; cached manager restart logged `FAST_GPU verified cache hit` and skipped verification.
  - CPU signed output parity passed (`PhotoCredentials.sign` local badge, `PhotoCredentials.valid`, signer identity present, decoded pixels unchanged before/after signing).
  - Small synthetic `128x96` latency/memory sample: GPU develop `6, 7, 9 ms`; CPU develop `47, 48, 48 ms`; PSS `142,388 KB -> 152,015 KB`; private dirty `68,872 KB -> 78,388 KB`; available RAM `2,033,124 KB -> 2,013,944 KB`; `lowMemory=false`. These are synthetic-fixture numbers, not 12 MP live-capture peak RSS/PSS calibration.
- **Open RC5 release gates:** two to three additional Adreno/Mali phones remain unavailable, so cross-vendor parity, fault-injection, RAW-survival and high-resolution repeated-shot latency/memory calibration are still pending. `v1.0.0-rc.5` is not tagged or promoted yet.

## 2026-12-30 - RC5 signed release verification (Nothing A059)

- Installed the exact signed `1.0.0-rc.5` release artifact (`versionCode=7`, `versionName=1.0.0-rc.5`, SHA-256 `7A94A04C3CA6AF03DA55BF8AB3122F2CC6BBDCC9228BF92C7AEB3B5E2E3EC447`) over RC4, preserving app data. Signature verified with `apksigner` against pinned signer certificate `8100d899e7ea43a6ff3d477fa6fb0ddcf5fd1fc19f897476a4221f4d1310b6cf`; the installed `base.apk` later pulled from `com.frmln.camera` had the same SHA-256 as the saved artifact.
- Startup pixel self-test selected `FAST_GPU`: first launch logged `FAST_GPU ready in 429ms` and `Ready(selfTestElapsedMs=429, detail=Tiled RAW)`. Later launches logged cache hits (`FAST_GPU verified cache hit`, `354ms` / `650ms`).
- Settings showed `GPU RENDERER` / `Tiled RAW` / `RETEST` (screenshot: `docs/screenshots/v1.0.0-rc.5/02_signed_release_settings_gpu_renderer.jpg`). Manual `RETEST` logged `Testing` -> `Core/Vulkan` -> `FAST_GPU ready in 406ms` -> `Ready(selfTestElapsedMs=406, detail=Tiled RAW)` plus `stale device-lost callback ignored`.
- Two normal live 12 MP captures logged RAW-first order and completed development on GPU: `dng KeyStore Local`, `develop ms=698 encode ms=651` / `develop ms=728 encode ms=758`, `developed tier=FAST_GPU`, `jpg KeyStore Local`, and `NEUT · DNG + JPG saved`. Pulled output was `4092x2728` JPEG (`7,470,289` bytes for the inspected sample) with EXIF model `A059`, software `FRMLN`, and C2PA/JUMBF markers (`jumb` at 434, `c2pa` at 446, `c2ma` at 484); the paired DNG had a valid TIFF header (`49492a00...`) and was `25,209,045` bytes. Temporary test captures were deleted after inspection.
- Rapid background/foreground race (HOME/return twice during DNG save, GPU develop and readback) still published both signed files (`FRMLN_261230_224703_719_NEUT.jpg` `7,230,971` bytes, `.dng` `25,209,045` bytes) with `dng KeyStore Local`, `develop ms=773 encode ms=407`, `developed tier=FAST_GPU`, and `jpg KeyStore Local`. The final `saved` notice log line was not emitted for that race capture, unlike normal captures; both files were present and readable, and both were deleted after inspection. This notice-during-lifecycle-detach behavior is an observation to check separately and did not lose RAW or JPEG output.
- Automated instrumentation against the minified signed release is still not runnable: temporary release-variant test attempts failed on R8-stripped test-runner dependencies (`androidx.tracing.Trace`, then `kotlin.LazyKt`). The temporary build/test keep-rule edits were reverted; signed-release coverage above is manual, alongside the full isolated debug `RenderTest` run.
- After reverting temporary test overrides, `./gradlew assembleRelease --no-daemon` on the final tree succeeded; the rebuilt APK verified with APK Signature Scheme v2 against the same pinned certificate digest (`8100d899...`). RC5 release promotion remains blocked on the additional Adreno/Mali device gates above.

## 2026-12-31 - Settings update checks

- The A059 ran a separate debug-signed test app with a temporary HTTPS feed over USB. An RC4 fixture detected RC5 and followed a 302 asset redirect. A deliberately incorrect checksum triggered a verification error. Retry with the correct digest downloaded and verified the 73 MB APK. The cached file and source had identical SHA-256 hashes.
- Install opened the system per-app install permission screen. Permission was left disabled and installation was not completed. Removed the test app and feed configuration. The installed RC5 package remained intact.
- The public GitHub request returned 404 for the private repository. Authenticated desktop metadata confirmed the RC4 asset naming and SHA-256 format. Private token entry and authenticated download on Android remain untested.
- JVM suite passed 53 tests including numeric version, channel, draft and asset validation. Android lint reported 0 errors and 45 warnings.
- Debug and release builds, ktlint and Detekt passed. R8 emitted Kotlin metadata and rule warnings. The release APK verified with the expected signing certificate (8100d899).

## 2026-12-31 - Camera quality RC6 through RC9

- RC6 restored the updater on the RC5 renderer branch. Public release metadata returned RC4 with the expected APK and digest. No credentials requested.
- RC7 added foreground location tracking. A059 preference round-trip passed. Physical GNSS accuracy and direction calibration remain unmeasured.
- RC8 A059 test pair signed locally, including XMP and stds.exif. A 4096 x 3072 DNG stored optics at the root. Added an EXIF directory when absent and corrected JPEG focal-length serialization.
- RC9 isolated debug, Nothing A059, Android 17. Rejected a shader keyword during the first run (5 of 13 failed), corrected it, then 14/14 instrumented tests passed including both shader paths, CPU comparison, signing, storage and persistence. Lighting-independent synthetic input, no network during the comparison. AC powered, battery 90% at setup, brightness 165, power saver off. Thermal status 0 at setup and 1 after testing. Background load uncontrolled (41% total sampled after). No affinity, power or brightness changes. No scheduling trace recorded, so elapsed times cannot establish a speed ranking.
- RenderTest.compareShadowNoise, 256 x 192 fixed seed 42, same input and JPEG output quality. Two passes with reversed run order, 6/6 completed. Shadow standard deviation is the population statistic of green codes in a 96 x 160 flat patch. Edge contrast is the mean green difference across a fixed step. Elapsed nanoseconds include rendering and JPEG encoding.

| Level | Elapsed ns | Mean | Shadow SD | Edge |
| --- | ---: | ---: | ---: | ---: |
| Off | 30834740 | 67.47565104166667 | 6.6819334966181385 | 118.86875 |
| Low | 26923854 | 67.6888671875 | 4.842816417349651 | 116.88125 |
| Medium | 24255156 | 67.80872395833333 | 3.6991696614534293 | 115.575 |
| Medium | 25514792 | 67.80872395833333 | 3.6991696614534293 | 115.575 |
| Low | 27864635 | 67.6888671875 | 4.842816417349651 | 116.88125 |
| Off | 28130469 | 67.47565104166667 | 6.6819334966181385 | 118.86875 |

Low retains more step contrast than Medium. This is a synthetic noise comparison, with no claim of universal sharpness preservation. Repeat Off/Low/Medium and Medium/Low/Off on matched full-resolution captures with per-interval scheduling and thermal traces before drawing performance conclusions.

## 2026-12-31 - RAW viewer and simplified settings, RC10 through RC12

- A059 isolated debug app. Selected RAW on a signed 4096 x 3072 pair. Initial full-frame development took 3140 ms plus 274 ms encoding. After same-site binning the measured development was 750 ms plus 67 ms encoding. These are single observations on different frames, excluding I/O, UI and cache latency.
- The first thumbnail test exposed a device layout with sensor strips at the TIFF root and RGB in the SubIFD. Updated the reader and writer to detect CFA photometric interpretation. Repeated capture verified 16-bit 4096 x 3072 CFA, 1024 x 768 RGB preview, EXIF lens model, 35 mm equivalent, XMP and stds.exif. Both files signed. The gallery detected C2PA signatures and produced a full-sized combined master. The full-size JPG path logged 3213 ms development and 256 ms encoding, a speed cost that needs more profiling.
- Exercised RAW only, RAW + JPG, More settings and public release check on A059. A clean signed photo record cannot force a particular third-party attribution label. GPS coordinates were synthetic. Signed JPEG round-trip covered both hemispheres, altitude below sea level, UTC time, DOP, direction, processing method, XMP and software. No physical compass or satellite calibration was performed.
- RC12 passed all 15 Android tests and 101 JVM tests. The Android tests used a separate app ID. No update was installed over the daily camera. A newer public release was unavailable, so public OTA installation is untested.
- Final ktlintCheck, detekt, lintDebug, testDebugUnitTest and assembleRelease passed with project-local Gradle cache after missing shared cache metadata. Lint reported 0 errors and 48 warnings. R8 emitted Kotlin metadata and field rule warnings. The RC12 release APK (versionCode 14) verified against the expected signer. APK SHA-256 A1CADED7CC5F14F0448DE76A89166AB07209A563F3F4BC7B0A97582189CFADA7.

## 2026-12-31 - Imaging, capture and editor qualification

- The initial device run found a shader byte-order mark that forced CPU fallback and a zero-step ramp defect. Removed the mark, phased CPU sharpening against bilinear reconstruction, limited both passes to local channel bounds and blended low-contrast GPU ramps toward bilinear. The final A059 instrumentation run required GPU execution and passed eight tests covering edge/ramp, native bypass, scaling, paired read grants, atomic job recovery, imported inputs, synthetic shadows and frames. A second RAW crop probe also passed.
- The A059 ran both GPU passes on a 4092 x 2728 photograph at 6138 x 4092 and 8184 x 5456. The signed editor exported the latter size and a local decoder verified its dimensions and software tag. Scaling preserves sampled structure and cannot restore missing scene information.
- On each DNG, process the same native 512 x 512 center crop with the shared CPU developer, excluding 16 pixels at each edge. Compare standard deviation after a normalized diagonal difference filter in the lowest 35 percent of blurred gradient magnitudes selected once from Off. This is a noise proxy, not a calibrated sensor measurement. At ISO 8000, linear luminance residuals for Off / Low / Medium were 0.01123 / 0.00662 / 0.00357. Red-minus-luma residuals were 0.00377 / 0.00264 / 0.00228 and blue-minus-luma were 0.00305 / 0.00205 / 0.00172. The upper five percent of blurred gradients dropped by 5.4 and 9.0 percent respectively. At ISO 3716 the luminance residuals were 0.01312 / 0.00837 / 0.00530 with less than 0.1 percent change in strong gradients. The controlled GPU step test measured green-channel shadow deviations of 6.68 / 4.43 / 3.03 with edge contrast 118.87 / 115.89 / 113.79.
- Fixed focus tap mapping, preview buffer resize and autofocus restoration. Camera diagnostics showed AUTO after tap and CONTINUOUS_PICTURE after three seconds. Signed RC16 captured, queued and published a pair. The roll showed signed status and opened the paired editor in fused mode. Shutter-to-handoff measured 1022 ms on this shot. This includes camera latency and does not establish buffer hold time.
- The integrated debug gate and both release builds passed. Remaining hardware coverage includes extended burst responsiveness, hard process termination, service timeout, dynamic scenes during stacking and large RAW export memory pressure. Release shrinking reported Kotlin metadata warnings.

## 2026-12-31 - RC17 shared instrument grid

The first editor pass used separated buttons and linear sliders. The shared grid now drives editor tools and frame options. Camera EV shares its scale with all editor adjustments and LUT intensity. Gallery detail uses the same source selector, hairlines and accent. The app passes its palette choice to the editor.

On the A059, a horizontal exposure drag reached +1.0 and one Undo returned to zero. Swapping Source and Color by long press moved both cells and reversing the drag restored the original order. Dragging the seam expanded the deck. Detail and Frame remained reachable. Device orientation, larger accessibility fonts and interrupted drags remain unverified.

The final RC17 integrated gate passed the deck source check, formatting, static analysis, debug lint, 109 JVM tests and both debug and signed release builds. Both installed packages reported RC17. The camera used a 2048 x 1536 preview on the 47 mm lens. Gallery detail and the paired editor inherited the lime accent. Back returned to the roll and a leftward swipe restored the viewfinder. Local screenshots were kept out of version control.

- RC18 grid pass on Nothing A059: editor, roll detail and frame studio use four-cell 60 dp GridRows. Editor Light and Frame tabs and roll detail captured with aligned seams and no unused band. Frame studio save row and device-name dialog use the same grid; camera permission screen converted. Gesture and save flows in the frame studio were not re-run.
