# Software Requirements Specification (SRS) — FRMLN (Frameline)

**Document Version:** 1.3.0
**Application ID:** `com.frmln.camera`
**Target Platform:** Android 9.0+ (`minSdk = 28`, `targetSdk = 35`, `compileSdk = 35`, ABI `arm64-v8a`)
**Primary Stack:** Kotlin 2.1, Jetpack Compose, Android `Camera2` (`RAW_SENSOR` + `DngCreator`), Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06` / Dawn Vulkan), C2PA (`com.github.contentauth:c2pa-android:0.1.2`)

---

## 1. Introduction & Product Context

### 1.1 Problem Statement
Modern Android smartphones route camera captures through opaque, vendor-specific Image Signal Processors (ISPs) that apply heavy edge sharpening, aggressive multi-frame HDR tone flattening, and inconsistent color tuning across manufacturers. A scene photographed on two different Android phones produces two fundamentally different images, and standard JPEG/HEIC outputs discard linear highlight headroom and sensor fidelity.

### 1.2 Product Vision
**FRMLN (Frameline)** is a tactile, manual-first native Android still camera engineered to deliver **hardware-consistent, optically honest photography** across fragmented Android devices:
- Every shutter press captures an unprocessed 16-bit 1-plane Bayer RAW sensor frame saved losslessly as an Adobe Digital Negative (`.dng`).
- Paired capture develops a companion film-graded `.jpg` on-device through an original, deterministic **WebGPU compute pipeline** that normalizes sensor hardware differences into linear **ProPhoto RGB** before any creative look executes.
- All controls live on a single-screen **machined modular Jetpack Compose HUD** with 1/3 EV horizontal vernier scrubbing, a 6-step frameline crop ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`), live preview looks, and synthesized mechanical audio/haptics.
- The HUD extends into a tactile instrument: a RAW-Only (Skip GPU Grade) capture switch, direct horizontal viewfinder drag and edge-pull gestures, long-press remappable deck cards, one-tap shooting presets, smart variable-aperture assist, user-imported `.cube` 3D LUTs with an intensity mix control, optional live Focus Peaking and Highlight Zebras, and multi-frame AEB/intervalometer capture.
- Both the application binary (`.apk`/`.aab`) and exported photos (C2PA Content Credentials) are cryptographically signed under FRMLN's own identity.

### 1.3 Scope & Boundaries
- **In Scope:** Rear still photography (`RAW_SENSOR` + companion graded JPEG, plus RAW-Only `.dng`-only capture that bypasses WebGPU JPEG development), full manual/priority exposure control, tap-to-focus/metering, variable aperture with smart assist where hardware supports it, live GPU preview looks, 6-step aspect-ratio framelines, direct viewfinder gesture control (horizontal ratio drag + edge-pull quick settings and film roll), remappable modular deck cards and shooting presets, user `.cube` 3D LUT import/evaluation with intensity control, optional preview Focus Peaking and Highlight Zebras, AEB RAW bracketing and intervalometer capture, `MediaStore` + `FileProvider` film roll, APK/AAB release signing, and C2PA photo provenance signing.
- **Out of Scope (v1.3):** Video recording, front-camera RAW capture, cloud photo sync, social sharing feeds, in-app purchases/subscriptions, multi-frame HDR exposure blending, pixel-shift/super-resolution, cloud LUT sync, background interval capture via foreground services.

### 1.4 Definitions
| Term | Meaning |
|---|---|
| **Active array** | `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` rectangle in raw sensor coordinates; the full 4:3 raw frame FRMLN captures and normalizes. |
| **Frameline crop** | The center crop of the active array selected by the 6-step ratio ladder; applied to the developed JPEG and stored as a non-destructive DNG default-crop hint. |
| **Precapture** | Camera2 AE/AF convergence phase (`CONTROL_AE_PRECAPTURE_TRIGGER = START`) executed before the `TEMPLATE_STILL_CAPTURE` request. |
| **Single-flight** | At most one RAW capture request and one in-flight GPU develop job at any time; the shutter cannot enqueue a second frame until the first is handed off. |
| **Spool** | A file in `context.cacheDir/capture/` holding a copied RAW frame after `Image.close()`, so no `Image` buffer stays open during post-processing. |
| **Look** | One of the three original creative grades: `NEUT`, `CHRM`, `MONO`. |
| **Band** | Horizontal strip with 64 output rows by default. Read two extra rows per side for demosaic alone or `2 + 2r` for the complete pipeline (§9.6), up to 84 input rows. |
| **RAW-Only** | Capture mode that writes only the 16-bit `.dng` (streamed, tag-patched, C2PA-signed) and skips the WebGPU spatial/grade/JPEG path entirely. |
| **Seam Pill Strip** | Floating pill row between viewfinder and deck showing the active look, ratio label, and capture-format chip (`RAW+JPG` / `RAW-ONLY`). |
| **Utility Slot** | One of seven assignable deck functions: `WB`, `GRID`, `PRESET`, `AP`, `HISTO`, `PEAK`, `ZEBRA`. |
| **Shooting Preset** | Named bundle of coordinated `(mode, EV, shutter, ISO, look, ratio, aperture policy, overlay)` values applied atomically in one tap. |
| **User LUT** | User-imported Adobe Cube 1.0 3D LUT stored in app-scoped storage and evaluated in `grade.wgsl` with tetrahedral interpolation at a 0–100% intensity mix. |
| **AEB** | Auto Exposure Bracketing: a 3-frame sequential RAW burst at `-1 / 0 / +1 EV` relative to the base exposure. |
| **Intervalometer** | Timed capture mode that fires the full still pipeline at a fixed interval for a bounded shot count. |

---

## 2. System Architecture & End-to-End Dataflow

```text
[Physical Sensor]
       |
       v (Camera2 CaptureSession on dedicated HandlerThread)
+--------------------+     60fps      +---------------------------------------------------------+
| Preview Surface    | -------------> | Live Preview Look Renderer + Assisted Overlay Pass      | -> Compose Viewfinder
+--------------------+                | (NEUT/CHRM/MONO + optional user .cube LUT;                |
       |                              |  preview-only #FF5A1F Focus Peaking + >=98% Zebras)      |
       |                              +---------------------------------------------------------+
       | Shutter (UI / Volume Key / AEB / Intervalometer)
       |   -> Precapture AE/AF Lock (1.5s cap) -> Single-Flight Capture
       v
+--------------------+
| ImageReader        |  ImageFormat.RAW_SENSOR (16-bit 1-plane Bayer, maxImages = 2)
| + TotalCaptureResult|  + CameraCharacteristics
+--------------------+
       |
       | Validate layout (format, 1 plane, pixelStride 2, 16-bit) -> copy/stream to capture spool
       | -> image.close() immediately -> release single-flight lock
       |
       |   RAW-Only toggle ON: skip Branch B entirely (0 GPU jobs; .dng published alone)
       |
       +---> [Branch A: DngWriter (IO Dispatcher)]
       |        DngCreator.writeInputStream(...) + setOrientation + optional setLocation
       |        -> DngTagPatcher: ColorMatrix1/2, CameraCalibration1/2, ForwardMatrix1/2,
       |           AsShotNeutral, DefaultCropOrigin/Size (non-destructive ratio hint)
       |        -> ProvenanceSigner (DNG c2pa.created) -> MediaStore:
       |           Pictures/FRMLN/FRMLN_yyMMdd_HHmmss[.dng suffix for AEB]
       |
       +---> [Branch B: RawMetadataExtractor + ColorMatrixSolver]  (skipped when RAW-Only)
                Extracts blackLevel[4], whiteLevel, preCorrectionActiveArray,
                STATISTICS_LENS_SHADING_CORRECTION_MAP, SENSOR_NEUTRAL_COLOR_POINT,
                SENSOR_COLOR_TRANSFORM1/2, SENSOR_CALIBRATION_TRANSFORM1/2,
                SENSOR_FORWARD_MATRIX1/2, SENSOR_NOISE_PROFILE -> cameraToProPhoto (3x3)
                       |
                       v (Dedicated Single-Thread WebGPU Dispatcher)
                [BandedDevelopEngine: 64 output rows, full halo 2+2r per side]
                  Pass 1 (develop.wgsl): Linear Normalization -> 4-Ch Bilinear Lens Shading
                                          -> 5x5 Malvar-He-Cutler -> neutral guard -> cameraToProPhoto
                  Pass 2 (spatial.wgsl): Guided Filter on log2 Luma (base/detail) + Noise-Profile Chroma Denoise
                  Pass 3 (grade.wgsl)  : Exposure -> ProPhoto to linear sRGB -> filmic look
                                          -> sRGB OETF -> optional User .cube LUT (tetrahedral, 4-fetch)
                                          -> intensity blend -> 8-bit + 256-bin Histogram
                       |
                       v (BufferUsage.MapRead + mapAsync -> Strip Stitch -> Frameline Crop)
                [JpegExifWriter] (64 KB APP1 Segment Guard, Unsigned Rational EXIF, preserve non-EXIF segments)
                       |
                       v (Background Provenance Worker)
                [ProvenanceSigner (c2pa-android, ES256 StrongBox/KeyStore)]
                       -> MediaStore: Pictures/FRMLN/FRMLN_yyMMdd_HHmmss.jpg
```

**Control Path Additions (Phases 1–3):** `ViewfinderGestures` translates horizontal viewfinder drags into 6-step ratio changes and edge pulls into the Film Roll (left) / Quick Settings drawer (right); `DeckLayoutStore` and `PresetStore` feed the modular deck; `ApertureAdvisor` + `ExposureController` compute S-mode aperture/ISO; `CubeLutStore` supplies the active user LUT and intensity; `MultiFrameController` drives AEB offsets and the intervalometer schedule through the same single-flight capture coordinator.

### 2.1 Capture Pipeline Threading Contract
- **Camera `HandlerThread`:** owns `CameraDevice`, `CameraCaptureSession`, `ImageReader` callbacks and request builders. On `ImageReader.OnImageAvailableListener`, it copies the RAW plane to a spool file (or memory-mapped buffer), validates the layout, calls `image.close()`, then posts metadata to the GPU dispatcher.
- **WebGPU dispatcher:** a single dedicated `Executor` converted to a `CoroutineDispatcher`; every `GPUDevice`, `GPUQueue`, buffer map, and pipeline call runs on this thread. Preview look rendering is skipped (drops a preview frame) while a full-resolution develop job is occupying the device.
- **IO dispatcher (`Dispatchers.IO`):** DNG streaming/tag patching, JPEG encode/EXIF rewrite, `MediaStore` inserts (`IS_PENDING = 1` then `0`), C2PA signing, thumbnail cache writes.
- **Main thread:** Compose HUD state, key event interception, permission result callbacks. No I/O, bitmap decode, Camera2, or WebGPU calls.

---

## 3. Cross-Device 6-Step RAW Normalization Specification

To guarantee that every supported sensor produces matching color and tonality under the same FRMLN look, **Stages 1–5 must execute identically on every device before any creative look (`grade.wgsl`) runs**:

### Stage 1 — Linear Energy Normalization
Use the matching still result for both dynamic levels, falling back independently to static calibration. Subtract black by mosaic position and retain signed samples through spatial restoration (§9.1).

### Stage 2 — Per-CFA-Channel Lens Shading Correction
- **Camera2 Inputs:** `CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE = STATISTICS_LENS_SHADING_MAP_MODE_ON` on the preview, precapture, and RAW still requests -> `CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP` (`LensShadingMap`, 4 channels `[R, Ge, Go, B]`, dimensions $G_w \times G_h$ from `getColumnCount()` / `getRowCount()`).
Map full sensor positions to the shading grid independently of the selected frameline. Bilinearly multiply before demosaic. Use identity with a diagnostic for missing or invalid data (§9.2).

### Stage 3 — Deterministic Bayer Demosaicing
- **Camera2 Inputs:** `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` (`RGGB = 0`, `GRBG = 1`, `GBRG = 2`, `BGGR = 3`).
Use the four exact kernels in §9.3. The two green sites retain their own levels and shading until interpolation. Preserve signed RGB and headroom. Unsupported or unknown layouts disable development.

### Stage 4 — White-Balance Neutralization
Read the positive camera neutral from the still result, or reconstruct it from reciprocal gains. Normalize once in camera space. The selected §9.4 transform already includes white balance.

### Stage 5 — Dual-Illuminant Calibration to Linear ProPhoto RGB (`cameraToProPhoto`)
- **Camera2 Inputs:** `SENSOR_COLOR_TRANSFORM1/2`, `SENSOR_CALIBRATION_TRANSFORM1/2` (both 3×3 row-major), the reference-illuminant keys `REFERENCE_ILLUMINANT1/2` (each queried with the `SENSOR_` prefix), and optional `SENSOR_FORWARD_MATRIX1/2`.
- **Illuminant CCT lookup:** Map the reference-illuminant integer codes from `REFERENCE_ILLUMINANT1/2` to reference CCTs used for interpolation weighting. Fallbacks: unknown code -> `D65` for illuminant 1 and `Standard A` for illuminant 2.

  | Code | Constant | CCT (K) |
  |---|---|---|
  | 1 | Daylight | 5500 |
  | 2 | Fluorescent | 4000 |
  | 3 | Tungsten | 2856 |
  | 4 | Flash | 5500 |
  | 9 | Fine weather | 5500 |
  | 10 | Cloudy | 6500 |
  | 11 | Shade | 7500 |
  | 12 | Daylight fluorescent | 6500 |
  | 17 | Standard A | 2856 |
  | 18 | Standard B | 4874 |
  | 19 | Standard C | 6774 |
  | 20 | D50 | 5000 |
  | 21 | D55 | 5500 |
  | 22 | D65 | 6500 |
  | 23 | D75 | 7500 |

Use the reciprocal-temperature solver and mutually exclusive branches in §9.4. A neutral of amplitude `L` must reproduce `L` in all three linear working channels up to unit white. Preserve the original calibration tags independently of display processing.

### Stage 6 — Device-Adaptive Noise, Edge-Preserving Base/Detail & Tone Anchoring
Use the normalized shot/read model to filter chroma only (§9.5). Compute frame-wide anchors once, apply the guided base/detail adjustments once (§9.6), then apply the selected display curve and optional encoded user transform (§9.7).

### 3.1 Per-Capture Metadata Contract (`RawCaptureMetadata`)
`RawMetadataExtractor.kt` packs the following immutable record from `CameraCharacteristics` + `TotalCaptureResult`; it is the single input object for `DngWriter`, `ColorMatrixSolver`, and `BandedDevelopEngine`:

| Field | Source | Fallback |
|---|---|---|
| `rawWidth`, `rawHeight` | RAW `Image.getWidth()/getHeight()` | required, abort capture if 0 |
| `preCorrectionRect` | `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` | `SENSOR_INFO_ACTIVE_ARRAY_SIZE` -> full image |
| `cfaArrangement` | `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` | unknown → DNG only |
| `bitsPerPixel` | 16-bit container | effective precision is separate from container width |
| `whiteLevel` | `SENSOR_DYNAMIC_WHITE_LEVEL` | `SENSOR_INFO_WHITE_LEVEL` |
| `blackLevel[4]` | `SENSOR_DYNAMIC_BLACK_LEVEL` | `SENSOR_BLACK_LEVEL_PATTERN` by site |
| `lensShadingMap` + dimensions | `STATISTICS_LENS_SHADING_CORRECTION_MAP` | 1×1 identity + diagnostic |
| `neutralColorPoint[3]` | `SENSOR_NEUTRAL_COLOR_POINT` | reciprocal gains → unit vector |
| `cameraWhite[3]` | neutral divided by its maximum | unit vector + diagnostic |
| `referenceIlluminant1/2` | `REFERENCE_ILLUMINANT1/2` (queried with the `SENSOR_` prefix) | D65 (1) / Standard A (2) |
| `colorTransform1/2` | `SENSOR_COLOR_TRANSFORM1/2` | sRGB-derived default + `uncalibrated` flag |
| `calibrationTransform1/2` | `SENSOR_CALIBRATION_TRANSFORM1/2` | identity |
| `forwardMatrix1/2` | `SENSOR_FORWARD_MATRIX1/2` | null (fallback chain in Stage 5) |
| `noiseProfileS[4]`, `noiseProfileO[4]` | `SENSOR_NOISE_PROFILE` | `S = 0.0001`, `O = 0.00001` |
| `sensorOrientation` | `SENSOR_ORIENTATION` degrees (0/90/180/270) | `0` |
| `exposureTimeNs`, `sensitivityIso`, `aperture`, `focalLengthMm`, `focusDistanceDiopters`, `evCompensation` | `SENSOR_EXPOSURE_TIME`, `SENSOR_SENSITIVITY`, `LENS_APERTURE` (result), `LENS_FOCAL_LENGTH`, `LENS_FOCUS_DISTANCE`, `CONTROL_AE_EXPOSURE_COMPENSATION` | omitted from EXIF if null |
| `postRawSensitivityBoost` | `CONTROL_POST_RAW_SENSITIVITY_BOOST` | `100` |
| `uncalibrated` | true when color matrices or lens shading fell back | `false` |

---

## 4. Functional Requirements

| ID | Requirement | Detailed Behavior & Acceptance Criteria |
|---|---|---|
| **FR-01** | **Unprocessed 16-Bit RAW Capture** | Validates 1-plane `ImageFormat.RAW_SENSOR` buffer (`planeCount == 1`, `rowStride >= width * 2`, `pixelStride == 2`, 16-bit little-endian, sufficient buffer size); streams `.dng` via `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)`, optional coarse location, and patched DNG tags (`ColorMatrix1/2` 50721/50722, `CameraCalibration1/2` 50723/50724, `ForwardMatrix1/2` 50964/50965, `AsShotNeutral` 50728, `DefaultCropOrigin/Size` 50719/50720). Saved `.dng` opens cleanly in Darktable and Adobe Lightroom with accurate colors and orientation; full active-array pixel data is always retained. |
| **FR-02** | **Manual & Priority Exposure Control** | Supports `P` (Auto), `S` (Shutter Priority), and `M` (Manual) modes. Shutter speed, ISO, and EV compensation adjust in exact 1/3 EV steps clamped to `CameraCapabilityProbe` bounds (`SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_SENSITIVITY_RANGE`, `CONTROL_AE_COMPENSATION_RANGE` / `CONTROL_AE_COMPENSATION_STEP`). Manual exposure sets `CONTROL_AE_MODE = OFF` with `SENSOR_FRAME_DURATION` at least as long as `SENSOR_EXPOSURE_TIME` and the stream minimum, and `SENSOR_SENSITIVITY`. Double-tapping any parameter resets it to Auto (`0.0` for EV). |
| **FR-03** | **Focus, Metering & Variable Aperture** | Supports tap-to-focus/metering (`CONTROL_AF_REGIONS` / `CONTROL_AE_REGIONS` mapped to sensor coordinates, weight 1000 on the metering rectangle and 0 elsewhere, minimum rectangle size `min(W, H) / 20`), calibrated Manual Focus (`LENS_FOCUS_DISTANCE` in diopters when `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` is available; normalized fallback otherwise), and `LENS_APERTURE` selection with `CONTROL_AE_MODE = OFF` when `LENS_INFO_AVAILABLE_APERTURES` has > 1 stop. |
| **FR-04** | **Banded WebGPU RAW Development** | Develops each paired RAW capture into a companion `.jpg` via `androidx.webgpu` (`develop.wgsl` -> `spatial.wgsl` -> `grade.wgsl`) in horizontal strips (`bandRows = 64`, halos per §9.6) without dropping viewfinder frames or exceeding memory budgets. Peak GPU transient memory stays `< 64 MB`; a failed GPU self-test or device-lost event degrades to DNG-only capture. |
| **FR-05** | **Live Preview Look** | Applies the active look (`NEUT`, `CHRM`, `MONO`) in real time to the 60 fps viewfinder preview so framing and tonal contrast match the developed JPEG. Preview look path runs at display resolution (long edge capped at 1080 px) with a downsampled preview LUT; preview frames are dropped rather than queued while a full-resolution develop job is active. |
| **FR-06** | **6-Step Frameline Ratio Ladder** | Supports stepping up/down through `4:3`, `7:6`, `1:1`, `3:2`, `16:9`, and `2:1`. Viewfinder renders illuminated corner framelines + outer matte; developed JPEG crops cleanly to the selected ratio with even-pixel origin/dimensions while the `.dng` preserves the full 4:3 sensor frame and records the ratio only as a non-destructive default-crop hint. |
| **FR-07** | **Hardware Shutter, Audio & Haptics** | Volume Down/Up (`KEYCODE_VOLUME_DOWN = 25`, `KEYCODE_VOLUME_UP = 24`, plus `KEYCODE_CAMERA = 27` when present) trigger capture via `MainActivity.onKeyDown` without modifying media volume; key repeat (`repeatCount > 0`) is ignored and the event is consumed through `onKeyUp`. Shutter release, module toggles, 1/3 EV vernier ticks, and all 6 frameline ratio transitions emit distinct original synthesized mechanical sounds (`SoundPool`) and haptic detents. |
| **FR-08** | **64 KB EXIF APP1 Guard & Film Roll** | Serializes unsigned rational EXIF metadata safely without exceeding the 64 KB JPEG APP1 segment limit (payload cap 65,533 bytes including the Exif identifier and excluding the 2-byte length field); optional EXIF fields are dropped in priority order when the cap is reached. Film-roll gallery displays paired `.dng`/`.jpg` badges, exposure EXIF strip, C2PA badge, and shares untouched file bytes via `FileProvider`. |
| **FR-09** | **Dual Signing (APK + C2PA Photos)** | Release builds sign with our PKCS12 keystore (`_keys/frmln-release.jks`). Exported JPEGs/DNGs embed ES256 C2PA `c2pa.created` manifests via `c2pa-android` (`claim_generator = "FRMLN/<versionName>"`) with honest UI badges (`StrongBox Local`, `KeyStore Local`, `C2PA Verified`, `Unsigned`). |
| **FR-10** | **OEM Capability & Driver Fallback** | Probes hardware capabilities at startup and gracefully degrades missing features (`RAW_SENSOR`, `STATISTICS_LENS_SHADING_CORRECTION_MAP`, manual focus, variable aperture, StrongBox). Runs a deterministic synthetic Bayer `GpuSelfTest` on startup (< 250 ms); falls back cleanly to DNG-only capture if Vulkan/Dawn fails or the GPU device is lost. |
| **FR-11** | **RAW-Only (Skip GPU Grade) Toggle (Phase 1)** | Seam-pill capture-format chip and Quick Settings switch toggle `RAW+JPG` ↔ `RAW-ONLY` (persisted). In RAW-Only, shutter executes the identical precapture, RAW handoff, spool, `DngCreator` streaming, tag patch, DNG C2PA signing, and `MediaStore` publish path, but never enqueues a WebGPU develop/JPEG job. Toggle changes apply to subsequent captures only; in-flight jobs finish normally. (§10.1) |
| **FR-12** | **Direct Viewfinder Gestures (Phase 1/2)** | Horizontal drag across the viewfinder steps the 6 frameline ratios in `48dp` detents (left drag = forward `4:3 -> ... -> 2:1`, wraps; right drag = reverse) without breaking tap-to-focus/metering. Edge pulls starting within `24dp` of the viewfinder viewport's left edge open the Film Roll (Phase 2) and starting within `24dp` of the right edge open the Quick Settings drawer (Phase 1). (§10.2) |
| **FR-13** | **Remappable Modular Deck Cards & Shooting Presets (Phase 2)** | Long-pressing (`500ms`) a modular deck card opens a remap sheet assigning its native function or one of the 7 utility slots (`WB`, `GRID`, `PRESET`, `AP`, `HISTO`, `PEAK`, `ZEBRA`); assignments are unique (swap on conflict), persisted, and resettable to defaults. The Presets sheet offers user-selectable built-in shooting presets (including Slow Shutter motion setups) that atomically apply coordinated Shutter/ISO/Look/Ratio/mode bundles in one tap, clamped to hardware capabilities. (§10.3) |
| **FR-14** | **Smart Variable-Aperture Assist (Phase 2)** | On devices exposing > 1 value in `LENS_INFO_AVAILABLE_APERTURES`, `S` (Shutter Priority) mode automatically stops down (smaller aperture) when a slow shutter would overexpose at base ISO (clamping at the smallest stop with an `AccentAmber` warning if still overexposed) and opens to the widest available aperture when fast shutters or low light require it, computing auto ISO from the exposure equation. Manual stop/`AUTO` override via the `AP` chip; fixed-aperture devices never show aperture controls. (§9.8, §10.4) |
| **FR-15** | **User `.cube` 3D LUT Import (Phase 2)** | Imports standard Adobe Cube LUT 1.0 files (`17^3`, `33^3`, `65^3`, `DOMAIN_MIN`/`DOMAIN_MAX`, R-fastest order `r + N*g + N^2*b`) via the system document picker, validates and stores them in app-scoped storage (`filesDir/luts/`), and evaluates the active LUT in `grade.wgsl` with 4-fetch/6-tetrahedron interpolation after exact sRGB OETF, blended by a persistent `0%–100%` intensity slider. Preview and developed JPEG match; `.dng` is never altered; C2PA records active LUT identity/mix. (§9.7, §10.5) |
| **FR-16** | **Live Manual Assist Overlays (Phase 2)** | Optional preview-only GPU overlays: Focus Peaking highlights edge magnitude (`Sobel 3x3`) in `#FF5A1F` while in `MF` when the `PEAK` utility slot is enabled; Highlight Zebras draw diagonal stripes where display-encoded clipping reaches `>= 98%` (0.98) when the `ZEBRA` slot is enabled. Overlays never affect DNG/JPEG bytes, film-roll thumbnails, or histogram statistics. (§10.6) |
| **FR-17** | **Multi-Frame Capture Modes (Phase 3)** | `AEB` performs a 3-frame sequential single-flight RAW burst at `-1 / 0 / +1 EV` relative to the base exposure (per-mode offset rules, clamped to hardware bounds, cancelable with completed frames retained). `Intervalometer` fires the full still pipeline at a configurable `1–3600 s` interval for a bounded `1–999` shot count, drift-corrected on `elapsedRealtime()`, no overlapping captures, stops on background. AEB and Intervalometer are mutually exclusive. (§10.7) |

### 4.1 Camera2 Request Contract
All request builders live in `CameraRequestBuilder.kt`; every request updates the session's shared repeating builder so a configuration change never flashes stale AE/AF state.

| Request | Template / Trigger | Required Keys | Optional / Capability-Gated Keys |
|---|---|---|---|
| **Preview repeating** | `TEMPLATE_PREVIEW`, `setRepeatingRequest` | `CONTROL_MODE = AUTO`; `CONTROL_AE_MODE = ON` (auto) or `OFF` with `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION` (respect stream and exposure minima), `SENSOR_SENSITIVITY`; AF mode: `CONTINUOUS_PICTURE` (auto), `AUTO` (tap-AF), or `OFF` + `LENS_FOCUS_DISTANCE` (manual `MF`); `CONTROL_AE_EXPOSURE_COMPENSATION`; `CONTROL_AE_REGIONS` / `CONTROL_AF_REGIONS`; `STATISTICS_LENS_SHADING_MAP_MODE = ON`. | `EDGE_MODE = OFF`, `COLOR_CORRECTION_ABERRATION_MODE = OFF`, `CONTROL_VIDEO_STABILIZATION_MODE = OFF`; `CONTROL_ZOOM_RATIO` on API 30+ else `SCALER_CROP_REGION`; `LENS_APERTURE` when variable; `LENS_OPTICAL_STABILIZATION_MODE = ON` when `LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION` contains `ON`. |
| **Tap AF/Meter** | One-shot `CONTROL_AF_TRIGGER = START` request, then repeating | Rebuild `CONTROL_AF_REGIONS` and `CONTROL_AE_REGIONS` around tap point (clamped to active array, min size `min(W,H)/20`), `CONTROL_AF_MODE = AUTO`, expose trigger with `CONTROL_AF_TRIGGER = START` (and `IDLE` in subsequent repeats); on completion/cancel send `CONTROL_AF_TRIGGER = CANCEL` and restore `CONTINUOUS_PICTURE`. | AE region updates immediately; AF returns to center after reticle fade (`CONTROL_AF_TRIGGER = IDLE` + reset regions to full active array). |
| **Precapture** | Repeating request mutation | If AE mode is not `OFF`: `CONTROL_AE_PRECAPTURE_TRIGGER = START`; if AF mode is not `OFF`: `CONTROL_AF_TRIGGER = START`. Wait for `AE_PRECAPTURE_IDLE` and AF settled (`FOCUSED` / `NOT_FOCUSED` / `FAILED`) or the **1500 ms** deadline. Then cancel triggers (`CANCEL`) before the still request. | When AE is `OFF` (manual exposure), skip AE precapture and only run AF precapture if AF is active. |
| **Still capture** | `TEMPLATE_STILL_CAPTURE`, `capture()` with `ImageReader` RAW surface | All preview keys copied (zoom, regions, AE/AF modes, manual exposure/ISO, aperture); `STATISTICS_LENS_SHADING_MAP_MODE = ON`; `CONTROL_AE_PRECAPTURE_TRIGGER = IDLE`; `CONTROL_AF_TRIGGER = IDLE`; `HOT_PIXEL_MODE = OFF`; `STATISTICS_HOT_PIXEL_MAP_MODE = true` when `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES` contains `true`; `CONTROL_POST_RAW_SENSITIVITY_BOOST = 100` (or nearest supported value). | `CONTROL_AE_PRECAPTURE_IDLE` on restore; RAW request must never include a JPEG surface to keep single-image handoff deterministic. |
| **Restore preview** | `setRepeatingRequest(builder.build())` after handoff | Reset `CONTROL_AF_TRIGGER = CANCEL`, `CONTROL_AE_PRECAPTURE_TRIGGER = CANCEL`, then restore `CONTROL_AF_MODE` for current UI mode and regions. | — |

**Aperture selection in requests:** In `S` mode with variable aperture, `CameraRequestBuilder` sends `LENS_APERTURE` computed by `ApertureAdvisor` (or the active manual override) alongside the `ExposureController` auto-ISO loop; in `M` it sends the user-selected stop; in `P` it omits `LENS_APERTURE` and leaves aperture automatic. Fixed-aperture devices never send the key. Assist logic is normative in §9.8 and §10.4.

### 4.2 Capture State Machine & Single-Flight Lock
States: `IDLE -> PRECAPTURING -> CAPTURING -> HANDOFF -> PROCESSING -> (IDLE | ERROR)`.
1. Shutter button/key event accepted only in `IDLE`; immediately sets `PRECAPTURING` and shows shutter compression.
2. Precapture begins at `t0`; a `Handler.postDelayed` deadline of `1500 ms` fires if `AE_PRECAPTURE_IDLE` (or AF settle) was not observed. On timeout, proceed with the current AE/AF state (never block capture).
3. On settle/timeout, issue the `TEMPLATE_STILL_CAPTURE` request with the RAW `ImageReader`. `CAPTURING` ends when the `Image` arrives (or fails `onCaptureFailed` -> `ERROR`).
4. **Handoff:** Validate RAW layout (format `RAW_SENSOR`, 1 plane, `pixelStride == 2`, `rowStride >= width * 2`, buffer capacity $\ge$ required bytes). Copy plane rows into the capture spool (`cacheDir/capture/raw_<uuid>.bin`, row-major 16-bit little-endian, tightly packed to `width * 2` bytes/row), then call `image.close()` in a `finally` block. Write a sibling JSON descriptor with `RawCaptureMetadata` + capture timestamp and orientation.
5. **Lock release:** Transition to `PROCESSING` and restore the repeating preview. The single-flight shutter lock is released immediately after `image.close()` and preview restore, targeting `< 150 ms` from shutter press to next-shot-ready; the next capture may proceed while the previous JPEG is still being developed (up to a bounded queue of 1 pending develop job; if busy, the capture is still accepted and queued behind the current one, never dropped).
6. **JPEG pipeline:** `BandedDevelopEngine` develops spool -> bands -> stitched JPEG temp file -> `JpegExifWriter` rewrites EXIF with the 64 KB guard -> `MediaStore` insert (`IS_PENDING = 1`, then flip to `0`). On failure, retry from the spool up to 2 times (3 total attempts); on final failure keep the RAW and show an `ErrorRed` toast/diagnostic ("JPEG develop failed — RAW saved"). On startup, spool files older than 24 hours are deleted and stale `IS_PENDING` rows are queried/repaired or deleted.

### 4.3 DNG Writer & Tag Patch Contract
- `DngCreator(cameraCharacteristics, captureResult)` writes from the spool `FileInputStream` via `writeInputStream(FileOutputStream, Size(rawWidth, rawHeight), inputStream, 0L)`. If the delivered `RAW_SENSOR` buffer dimensions diverge from `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, log a diagnostic warning while still streaming the valid RAW dimensions.
- **Physical orientation under portrait lock:** Track device gravity orientation via `OrientationEventListener` (snapped to `0°/90°/180°/270°` with hysteresis) combined with `SENSOR_ORIENTATION` to compute the true EXIF/DNG orientation (`0° -> 1`, `90° -> 6`, `180° -> 3`, `270° -> 8`) for both `DngCreator.setOrientation(...)` and JPEG EXIF so landscape captures rotate accurately.
- **Location timestamp guard:** Call `setLocation(...)` only when the user opted into coarse location and a fresh cached fix exists; copy the `Location` object and if `location.time == 0L`, populate `location.time` with the capture UTC timestamp before calling `DngCreator.setLocation(...)`.
- **Spool integrity before provenance signing:** Verify exact spool byte length (`rawWidth * rawHeight * 2`) and stream digest before invoking C2PA signing on the `.dng`. If integrity verification fails, keep available bytes **unsigned** and log a diagnostic so a truncated or corrupt RAW frame is never cryptographically signed.
- **Tag patch:** After `DngCreator` closes, open the temp DNG with a TIFF/IFD reader-writer (`DngTagPatcher.kt`) and patch/insert at IFD0:
  - `ColorMatrix1/2` (50721/50722) map XYZ to reference sensor coordinates. Preserve valid profile tags including `ForwardMatrix1/2` (50964/50965). Fill missing entries only from original matching endpoint metadata, never with interpolated or display-normalized values.
  - `CameraCalibration1` (50723), `CameraCalibration2` (50724) — calibration transforms when present.
  - `AsShotNeutral` (50728) — positive rational camera response, preserving the original ratios. If missing, derive from reciprocal gains per §9.4. Keep the rendering scale and creative adjustments out of the DNG.
  - `DefaultCropOrigin` (50719) is relative to the top-left of DNG `ActiveArea`. Write `DefaultCropSize` (50720) in the same unrotated coordinate system with even Bayer alignment. Preserve full RAW data.
- **Atomicity:** Patch a temp copy, verify the IFD parses and all patched tags read back, then move over the spool name; publish to `MediaStore` only after success. If patching throws, publish the unpatched `DngCreator` output (valid DNG) and log `uncalibrated = true`.
- **Naming:** `FRMLN_yyMMdd_HHmmss.dng` and `FRMLN_yyMMdd_HHmmss.jpg` share the same stem; collision suffix `_01`, `_02` appended consistently to both files.

### 4.4 JPEG EXIF / APP1 64 KB Guard Contract
- JPEG structure: SOI (`FFD8`), APP1 EXIF (`FFE1`), optional APP11 JUMBF C2PA manifest (preserved byte-for-byte), DQT, SOF0, DHT, SOS, scan data, EOI.
- **Limit:** APP1 length field is 2 bytes and includes itself, so the maximum EXIF payload is **65,533 bytes** (`payload + 2 <= 65535`). The encoder rejects any segment where `payload.size + 2 > 65535` with `IllegalArgumentException("APP1 segment exceeds 64 KB")`; the guard is enforced inside `ExifApp1Guard.encodeTiff()`, not only at call sites.
- **Overflow policy:** If the serialized TIFF/EXIF payload exceeds 65,533 bytes, drop optional fields in this order until it fits: (1) embedded EXIF thumbnail, (2) `MakerNote`, (3) `UserComment` / `ImageDescription`, (4) GPS block, (5) non-essential descriptive tags (`Artist`, `Copyright`). Mandatory tag set is never dropped: `Orientation`, `Make`, `Model`, `Software`, `DateTimeOriginal`, `OffsetTimeOriginal`, `ExposureTime`, `FNumber`, `ISOSpeedRatings`/`PhotographicSensitivity`, `FocalLength`, `FocalLengthIn35mmFilm`, `ExposureProgram`, `WhiteBalance`, `ExifVersion = "0232"`.
- **Types:** Unsigned rationals (`RATIONAL`: two `uint32` in declared TIFF byte order, denominator `> 0`) for `ExposureTime`, `FNumber`, `FocalLength`, `ApertureValue`; signed rational (`SRATIONAL`) for `ExposureBiasValue`; `SHORT` for `ISOSpeedRatings`, `FocalLengthIn35mmFilm`, `Orientation`; ASCII strings NUL-terminated. Reject invalid denominators. Use big-endian for the JPEG segment length.
- **Preservation:** Re-serialization must copy every non-EXIF JPEG segment byte-for-byte (including APP11 JUMBF segments written by C2PA), so provenance never gets stripped or invalidated by EXIF edits. Tests cover exact byte equality of preserved segments.

### 4.5 Photo Provenance Manifest Contract
- Claim generator: `name = "FRMLN"`, `version = BuildConfig.VERSION_NAME`, `build = BuildConfig.VERSION_CODE.toString()`, `specVersion = "2.4"`.
- JPEG manifest assertions (`c2pa.actions.v2`):
  - `c2pa.created` with `digitalSourceType = "http://cv.iptc.org/newscodes/digitalsourcetype/digitalCapture"` and `softwareAgent = "FRMLN/<versionName>"`.
  - `c2pa.adjustedColor` with `digitalSourceType = "http://cv.iptc.org/newscodes/digitalsourcetype/algorithmicallyEnhanced"`, `softwareAgent = "FRMLN/<versionName>"`, parameters `frmln.look` (`NEUT`/`CHRM`/`MONO`) and `frmln.ratio` (`4:3`..`2:1`). When a User LUT is applied, also include `frmln.lut` (LUT title + SHA-256 of the stored lattice) and `frmln.lutMix` (integer `0`–`100`); when AEB is active, include `frmln.aeb` (`-1`, `0`, or `+1`).
- DNG manifest: `c2pa.created` only (RAW is unprocessed); `claim_generator` same as above. Signing writes to a temp file and atomically replaces the published bytes; if signing fails the unsigned file is preserved and status recorded as `Unsigned`.
- C2PA builder settings passed as JSON string: `{"version":1,"builder":{"created_assertion_labels":["c2pa.actions.v2"],"core":{"time_stamp_request_attempts":1}}}`.
- **Trust badges:** `StrongBox Local` (key generated with `setIsStrongBoxBacked(true)`), `KeyStore Local` (TEE-backed key fallback), `C2PA Verified` (attested Tier-2 certificate chain whose leaf cert verifies against the C2PA Trust List and whose public key matches the on-device key), `Unsigned`.

---

## 5. Non-Functional Requirements

| Category | Requirement | Target / Verification Metric |
|---|---|---|
| **Latency** | Shutter press to next-shot ready | `< 150 ms` (single-flight lock released immediately after RAW handoff, spool write, and preview restore) |
| **Latency** | 12 MP banded GPU JPEG development | `< 800 ms` on mid-range Snapdragon/Dimensity GPUs |
| **Latency** | Startup `GpuSelfTest` | `< 250 ms` |
| **Latency** | Audio/haptic feedback on dial/ratio step | `< 20 ms` via preloaded `SoundPool` (all `.wav` loaded in `onResume`/`load()`) |
| **Memory** | Peak GPU + native intermediate memory | `< 80 MB` including preview, mapped staging, padding, f32 box sums and encoder scratch. Budget `84·width·2` RAW bytes, up to three `84·width·8` signed RGBA16F bands, `64·width·4` output, 1 KiB histogram and `16·(33³ + 65³)` LUT bytes before overhead. Profile at 8256 px, reduce band height under pressure, release transient allocations on trim. Stream the disk spool and close images promptly. |
| **Stability** | Burst resilience | 5 consecutive rapid shots complete with 0 `ImageReader` stalls, 0 ANRs, 0 OOMs; at most 1 pending develop job is queued, and the RAW spool guarantees capture never blocks on JPEG development |
| **Stability** | Capture spool hygiene | Spool files deleted after successful publish or after 3 failed attempts; startup cleanup removes spool files older than 24 h |
| **Color accuracy** | Pre-look neutrality | Binary64 solver error ≤ 1e-6 per channel at 2500–9000 K for the §9.4 fixtures. Test GPU storage separately. |
| **Determinism** | GPU self-test | Synthetic 16-bit RGGB pattern checksum matches reference within `1/255` per channel on every launch; repeated runs produce identical output; adds reference vectors for Malvar kernels, tetrahedral LUT identity/neutral axis, guided-filter flat-region invariance, Sobel peaking, and `>= 0.98` zebra threshold |
| **Latency** | RAW-Only & assist overlays | RAW-Only bypass adds zero GPU/JPEG work: 5-shot burst releases single-flight in `< 150 ms`/frame with 0 develop jobs; preview peaking/zebra pass `< 2 ms` per 1080p frame; viewfinder ratio detent feedback `< 20 ms` audio/haptic |
| **Determinism** | Multi-frame capture | AEB frames land within `±0.05 EV` of `-1 / 0 / +1 EV` relative to the metered base (or report clamped actual offset); Intervalometer schedule on `elapsedRealtime()` fires within `±50 ms` at a 5 s interval over 10 shots with zero overlapping captures |
| **Storage & Safety** | User LUT limits | `.cube` import capped at 16 MiB, max 8 stored LUTs, lattice sizes `17^3`/`33^3`/`65^3` only, app-scoped `filesDir/luts/` only (no persisted SAF URIs), atomic write/delete, corrupt/missing LUT falls back to "no User LUT" without blocking capture |
| **Code Quality** | Static analysis & test gates | 0 `detekt` issues (`maxIssues: 0`), 0 `ktlint` errors, 0 `lintDebug` errors, 100% unit test pass rate |

---

## 6. Dual Signing & Provenance Security Model

### 6.1 Application Binary Signing (APK / AAB)
- **Keystore:** Private PKCS12 RSA-4096 keystore stored outside Git at `../_keys/frmln-release.jks`; alias `frmln-release`; validity 10,000 days.
- **Configuration:** `app/build.gradle.kts` resolves signing properties from gitignored `keystore.properties` first, then CI environment variables (`FRMLN_KEYSTORE_PATH`, `FRMLN_STORE_PASSWORD`, `FRMLN_KEY_ALIAS`, `FRMLN_KEY_PASSWORD`). Release signing config is only created when all four values are present and the keystore file exists; debug builds compile with zero signing setup.
- **Distribution:** Direct APK releases use APK Signature Scheme v2/v3; Google Play releases upload `.aab` bundles signed with this key as the **Upload Key** under Google Play App Signing.
- **CI handling:** GitHub Actions stores the keystore binary as a base64 secret (`FRMLN_KEYSTORE_BASE64`), decodes it into `$RUNNER_TEMP/frmln-release.jks` during the release job, exports `FRMLN_KEYSTORE_PATH` to that absolute path, and never prints secrets. No keystore, password, or `gho_*` token is ever committed or logged.

### 6.2 Photo Provenance Signing (C2PA)
- **Key spec:** EC P-256 (`secp256r1`) in `AndroidKeyStore`. `KeyGenParameterSpec.Builder(alias, PURPOSE_SIGN | PURPOSE_VERIFY).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests("SHA-256").setIsStrongBoxBacked(true).setAttestationChallenge(challenge)`. Alias prefix `frmln_c2pa_key_`. If StrongBox throws `StrongBoxUnavailableException` (or key generation fails), retry with `setIsStrongBoxBacked(false)` (TEE-backed, `KeyStoreSigner`) and record key type `keystore`.
- **Tier 1 — Local Device Signing (Offline, Immediate):** Generate the EC P-256 key and a local self-signed X.509 certificate chain (subject `CN=FRMLN Local Signer`, validity 365 days), store `key_type` (`strongbox`/`keystore`), `key_alias`, `certificate_chain` (PEM), and `expires_at` (ISO-8601) in private `SharedPreferences` (`frmln_c2pa`). Sign with `StrongBoxSigner.createSigner(SigningAlgorithm.ES256, chain, StrongBoxSigner.Config(alias), timestampUrl)` or `KeyStoreSigner.createSigner(SigningAlgorithm.ES256, chain, alias, timestampUrl)`. Guarantees cryptographic tamper-evidence (any pixel/EXIF modification invalidates the ES256 signature). Offline signing uses a null/no timestamp URL; online signing uses the FRMLN RFC3161 timestamp endpoint (build-configurable) with 1 request attempt. UI displays `StrongBox Local` or `KeyStore Local` — never misrepresented as CA-verified.
- **Key lifecycle:** Reuse stored key while the certificate is present, not expired, and has more than **10 days** remaining; otherwise generate a fresh key + cert, install the new signer pool, and retire/delete the old alias after in-flight signings finish. Startup cleanup removes stale candidate keys not referenced by stored preferences. `getStatus()` returns `null`/`Unsigned` when no key or certificate exists or the cert is expired.
- **Tier 2 — Attested CA-Backed Signing (Public Trust Path):** Generate a StrongBox-backed EC P-256 key with an attestation challenge (32 random bytes) and build a PKCS#10 CSR (subject `CN=FRMLN <versionName>`). Bundle the CSR, the Android Key Attestation certificate chain, and `Build.VERSION.SECURITY_PATCH` (warn and continue when absent; flag devices with security patch older than 90 days). The FRMLN attestation backend validates (a) Google hardware attestation root, (b) StrongBox security level, (c) the APK release signing certificate SHA-256 digest (plus optional Play Integrity token when configured), then issues a short-lived leaf certificate chain (≤ 90 days) chained to a recognized C2PA Trust List CA. Client-side checks on the returned chain: leaf certificate public key must equal the generated key; X.509 validity must pass (`checkValidity()`); rejection leaves Tier 1 active. Network timeout is **20 s**; enrollment is attempted once per app session when connectivity is validated (`NET_CAPABILITY_INTERNET` + `NET_CAPABILITY_VALIDATED`), and stored credentials are restored on startup with a bounded wait (5 s). UI displays `C2PA Verified`.
- **Precedence:** If Tier 2 credentials exist and are valid (> 10 days remaining, not expired), sign with the attested signer; otherwise use Tier 1; if no keystore key/cert can be created at all, publish unsigned and surface `Unsigned`.

### 6.3 Signing Summary

| Layer | Artifact | Key / Authority | Storage & CI | Verification Outcome |
|---|---|---|---|---|
| **App Binary (Direct)** | `frmln-release.apk` | PKCS12 RSA-4096 (`../_keys/frmln-release.jks`, alias `frmln-release`) | Local gitignored `keystore.properties` or CI secrets (`FRMLN_KEYSTORE_PATH`, `FRMLN_STORE_PASSWORD`, `FRMLN_KEY_ALIAS`, `FRMLN_KEY_PASSWORD`; base64 keystore secret `FRMLN_KEYSTORE_BASE64` decoded in CI) | APK v2/v3 verified ownership & seamless updates for `com.frmln.camera` |
| **App Binary (Play Store)** | `frmln-release.aab` | Same keystore as **Upload Key** | Play App Signing manages distribution key | Play verifies upload key on every release |
| **Photos (Tier 1 — Local)** | `.jpg` and `.dng` | On-device ES256 StrongBox / Keystore key + local self-signed cert | `AndroidKeyStore` + private `SharedPreferences` (`frmln_c2pa`) | Tamper-evident C2PA chain; labeled `StrongBox Local` / `KeyStore Local` |
| **Photos (Tier 2 — Public CA)** | `.jpg` and `.dng` | StrongBox ES256 key + Key Attestation CSR -> C2PA Trust List CA | Short-lived leaf cert (≤ 90 days) from FRMLN attestation backend | Publicly trusted green check (`C2PA Verified`) in external verifiers |

---

## 7. Error Handling & OEM Quirk Matrix

| Failure Mode | Detection | Recovery / User Feedback |
|---|---|---|
| Device lacks `CAPABILITIES_RAW` | `CameraCapabilityProbe` at startup | Non-crashing capability banner (`RAW unsupported on this device`); disable shutter and show capability info; never crash |
| RAW advertised but returned layout is not 16-bit 1-plane `RAW_SENSOR` | Handoff validator before spool copy | Close `Image` in `finally`; fail capture with `ErrorRed` diagnostic ("Unsupported RAW layout: format/plane/stride"); never write a corrupt `.dng` |
| `STATISTICS_LENS_SHADING_CORRECTION_MAP` null or invalid gain | `RawMetadataExtractor` | Substitute 1x1 identity gain map `[1, 1, 1, 1]`; mark diagnostic chip |
| `SENSOR_NEUTRAL_COLOR_POINT` missing | `RawMetadataExtractor` | Reciprocal `COLOR_CORRECTION_GAINS` per §9.4, then unit fallback |
| `SENSOR_COLOR_TRANSFORM*` / `CALIBRATION_TRANSFORM*` missing | `ColorMatrixSolver` | Use forward matrix if available -> single-illuminant -> default sRGB chain; set `uncalibrated` and log |
| Precapture AE/AF lock timeout | 1500 ms deadline on `CaptureSession` callback | Proceed with immediate `TEMPLATE_STILL_CAPTURE` using current AE/AF state |
| Shutter speed / ISO not exactly representable | Quantize requested value to nearest supported step inside `SENSOR_INFO_EXPOSURE_TIME_RANGE` / `SENSOR_INFO_SENSITIVITY_RANGE` | Snap UI tile to the quantized value and mark boundary haptic; never send an out-of-range request |
| Manual focus calibration `UNCALIBRATED` | `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` | Map normalized slider `[0, 1]` logarithmically to `[0, LENS_INFO_MINIMUM_FOCUS_DISTANCE]`; `0 diopters = infinity`; fallback 0 when `MINIMUM_FOCUS_DISTANCE` missing |
| Single fixed aperture | `LENS_INFO_AVAILABLE_APERTURES` length ≤ 1 or null | Hide `AP` chip; do not send `LENS_APERTURE` |
| Preview size unsupported (`IllegalArgumentException` from `createCaptureSession`/surface config) | `CameraSessionController` on surface setup | Walk ordered candidate list (`1920x1080`, `1280x720`, best-fit to display aspect ≤ sensor resolution), retry session once, then surface `ErrorRed` |
| Camera disconnected or `CameraDevice` error | `StateCallback.onDisconnected/onError`, `CameraAccessException` | Release session/`ImageReader`, retry camera open with bounded exponential backoff (`1s -> 2s -> 4s -> 8s`) on transient eviction, then mark pipeline `ERROR` and show `ErrorRed` banner with manual retry; re-probe on `onResume` |
| Camera in use / access denied | `CameraAccessException.CAMERA_IN_USE` / `MAX_CAMERAS_IN_USE` / `SecurityException` | On transient in-use/eviction apply bounded exponential backoff (`1s -> 2s -> 4s -> 8s`); on revoked permission show banner ("Camera busy or permission revoked"), keep app responsive, and re-request `CAMERA` |
| OEM multi-lens or hidden physical RAW IDs | `CameraCapabilityProbe` rear enumeration | Enumerate `cameraIdList` and physical rear cameras, filter duplicate/non-RAW sub-cameras on OEMs that expose conflicting physical IDs, and safely probe extended vendor numeric IDs (`52, 54, 56, 58` on Samsung) under `try/catch`; deduplicate by physical lens |
| WebGPU Dawn async callbacks stall (`popErrorScope` / `mapAsync`) | Dedicated WebGPU thread awaiting Dawn futures | Push/pop all three Dawn error scopes (`Validation`, `OutOfMemory`, `Internal`) symmetrically and pump `GPUInstance.processEvents()` in a short `200 µs` park loop until completion with a hard timeout; on timeout transition to `GpuState.Unavailable` |
| Abnormal `SENSOR_NEUTRAL_COLOR_POINT` or non-unity `CONTROL_POST_RAW_SENSITIVITY_BOOST` | `RawMetadataExtractor` / `ColorMatrixSolver` | Run a lightweight raw-mosaic sanity check when `min(neutral) > 0.8 * max(neutral)` and flag `uncalibrated` if inconsistent; fold `log2(postRawBoost / 100)` and DNG `BaselineExposure` (TIFF tag `50730`) cleanly into linear exposure push without double-applying |
| RAW buffer vs active-array dimension mismatch or truncated spool | `RawFrameSpool` / `DngWriter` pre-sign check | Log dimension mismatch warning while streaming valid `RAW_SENSOR` dimensions; verify exact spool byte count and digest before C2PA signing — never sign a truncated DNG (publish unsigned + diagnostic) |
| Landscape capture under portrait-locked UI | `OrientationEventListener` with hysteresis | Combine physical device rotation (`0°/90°/180°/270°`) with `SENSOR_ORIENTATION` so EXIF and DNG `Orientation` tags match actual horizon |
| Volume/camera key repeats | `KeyEvent.getRepeatCount() > 0` | Ignore repeats; consume key down/up so media volume never changes |
| `onNewIntent(STILL_IMAGE_CAMERA)` while already open | `MainActivity.onNewIntent` | Resume viewfinder and ignore if a capture is mid-flight |
| GPU self-test failure / shader validation error | `pushErrorScope`/`popErrorScope`, checksum mismatch, Dawn exception | Disable GPU JPEG develop for the session; save `.dng` only; display driver diagnostic badge (`ErrorRed`) |
| GPU device lost | `GPUDevice.lost` future resolves | Cancel in-flight develop, release device, re-run self-test; if it fails again, DNG-only mode |
| `ComponentCallbacks2.TRIM_MEMORY_*` / `onLowMemory` | Application memory callback | Release transient GPU staging buffers, thumbnail bitmap cache (retain on-disk LUTs), trim preview buffers; keep capture spool on disk |
| Capture spool / postprocess failure | IO exception or 3 failed develop attempts | Retry from spool up to 2 times; after 3rd failure keep `.dng` and surface `ErrorRed` toast ("JPEG develop failed — RAW saved"); delete spool |
| Stale `IS_PENDING` MediaStore rows | Startup MediaStore sweep | Delete rows owned by `com.frmln.camera` older than 24 h with `IS_PENDING = 1`; clean spool dir concurrently |
| StrongBox unavailable on device | `StrongBoxUnavailableException` | Fall back transparently to `KeyStoreSigner` (`KeyStore Local`) |
| C2PA enrollment network failure / timeout (20 s) | Request timeout / no validated network / HTTP error | Keep Tier 1 local signing active; retry enrollment once next session; badge stays `StrongBox Local`/`KeyStore Local` |
| C2PA certificate rejected | Leaf public key mismatch, `CertificateExpiredException`, `NotYetValid` | Discard candidate key + cert, retire alias, regenerate local key; never use a rejected chain |
| OEM market/model naming mismatch | `Build.MODEL` inconsistent across OEMs (e.g. `ro.vendor.oplus.market.name`, `ro.vivo.market.name`, `ro.product.marketname`, `ro.config.marketing_name`, `ro.vendor.product.display`, `ro.config.devicename`, `ro.product.vendor.model`) | Resolve marketing model via read-only system-property lookup in that order, fallback `Build.MODEL`; used only for display/EXIF/C2PA metadata, never for feature gating |
| OEM builds report odd focal length / sensor physical size | `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` empty or `SENSOR_INFO_PHYSICAL_SIZE` non-positive | Compute 35 mm equivalent from focal length × 43.27 / sensor diagonal; if inputs invalid, omit equivalent and show raw focal length only |
| Frequent back-to-back frames / `ImageReader` buffer stall | `acquireLatestImage()`/listener latency, `maxImages = 2` | Close every acquired image immediately after handoff; drop preview frames while GPU busy; if RAW images back up, fail current capture cleanly and restore preview |
| Thermal / low-memory pressure | `PowerManager` thermal status (API 29+) / `onTrimMemory` | Surface warning chip; increase preview frame skipping; reduce band output queue to 1; never block UI |
| RAW-Only mode while GPU unavailable/self-test failed | `CaptureMode == RAW_ONLY` or `GpuState.Unavailable` | DNG-only path proceeds unchanged (no GPU/JPEG job); shutter stays enabled; diagnostic remains informational, never an error wall |
| Invalid User `.cube` import (bad size not in `{17,33,65}`, 1D LUT, truncated/missing data, non-finite values, non-increasing domain, >16 MiB, >8 stored LUTs) | `CubeLutParser` on IO dispatcher before any commit | Reject atomically; show `ErrorRed` message naming the failed rule; existing active LUT and intensity remain untouched; no partial file left in `filesDir/luts/` |
| Active User LUT missing/corrupt on load or LUT stage GPU failure | Loader checksum/size validation or GPU error scope | Disable User LUT stage for the session, fall back to base look, show `AccentAmber` diagnostic; captures still succeed |
| User LUT storage write/delete failure | IO exception during atomic temp->rename or delete | Keep previous active LUT/metadata, surface `ErrorRed` snackbar, clean temp file in `finally` |
| Aperture assist cannot prevent over/under-exposure | `N_req > N_smallest` (overexposure at base ISO) or computed ISO exceeds `S_max` after selecting a stop | Clamp to smallest aperture / max ISO, show `AccentAmber` exposure-bound warning on `AP` chip and `EV` tile; never send out-of-range `LENS_APERTURE`/`SENSOR_SENSITIVITY` |
| Fixed aperture device or `LENS_INFO_AVAILABLE_APERTURES` empty/single | `CameraCapabilityProbe` | Disable `ApertureAdvisor`; hide/mute `AP` utility slot and aperture chip; never send `LENS_APERTURE` |
| Deck layout or PresetStore persistence corrupt | JSON decode failure on startup | Reset deck to documented defaults / presets to built-in list; log diagnostic; preserve user LUTs and C2PA state |
| Viewfinder gesture cancelled or conflicts with edge/system gesture | Pointer cancel, distance/velocity below threshold, or start outside valid zone | Abort gesture with no ratio change/sheet; tap under slop remains AF/AE; system back/gesture never blocked |
| AEB or Intervalometer interrupted (app background, camera disconnect, capture error) | `onPause`, `StateCallback.onError`, `CaptureEvent.Error` | Abort remaining frames/shots, keep already-published captures and spools, clear armed state, show notice on return; Intervalometer never runs in background |
| Attempt to arm AEB and Intervalometer together | `MultiFrameController` / reducer | Mutually exclusive: arming one disarms the other; invalid combined state rejected with light haptic |

---

## 8. End-to-End Acceptance Traceability

| Requirement | Primary Verification |
|---|---|
| FR-01, 4.3 | Instrumented capture on physical device: `.dng` opens in Darktable + Lightroom; tag read-back asserts matrices/neutral/crop; orientation matches sensor rotation |
| FR-02, FR-03 | Unit tests on request builders (`CameraRequestBuilderTest`, `ManualFocusMapperTest`, `MeteringCoordinateMapperTest`) + on-device manual exposure bracket and tap AF/meter check |
| FR-04, FR-05, FR-06 | `BandedDevelopEngineTest` (seam-free band stitching on synthetic mosaic), `FramelineRatioTest` (even-pixel crops for all 6 ratios), visual A/B against preview look |
| FR-07 | Key event unit tests (repeat ignored, media volume untouched) + on-device audio latency check `< 20 ms` |
| FR-08, 4.4 | `ExifApp1GuardTest` (payload 65,533 accepted, overflow drops optional tags, preserved segment bytes identical), `FilmRollRepositoryTest` |
| FR-09, 6.2 | `ProvenanceSignerTest` (mock signer), on-device verify with `c2pa` CLI/external verifier, badge mapping tests |
| FR-10, 7 | `CameraCapabilityProbeTest` with fake characteristics; fault-injection tests for timeout, missing keys, GPU failure, and spool recovery |
| FR-11, 10.1 | `RawOnlyCaptureTest` / `CapturePolicyTest`: RAW-Only never enqueues develop, publishes DNG only, shares upload pipeline and gallery `DNG` pill; 5-shot burst with 0 JPEG/GPU jobs |
| FR-12, 10.2 | `ViewfinderGestureReducerTest`: horizontal drag detents/wrap/direction, tap-AF preservation, edge-pull thresholds and zones; instrumented sheet open checks |
| FR-13, 10.3 | `DeckLayoutStoreTest` (remap, swap, reset, persistence); `PresetApplyTest` (atomic apply, bounds clamp, Custom invalidation); Compose UI test for long-press picker and Presets sheet |
| FR-14, 9.8, 10.4 | `ExposureControllerTest` (EV_100, 1/3 EV snapping, bounds) and `ApertureAdvisorTest` (open-up/stop-down/boundary/clamp/manual override/fixed aperture) |
| FR-15, 9.7, 10.5 | `CubeLutParserTest` (R-fastest ordering, domains, sizes, malformed/oversize rejection), `TetrahedralLutTest` (neutral-axis/000→111 exactness, branch continuity, affine exactness), `GpuSelfTest` LUT vectors, end-to-end JPEG checks at 0/50/100% intensity + C2PA manifest params |
| FR-16, 10.6 | `PreviewOverlayMathTest` + `GpuSelfTest` Sobel/zebra vectors; byte-identical DNG/JPEG with overlays on/off; overlay timing `< 2 ms` at 1080p |
| FR-17, 10.7 | `MultiFrameControllerTest` (AEB offset/clamp/cancel per P/S/M), `IntervalometerTest` (fake-clock drift correction, busy shift, cancel, mutual exclusion); on-device 10-shot 5 s schedule jitter ≤ 50 ms |
| §9 | `DemosaicKernelTest` (exact `/16` flat-field/CFA cases), lens-shading bilinear sampling tests, `ColorMatrixSolverTest` (neutrality, matrix chain), `GuidedFilterTest` (flat invariance, edge preservation, halo), sRGB OETF/EOTF vector tests |
| NFR | Startup self-test `< 250 ms`, 12 MP develop `< 800 ms`, 5-shot burst with 0 stalls/OOMs, memory measurement on 50 MP device |

---

## 9. Mathematical & Physics Pipeline Specification

This section is **normative**. Shader math evaluates in IEEE-754 binary32 unless noted; `ColorMatrixSolver` performs linear algebra in float64 and uploads float32 uniforms. Matrices are row-major and multiply column vectors (`y = M · x`). Each subsection names its implementing module(s); `IMPLEMENTATION_PLAN.md` carries the build-level wiring and unit-test gates.

### 9.1 Linear Energy Normalization (`develop.wgsl` — Stage 1)

- Validate one RAW16 plane, pixel stride 2, row bounds and byte order. Strip padding when spooling the full DNG image. For development only, map the pre-correction rectangle from `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` into the delivered buffer. Account for any origin already removed by the stream. Reject inconsistent bounds. Never apply an offset twice.
- Resolve the full sensor coordinate `(X,Y)` before crop, band offset or orientation. Site `c = 2·(Y mod 2) + X mod 2` indexes both the arrangement string and the four black levels in CFA order. Zero is valid. Prefer finite nonnegative `CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL` (four entries) and valid `SENSOR_DYNAMIC_WHITE_LEVEL` independently, otherwise use `SENSOR_BLACK_LEVEL_PATTERN` and `SENSOR_INFO_WHITE_LEVEL`. Retry static levels if any `W ≤ B_c`. If unresolved, keep the DNG and disable JPEG for this frame.
- `x_lin = (f32(p) − B_c)/(W − B_c)`. Record `p ≥ W` separately for saturation statistics. Preserve negative read noise and values above one through demosaic and chroma filtering. Signed half-float storage is allowed within range. Never subtract unsigned integers. A seeded two-million-sample dark frame (64 DN pedestal, 4 DN standard deviation, white 4095) measured mean −1.795e−7 versus +3.944e−4 after flooring.

### 9.2 4-Channel Bilinear Lens Shading (`develop.wgsl` — Stage 2)

- **Map acquisition:** Requests set `STATISTICS_LENS_SHADING_MAP_MODE = STATISTICS_LENS_SHADING_MAP_MODE_ON`; `CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP` yields a 4-channel grid of dimensions `W_g = getColumnCount()`, `H_g = getRowCount()` in channel order `[R, Ge, Go, B]` (map gain layout row-major over `v`, then `u`).
- **CFA channel selection at raw site `(x, y)`:**
  - `R` site -> channel `0` (`R`)
  - `G` site on an even sensor row -> channel `1` (`Ge`)
  - `G` site on an odd sensor row -> channel `2` (`Go`)
  - `B` site -> channel `3` (`B`)
  This mapping holds for every CFA arrangement once the site's color identity is resolved in §9.1; it preserves separate shading calibration for the two green sites.
- **Grid coordinates** use the entire calibrated active pixel rectangle in sensor coordinates, independent of the digital crop. Register its origin against the pre-correction RAW window. A singleton dimension has coordinate zero. In the equations below `x,y` are sensor positions, `W_pre,H_pre` are the registered map extent:
  $$u = \operatorname{clamp}\!\left(\frac{x - x_{\text{act}}}{W_{\text{pre}} - 1},\, 0,\, 1\right),\qquad v = \operatorname{clamp}\!\left(\frac{y - y_{\text{act}}}{H_{\text{pre}} - 1},\, 0,\, 1\right)$$
  $$gx = \operatorname{clamp}\!\left(u\,(W_g - 1),\, 0,\, W_g - 1\right),\qquad gy = \operatorname{clamp}\!\left(v\,(H_g - 1),\, 0,\, H_g - 1\right)$$
- **Bilinear gain sample:** Let `i0 = floor(gx)`, `j0 = floor(gy)`, `i1 = min(i0 + 1, W_g - 1)`, `j1 = min(j0 + 1, H_g - 1)`, `fx = gx - i0`, `fy = gy - j0`. With `G[ch][row][col]` the stored gain:
  $$g_c(u,v) = (1-f_y)\big[(1-f_x)\,G_c[j_0,i_0] + f_x\,G_c[j_0,i_1]\big] + f_y\big[(1-f_x)\,G_c[j_1,i_0] + f_x\,G_c[j_1,i_1]\big]$$
- **Application (pre-demosaic, per raw sample):**
  $$x_{\text{flat}}(x, y) = x_{\text{lin}}(x, y)\cdot g_c(u, v)$$
  Gains are applied as supplied (never inverted, never re-normalized). Output is not clamped above `1.0` so highlights remain in float headroom.
- **Fallback:** missing, empty or nonfinite grid or any gain below 1 → identity plus diagnostic. Use the residual map supplied with the still result even if the sensor applies some correction. Never reuse stale preview gains.

### 9.3 5×5 Malvar-He-Cutler Bayer Demosaic (`develop.wgsl` — Stage 3)

All kernels are 5×5, laid out top-to-bottom (`r = -2..+2`) and left-to-right (`c = -2..+2`), stored as exact integer numerators `K` with a common divisor of `16` (so every weight is dyadic). Output value at site `(x, y)`:

$$\hat{v}(x,y) = \frac{1}{16}\sum_{r=-2}^{2}\sum_{c=-2}^{2} K[r, c]\; x_{\text{flat}}(x+c,\, y+r)$$

**Exact `/16` kernels:**

`K_G_at_RB` — missing Green at an R or B site (`alpha = 1/2`, center tap `8/16`):
```text
[[ 0,  0, -2,  0,  0],
 [ 0,  0,  4,  0,  0],
 [-2,  4,  8,  4, -2],
 [ 0,  0,  4,  0,  0],
 [ 0,  0, -2,  0,  0]]
```

`K_RB_at_G_h` — missing R or B at a G site when that missing color's samples are the horizontal neighbors in the same row (`beta = 5/8`, center tap `10/16`):
```text
[[ 0,  0,  1,  0,  0],
 [ 0, -2,  0, -2,  0],
 [-2,  8, 10,  8, -2],
 [ 0, -2,  0, -2,  0],
 [ 0,  0,  1,  0,  0]]
```

`K_RB_at_G_v` — the transpose of `K_RB_at_G_h`, used for the missing chroma color whose samples lie vertically in the same column.

`K_R_at_B_or_B_at_R` — missing R at a B site or missing B at an R site (`gamma = 3/4`, center tap `12/16`):
```text
[[ 0,  0, -3,  0,  0],
 [ 0,  4,  0,  4,  0],
 [-3,  0, 12,  0, -3],
 [ 0,  4,  0,  4,  0],
 [ 0,  0, -3,  0,  0]]
```

**Runtime kernel selection:**
- Site color `R`: output `R = x_flat(x,y)`; `G = K_G_at_RB * x_flat`; `B = K_R_at_B_or_B_at_R * x_flat`.
- Site color `B`: output `B = x_flat(x,y)`; `G = K_G_at_RB * x_flat`; `R = K_R_at_B_or_B_at_R * x_flat`.
- Site color `G`: output `G = x_flat(x,y)`; for each missing chroma color (`R` or `B`): use `K_RB_at_G_h` if that color occupies horizontal neighbors on the site's row, otherwise `K_RB_at_G_v` (vertical neighbors in the site's column). Equivalently: at a G site in an R row, `R` uses `_h` and `B` uses `_v`; at a G site in a B row, `B` uses `_h` and `R` uses `_v`.

**Boundaries, clipping, halo:**
- Reflect at the physical boundaries without repeating the endpoint (`−1 → 1`, `width → width−2`), preserving CFA phase. Require at least two sites per dimension. Keep signed output. At internal strip boundaries always read real neighboring rows.
- Check each channel independently on constant color and affine ramps in the valid interior. The kernels have unit desired-color DC response, zero other-color DC response and zero first moments. Reflection preserves constants but changes ramp slope at the perimeter.
- **Strip halo:** Every output pixel's 5×5 support spans rows `y-2..y+2`, so each develop band needs 2 input rows above and 2 below (`bandRows = 64` -> 68 raw rows before spatial expansion). The full pipeline's fused spatial halo is defined in §9.6.

### 9.4 DNG Dual-Illuminant Calibration (`ColorMatrixSolver.kt` + `develop.wgsl` — Stages 4–5)

**Neutral and temperature.** Reject invalid rationals and nonpositive or nonfinite neutrals. Fallback `n = (1/R, 2/(Ge+Go), 1/B)` from valid correction gains, then `(1,1,1)` with a diagnostic. When `min(n) > 0.8 * max(n)`, run a lightweight raw-mosaic channel sanity check to catch inverted/placeholder HAL neutral points and mark `uncalibrated` if inconsistent. Set `w = n/max(n)`. This fixes the exposure convention at the first neutral channel to saturate. `AB = I` for these Camera2 fixtures. Missing `CC` defaults to identity.

For trial temperature `T`, set `g = clamp((1/T − 1/T2)/(1/T1 − 1/T2),0,1)`. Blend each available pair `M = g M1 + (1−g) M2` for color (`CM`), calibration (`CC`) and forward (`FM`) matrices separately. For one complete profile or equal temperatures use that profile directly. Never synthesize a pair from mismatched endpoints.

1. Form `C = AB·CC·CM` and `s = inverse(C)·w`. Convert `s = (X,Y,Z)` to CIE 1960 `uv = (4X,6Y)/(X+15Y+3Z)`. Require positive finite denominators.
2. Project to the nearest point in squared uv distance on the [Krystek approximate locus](https://onlinelibrary.wiley.com/doi/10.1002/col.5080100109), using 48 bisection steps on the derivative of squared distance (avoids cancellation on off-locus neutrals) over 2000–10000 K. With `t` in kelvin:
   `u(t)=(0.860117757+1.54118254e−4 t+1.28641212e−7 t²)/(1+8.42420235e−4 t+7.08145163e−7 t²)`,
   `v(t)=(0.317398726+4.22806245e−5 t+4.20481691e−8 t²)/(1−2.89741816e−5 t+1.61456053e−7 t²)`.
3. Bisect `nearestK(s(T)) − T` on the same bracket. Positive residual raises the lower bound. Stop at absolute residual below 1e−8 K or reject after 48 iterations. Clamp the blend weight only. Recompute matrices at the accepted temperature. On singular, nonfinite or unconverged solutions try a valid single profile, then assume white-balanced linear sRGB (`inverse(M)·diag(1/w)` to ProPhoto) and flag `uncalibrated`. Synthetic convergence measures numerical consistency, not absolute CCT accuracy for real spectra.

**Highlight policy.** Before either branch, for signed demosaiced `p`, define `smooth(z)=a²(3−2a)`, `a=clamp(z,0,1)`. Set `h=smooth((max(p)−0.98)/0.02)·smooth((min_i(p_i/w_i)−0.95)/0.05)`, `p' = p − h·max(p−w,0)` componentwise. This smoothly limits excess only when all channels approach their neutral thresholds. For `p=min(Lw,1)` it restores `w` at `L≥1` and preserves lower neutrals. A single clipped channel in a colored subject cannot uniquely determine lost color. This rendering policy is separate from DNG calibration.

**Choose one transform** ([DNG 1.6, pp. 85–88](https://helpx.adobe.com/content/dam/help/en/photoshop/pdf/dng_spec_1_6_0_0.pdf)).

- **A, valid forward profile.** Set `J=inverse(AB·CC)`, `r=J·w`, `D=diag(1/r)` for positive finite `r`. Reconcile the profile white with the working white via `F=diag(W50/(FM·1))·FM` for positive finite row sums (division componentwise). Reject invalid profiles. `XYZ50=F·D·J·p'`. Do not rescale `r` again. Doing so multiplies neutral luminance by `max(r)`. No additional Bradford or independent WB stage.
- **B, no usable forward profile.** `B=inverse(C)`, `s=B·w`, `Y_s=s.y>0`, `W_s=s/Y_s`. Then `XYZ50=CAT(W_s,W50)·B·p'/Y_s`. No reciprocal channel gains here. Keep the measured white for adaptation even when the temperature blend reaches an endpoint.
- Compose the selected linear matrix with `X` below into `cameraToProPhoto`. Upload `w` separately for the guard. Preserve original DNG tags. In WGSL upload matrix columns explicitly or dot three aligned rows with the input vector.

**Working constants.** Use [Lindbloom's RGB/XYZ convention](http://www.brucelindbloom.com/Eqn_RGB_XYZ_Matrix.html), `W50=(0.96422,1,0.82521)`, `W65=(0.95047,1,1.08883)`. The [Camera2 CTS converter](https://android.googlesource.com/platform/cts/+/master/tests/camera/src/android/hardware/camera2/cts/rs/RawConverter.java) uses `(0.9642,1,0.8249)`. Keep that white confined to comparison fixtures. [Bradford adaptation](http://www.brucelindbloom.com/Eqn_ChromAdapt.html) uses `CAT(a,b)=inverse(A)·diag((A·b)/(A·a))·A`.

For each primary `(x,y)` place `(x,y,1−x−y)` in a column of `U`. Scale `RGBtoXYZ=U·diag(inverse(U)·W)`. Build `P` from ProPhoto `(.7347,.2653),(.1596,.8404),(.0366,.0001)` at W50 and `S` from sRGB `(.64,.33),(.30,.60),(.15,.06)` at W65. Use unrounded derivations internally. `X·W50=1` and `M·1=1`. Only the RGB-to-RGB matrix requires unit row sums.

```text
A = [ 0.8951   0.2664  -0.1614
     -0.7502   1.7135   0.0367
      0.0389  -0.0685   1.0296 ]
X = inverse(P)
  = [ 1.345943300939 -0.255607509317 -0.051111765871
     -0.544598869459  1.508167317721  0.020535141587
      0               0               1.211812750694 ]
M = inverse(S) · CAT(W50,W65) · P
  = [ 2.034075867985 -0.727334152855 -0.306741715130
     -0.228813164157  1.231730129597 -0.002916965440
     -0.008569786075 -0.153286653566  1.161856439640 ]
```

### 9.5 Noise-Profile Chroma Denoise (`spatial.wgsl`)

Read `SENSOR_NOISE_PROFILE` in CFA order. Camera2 uses normalized signal units. For each finite pair use `S=max(S,0)`, `O=max(O,1e−8)`. Substitute `(0.0001,0.00001)` for malformed pairs. For a separately declared black-subtracted DN model only, divide slope by `W−B_c` and intercept by `(W−B_c)²`. Use the arithmetic mean of four valid or substituted pairs as a range-weight heuristic, not a calibrated post-matrix covariance.

Let `l=P[1,:]=(0.288040237862,0.711874097236,0.000085664902)`, `Y=l·rgb`. Use orthonormal rows `u=normalize(l)`, `v=normalize(u×1)`, `u×v` for `Q`. `Q·rgb=(Y/length(l),C1,C2)` preserves energy, with inverse `transpose(Q)`. Retain the original `Y` separately. For each chroma row `j` filter `z_j=C_j−Y·sum(Q_j)` so a neutral ramp has zero residual.

For a 5×5 window centered at `p`, `σ=sqrt(S·max(Y_p,0)+O)`, `a=min(0.85,8σ)`, `w_i=exp(−distance²/4.5 − (Y_i−Y_p)²/(2·(8σ)²))`. Include the center. Add `a·(sum(w_i z_i)/sum(w_i)−z_p)` to each original chroma coordinate. Leave the first coordinate unchanged, then invert. Use signed f32 through this calculation.

### 9.6 Edge-Preserving Guided Filter & Base/Detail Tone Layers (`spatial.wgsl`)

- `I=log2(max(Y,1e−4))`. Use the full-resolution [guided filter](https://arxiv.org/pdf/1505.00996) with `r=clamp(round(min(width,height)/512),2,4)`. `box` averages a square of side `2r+1` with replicated physical edges, separable horizontal and vertical f32 sums. Keep moments and coefficients in f32.
- `μ=box(I)`, `var=max(box(I²)−μ²,0)`, `a=var/(var+0.01)`, `b=(1−a)μ`, `q=box(a)·I+box(b)`, `d=I−q`. Two successive averages need `2r` rows per side. Chroma and guidance run in parallel on the same demosaiced input. Total RAW halo `2+max(2,2r)`. Discard halos after filtering.
- Sample finite positive working Y on one frame-global 16-pixel grid before rendering. Use nearest-rank percentiles 5, 50, 99.5, defaults `(0.01,0.18,0.9)` below 1000 samples. Log-floor as above to produce `lo,mid,hi`. Freeze these for every band.
- Define `R(v,h)=v²/(h+v)` for nonnegative `v`. Compute `Δ=0.25 R(max(mid−q,0),max(0.25,mid−lo)) − 0.5 R(max(q−mid,0),max(0.25,hi−mid)) + 0.15 d`. The two terms lift shadows and compress highlights with zero slope change at the pivot. Multiply reconstructed RGB by `2^Δ` once. This avoids division by dark Y and avoids turning the log floor into visible gray. Bypass spatial processing with `Δ=0` and original RGB.


### 9.7 Tetrahedral 3D LUT & Grade Pipeline (`CubeLutParser.kt` + `grade.wgsl`)

**Original display transform and offline look generation.** Use one scalar sigmoid and a bounded color direction. The design draws on [filmic RGB](https://docs.darktable.org/usermanual/5.6/en/module-reference/processing-modules/filmic-rgb/) and [AgX](https://github.com/sobotka/AgX) / [AgXc](https://github.com/MrLixm/AgXc) for highlight desaturation and gamut control. The following parameters are FRMLN design choices.

1. `rgb=M·(2^evPush · workingRGB)` in linear sRGB, where `evPush` reconciles `log2(postRawSensitivityBoost / 100.0)` (when `CONTROL_POST_RAW_SENSITIVITY_BOOST != 100`) and DNG `BaselineExposure` (TIFF tag `50730`, when developing standalone `.dng` files) once without double-applying. Keep negative components. Let `y=S[1,:]·rgb` for color and `y=(0.34,0.56,0.10)·rgb` for MONO. Output black for `y≤0`. For `y>0`, `T=1/(1+((1−m)/m)·(0.18/y)^p)` gives `T(0.18)=m`. Evaluate in log space if needed.
2. Define `d=(rgb−y)/max(y,max_i abs(rgb_i−y))`. Sample the built-in signed direction cube at `x=(1+d)/2` with tetrahedral interpolation. Generate each node using `d=2x−1=(r,g,b)` and the recipe below. All clamps without bounds mean [0,1].
3. `displayLinear=T·1 + T(1−T)·D`. Every node satisfies `|D_i|≤1`, preserved by convex interpolation. Each channel lies between `T²` and `2T−T²`. For a fixed positive exposure ray the direction is constant, derivative `1+(1−2T)D_i≥0` with respect to T. Channel differences retain their sign and vanish toward white. This guarantee applies before arbitrary user transforms.

| Look | p | m | Direction D |
|---|---:|---:|---|
| NEUT · Neutral Honest | 1.24 | 0.180 | `0.98d`. Slight primary inset without hue rotation. |
| CHRM · Cool Filmic / Urban Negative | 1.13 | 0.205 | `w=clamp(3(r−g))·clamp(4(g−b))`, `j=clamp(2(g−max(r,b)))`. Use `(0.81+0.15w−0.18j)d + (1−w)(−0.026,0.006,0.033) + j(0.045,−0.025,0.060)`. Warm hues suppress cyan bias, greens soften toward olive/teal. Tint fades with the shoulder. |
| MONO · Silver Monochrome | 1.43 | 0.160 | `D=(0,0,0)`. The warm-weighted panchromatic mixer precedes the steeper toe. |

**Offline workflow.** For each recipe write a deterministic 33³ text Cube with title, unit domain, R-fastest nodes and 17 significant digits, retaining signed outputs. These internal direction tables require the associated scalar shader. Never present them as standalone user grades. Reparse, check count, bounds, neutral and saturated rays, corners, continuity, and identity controls. Record recipe version, curve, mixer, domain and SHA-256 in the catalog. Package f32 tables for integer fetch. Compare decoded assets with the generator and reject drift above 1e−6 per component. Keep the curve outside the cube to preserve HDR headroom.

**[Adobe Cube 1.0](https://kono.phpage.fr/images/a/a1/Adobe-cube-lut-specification-1.0.pdf) parsing contract (`CubeLutParser.kt`).** Validate the format range `2..256` before allocation. The mobile import policy accepts only `17,33,65`. Distinguish unsupported sizes from malformed files. Reject duplicate headers and directives after data.
- Accepted file grammar: newline-separated records; blank lines and `#` comment lines ignored; keyword/value tokens whitespace-separated. Supported keywords: `TITLE "<string>"` (optional, once; sanitize to printable ASCII, trim to ≤ 64 chars, fallback to filename stem), `LUT_3D_SIZE N` (required, exactly once; `N ∈ {17, 33, 65}`), `DOMAIN_MIN r g b` and `DOMAIN_MAX r g b` (optional, once each; default `0 0 0` / `1 1 1`; finite values with `min < max` per channel). `LUT_1D_SIZE` and unknown directives are rejected.
- Data rows: exactly `N^3` rows of three finite floating-point values (`r g b` lattice outputs). Any malformed token, extra/missing row, non-finite value, or input larger than `16 MiB` rejects the **entire** import atomically with a user-visible reason.
- **Ordering (R-fastest):** row index `t` in `[0, N^3)` maps to lattice indices `i = t mod N` (R), `j = (t / N) mod N` (G), `k = t / N^2` (B). Flat memory index is `idx = i + N·j + N^2·k` (equivalent to the dataset line order `r + N*g + N^2*b`).
- **App-scoped storage:** validated lattice is stored as little-endian float32 RGB (`N^3 × 3 × 4` bytes) + JSON metadata (`id`, `title`, `size`, `domainMin`, `domainMax`, `sha256`, `createdAt`, `sourceBytes`) under `context.filesDir/luts/` via temp-file -> atomic rename; max 8 stored LUTs; no SAF URI is persisted. GPU upload converts to a `texture_3d<f32>` of format `rgba32float` (`(r,g,b,1)`), dimensions `N × N × N`, fetched with integer `textureLoad` (no sampler).

**Domain mapping & cell coordinates (per color channel `c ∈ {R,G,B}`):**
$$p = \frac{c_{\text{in}} - \text{DOMAIN\_MIN}}{\text{DOMAIN\_MAX} - \text{DOMAIN\_MIN}},\qquad s = \operatorname{clamp}(p,\ 0,\ 1)\cdot(N-1)$$
$$i_c = \min(\lfloor s \rfloor,\ N-2),\qquad f_c = s - i_c \in [0,1]$$
Values outside the domain clamp to the domain boundary (no extrapolation). Let the eight cell corners be `L[a,b,c] = lattice[i + a, j + b, k + c]` for `a,b,c ∈ {0,1}` and shorthand `c000 = L[0,0,0]`, `c100 = L[1,0,0]`, `c010 = L[0,1,0]`, `c001 = L[0,0,1]`, `c110 = L[1,1,0]`, `c101 = L[1,0,1]`, `c011 = L[0,1,1]`, `c111 = L[1,1,1]`; `fr, fg, fb` are the fractional coordinates for R, G, B.

**6-tetrahedron, 4-fetch interpolation (exact decision tree):**
```text
if fr >= fg:
    if fg >= fb:      // fr >= fg >= fb  (tetra: 000,100,110,111)
        out = c000 + fr*(c100-c000) + fg*(c110-c100) + fb*(c111-c110)
    else if fr >= fb: // fr >= fb > fg   (tetra: 000,100,101,111)
        out = c000 + fr*(c100-c000) + fb*(c101-c100) + fg*(c111-c101)
    else:             // fb > fr >= fg   (tetra: 000,001,101,111)
        out = c000 + fb*(c001-c000) + fr*(c101-c001) + fg*(c111-c101)
else:                 // fr < fg
    if fb >= fg:      // fb >= fg > fr   (tetra: 000,001,011,111)
        out = c000 + fb*(c001-c000) + fg*(c011-c001) + fr*(c111-c011)
    else if fb >= fr: // fg > fb >= fr   (tetra: 000,010,011,111)
        out = c000 + fg*(c010-c000) + fb*(c011-c010) + fr*(c111-c011)
    else:             // fg > fr > fb   (tetra: 000,010,110,111)
        out = c000 + fg*(c010-c000) + fr*(c110-c010) + fb*(c111-c110)
```
- Each branch reads four vertices. With sorted fractions `a≥b≥c`, weights are `(1−a,a−b,b−c,c)`. They sum to one, reproduce affine fields and agree on shared faces.
- When all three fractional coordinates match, only the two diagonal corners contribute. Gray remains gray for a common domain and neutral-preserving diagonal. Unequal channel domains or intentionally tinted tables can change gray. Identity endpoints require corresponding node values.
- **Grade pass order (normative, `grade.wgsl`):**
  1. Apply the §9.6 adjustment once, then exposure push.
  2. Convert ProPhoto to linear sRGB using `M` (§9.4).
  3. Evaluate the selected scalar and direction recipe above.
  4. Use `displayLinear` for the [sRGB transfer](https://www.w3.org/TR/css-color-4/#color-conversion-code).
  5. Exact piecewise sRGB OETF (clamp linear input to `[0,1]` first):
     $$E(c) = \begin{cases} 12.92\,c, & c \le 0.0031308\\[2pt] 1.055\,c^{1/2.4} - 0.055, & c > 0.0031308 \end{cases}$$
     (Inverse EOTF for tests: `c = d / 12.92` for `d ≤ 0.04045`; else `((d + 0.055)/1.055)^{2.4}`.) This exact piecewise transfer is mandatory; a pure `c^{1/2.2}` approximation is not permitted.
  6. Optional active User LUT in the encoded sRGB domain: `e_lut = tetrahedral(e_pre)`; intensity mix with `μ = slider / 100 ∈ [0, 1]`:
     $$e_{\text{out}} = (1 - \mu)\,e_{\text{pre}} + \mu\,e_{\text{lut}}$$
     At `μ = 0` the User LUT stage is an exact no-op; at `μ = 1` the LUT output is used fully. Preview and full-resolution develop use the same lattice, domain, and branch logic.
  7. Output quantization: `code = floor(clamp(e_out, 0, 1) * 255 + 0.5)` into `rgba8unorm`; 256-bin luminance histogram accumulation uses `e_out` before any preview-only overlay (§10.6).
- **C2PA recording:** When `μ > 0` and a User LUT is active, the JPEG manifest `c2pa.adjustedColor` parameters include `frmln.lut` (`title` + lattice SHA-256) and `frmln.lutMix` (`round(μ × 100)`).

### 9.8 Exposure & Variable-Aperture Assist Math (`ExposureController.kt` + `ApertureAdvisor.kt`)

- **APEX exposure value:**
  $$EV_{100} = \log_2\!\left(\frac{N^2}{t}\right) - \log_2\!\left(\frac{ISO}{100}\right)$$
  with f-number `N`, seconds `t` and arithmetic ISO. This is the scene EV implied by the settings. Positive compensation `c` targets `E−c` for metered scene `E`.
  $$\log_2\!\left(\frac{N^2}{t}\right) - \log_2\!\left(\frac{ISO}{100}\right) = E - c$$
- **Detents.** For positive shutter time or ISO, `k=round(3 log2(q/q0))`, `q'=clamp(q0·2^(k/3),min,max)` with `q0=1 s` or ISO 100. Round to integer ns or ISO and clamp again. Use nearest-even for ties. Compensation is additive `k/3` EV. For step `δ=CONTROL_AE_COMPENSATION_STEP>0`, request integer `clamp(round((k/3)/δ),lo,hi)` and display the actual EV. F-numbers scale by `2^(k/6)` ideally. Only request advertised stops.
- **Required f-number for Shutter Priority at base ISO:** In `S` mode, let `S0 = SENSOR_INFO_SENSITIVITY_RANGE.lower` (base ISO), `t` the user's shutter time, `E` the metered scene `EV_100`, and `c` the EV compensation. Solving the exposure equation for `N` at `ISO = S0`:
  $$N_{\text{req}}(t) = \sqrt{\,t \cdot 2^{\,E - c} \cdot \frac{S_0}{100}\,}$$
- **Stop selection over `LENS_INFO_AVAILABLE_APERTURES`:** Sort available stops ascending `A = {N_1 < N_2 < ... < N_m}` (smallest f-number = widest). If `m <= 1`, assist is disabled. With assist in `AUTO`:
  - If `N_req <= N_1`: select `N* = N_1` (open to widest available aperture — low light / fast motion).
  - Else if `N_req <= N_m`: select `N* = min { N_i ∈ A : N_i >= N_req }` (stop down just enough that base-ISO exposure does not overexpose).
  - Else (`N_req > N_m`): select `N* = N_m` (smallest aperture) and flag an overexposure warning; even at base ISO the selected shutter would overexpose (`AccentAmber` on `AP`/`EV`).
- **Auto ISO implied by selection:** From the same exposure equation:
  `S_raw = S0·(N*/N_req)²`. Detect underexposure above `S_max` and overexposure below `S_min` **before** snapping and clamping. At high demand (e.g. ISO >400 at the current stop), open to the widest feasible stop. The smallest f-number satisfying the base-ISO bound already minimizes required ISO. Never force a wider stop that would overexpose at minimum ISO. Use `CONTROL_AE_MODE=OFF` in S, send shutter time and sensitivity together, and send aperture only with multiple stops.
- **Manual override:** The `AP` chip offers `AUTO` plus the raw hardware stops `A`. Selecting a stop stores `manualN`; `ApertureAdvisor` then skips steering and `ExposureController` uses `manualN` (with the same `S_req` equation and warnings). Returning to `AUTO` resumes automatic selection; `P` mode does not send `LENS_APERTURE` (automatic), and `M` mode uses the manual stop only. Fixed-aperture devices never expose `AP` or send `LENS_APERTURE`.
- **Fixtures:** At 1/30 s, E=3, c=0, ISO floor 100, f/1.8 needs ISO 1215 (third-stop request 1270). At 1/2 s and E=12, `N_req=45.254834`, so f/2.8 still overexposes at ISO 100. At fixed shutter and ISO, f/1.4 → f/4 gains `2 log2(4/1.4)=3.029146346` EV. Reversing reduces required ISO by `400/49=8.163265306` before limits.

### 9.9 Verification boundaries and platform sources

Use [Camera2 results](https://developer.android.com/reference/android/hardware/camera2/CaptureResult), [characteristics](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics), [LensShadingMap](https://developer.android.com/reference/android/hardware/camera2/params/LensShadingMap) and [Getreuer's MHC filters](https://www.ipol.im/pub/art/2011/g_mhcd/) for §§9.1–9.3. Use [ICC Bradford coefficients](https://www.color.org/chadtag/) for §9.4.

Binary64 acceptance uses absolute error ≤1e−6 unless stricter below. Check affine interior reconstruction, flat guided fields and identity cubes below 1e−12, zero strip discontinuity, and log-step sides below 0.05 and above 3.95. Generate synthetic camera neutrals at 2500..9000 K every 100 K plus 2856 and 6504 K with nonidentity calibration, then test both paths at `L=0.18,0.5,1,1.5,2` before tone mapping. Retain separate device gates for f32 cancellation, half-float rounding, encoded pixel tolerance, off-locus illuminants, clipped color charts and visual skin/foliage review. Numerical self-consistency alone cannot establish sensor accuracy.

---

## 10. Scope Additions — Behavioral Contracts & Acceptance

This section defines the behavior of the seven v1.3 scope additions. UI details live in `UI_SPEC.md`; module/test wiring lives in `IMPLEMENTATION_PLAN.md`.

### 10.1 RAW-Only (Skip GPU Grade) Toggle — Phase 1
- **Control:** The seam pill capture-format chip (`RAW+JPG` / `RAW-ONLY`) and the Quick Settings `Capture Format` switch both toggle the capture mode; the choice persists across restarts. Default is `RAW+JPG`.
- **Behavior:** In `RAW-ONLY`, pressing the shutter performs the identical single-flight sequence (precapture -> RAW `ImageReader` -> validate -> spool -> `image.close()` -> release lock), DNG streaming (`DngCreator.writeInputStream`), tag patch, DNG C2PA signing, and `MediaStore` publish. Branch B (`BandedDevelopEngine`) is **never** scheduled; no JPEG is produced, no GPU/JPEG resources are acquired, and GPU-unavailable states do not block capture. Metadata/exif naming uses the shared stem with `.dng` only; the film roll displays the item with a `DNG` pill (and AEB suffix when applicable).
- **Transitions:** Toggling during an in-flight capture or pending develop does not cancel or alter queued work; the new mode applies to captures requested after the toggle. RAW-Only is always available, including when the GPU self-test failed (it is the explicit fallback path).
- **Acceptance:** `RawOnlyCaptureTest`: toggling persists; 5 rapid RAW-Only shots produce 5 valid `.dng` files with zero JPEGs and zero `develop`/`spatial`/`grade` dispatches; single-flight lock releases `< 150 ms` per frame; each `.dng` carries patched tags and C2PA signature; toggling back restores paired outputs.

### 10.2 Direct Viewfinder Gestures — Phase 1/2
- **Horizontal ratio drag (Phase 1):** On the viewfinder crop, a drag that begins outside the edge-pull zones and exceeds touch slop with `|dx| >= 12dp` and `|dx| > 1.5·|dy|` enters ratio-scrub mode and suppresses tap-to-focus/metering for that pointer. Accumulate `dx` in `48dp` detents: leftward drag advances forward (`4:3 -> 7:6 -> 1:1 -> 3:2 -> 16:9 -> 2:1`), rightward drag reverses, both wrapping (matching the `Ratio` pill tap wrap). Each detent commits the ratio atomically via `FramelineRatio`, plays the matching `frmln_ratio_*.wav` cue + tick haptic, and animates the frameline brackets with the spring token; release commits the last emitted ratio (no ratio change if no detent crossed).
- **Edge-pull sheets (Phase 1/2):** Left-edge pull: pointer down within `24dp` of the viewfinder viewport's left edge (inside the viewfinder bounds, not the physical screen edge) followed by a rightward drag `>= 64dp` or velocity `>= 600dp/s` opens the Film Roll screen (enabled from Phase 2 when the gallery exists). Right-edge pull: pointer down within `24dp` of the viewport's right edge followed by a leftward drag `>= 64dp` or velocity `>= 600dp/s` opens the Quick Settings drawer (Phase 1). Sheets track the drag interactively and settle with spring; releasing before threshold aborts with no state change.
- **Disambiguation:** Taps below touch slop (`< 8dp` movement) and outside the edge zones remain tap-to-focus/meter; edge-zone drags never step ratios; horizontal viewfinder drags never pan the metering point. A pointer cancel aborts any gesture without changing ratio or opening a sheet. Edge zones are viewport-local to avoid consuming system back/home gestures.
- **Acceptance:** `ViewfinderGestureReducerTest` (detent accumulation, wrap both directions, slop/tap preservation, edge-zone exclusivity, abort); instrumented checks for ratio overlay updates and sheet open with audio cue.

### 10.3 Remappable Modular Deck Cards & Shooting Presets — Phase 2
- **Deck remap:** Long-pressing any modular deck card for `500 ms` (without dragging) opens the `Remap Card` sheet listing the card's native function (if it has one) plus the 7 utility slots: `WB`, `GRID`, `PRESET`, `AP`, `HISTO`, `PEAK`, `ZEBRA`. Selecting an assignment updates the card face immediately with a module-click sound; a slot may appear at most once across the deck (choosing one already assigned to another card swaps the two cards). Defaults: all native cards in place, Row 3 utility cards `WB` and `GRID`. A `Reset deck` action restores defaults. Assignments persist in app-scoped storage (`DeckLayoutStore`).
- **Utility slot semantics:** `WB` opens the light-source/white-balance sheet (AWB CCT, neutral point, readout non-scrubbable); `GRID` toggles the rule-of-thirds 3×3 preview grid; `PRESET` opens the Shooting Presets sheet; `AP` opens aperture-assist/status and manual override when variable aperture exists (muted when fixed aperture); `HISTO` toggles the telemetry histogram; `PEAK` toggles Focus Peaking; `ZEBRA` toggles Highlight Zebras. Toggle slots show an `AccentOrange` active indicator; overlay toggles persist.
- **Built-in shooting presets:** `Slow Shutter — Water` (Mode `S`, SS `1/4 s`, ISO auto base, EV `0`, Look `NEUT`, Ratio `3:2`, Aperture Assist `AUTO`); `Slow Shutter — Light Trails` (Mode `S`, SS `1 s`, ISO `100`, EV `0`, Look `CHRM`, Ratio `16:9`, Aperture Assist `AUTO`); `Action Freeze` (Mode `S`, SS `1/1000 s`, ISO auto, EV `0`, Look `NEUT`, Ratio `3:2`, Aperture Assist `AUTO`); `Street Mono` (Mode `P`, EV `0`, Look `MONO`, Ratio `1:1`); `Neutral Document` (Mode `P`, EV `0`, Look `NEUT`, Ratio `4:3`). Each preset is a coordinated bundle `(mode, ev, shutter, iso, look, ratio, aperturePolicy, overlayToggles)` applied **atomically in one tap** — the reducer commits all fields in a single state transition, clamps shutter/ISO/EV to `CameraCapabilityProbe` bounds while keeping the remaining bundle, seeds auto-managed values according to the target mode, and updates the active request. Manual edits to any bundled field leave the preset highlighted as `Custom` (no preset active). Preset application plays module click + tick haptic; preset selection/active-id may persist but a restart with a custom/unsupported bundle must re-clamp on next apply.
- **Acceptance:** `DeckLayoutStoreTest` (persistence, swap uniqueness, reset, corrupt-file reset), `PresetApplyTest` (atomic fields, bounds clamp, mode transitions, Custom invalidation), Compose tests for long-press sheet and one-tap preset apply; next still request reflects the applied bundle.

### 10.4 Smart Variable-Aperture Assist — Phase 2
- **Scope:** Active only when `LENS_INFO_AVAILABLE_APERTURES` exposes `m > 1` stops. Fixed-aperture devices hide/mute `AP` utilities and never send `LENS_APERTURE`.
- **Rule:** In `S` mode with `AUTO` override, `ExposureController` meters scene `EV_100`, `ApertureAdvisor` evaluates `N_req` and selects `N*` per §9.8: stop down (larger f-number) when slow shutters would overexpose at base ISO (`N_req > N_1`), open to widest `N_1` when `N_req <= N_1` (freezing motion / low light), clamp at `N_m` with an `AccentAmber` warning when even the smallest aperture cannot prevent overexposure, and derive auto ISO `S_req` snapped to 1/3 EV. In `P`, aperture is automatic (key omitted); in `M`, the manual stop is used.
- **Override & indicators:** `AP` chip displays `AP AUTO · f/2.4` while assisting, or `AP · f/2.4` with an orange manual dot when overridden; tapping opens `AUTO` + hardware stops list. Double-tap (or choosing `AUTO`) restores automatic assist. Returning from `M` to `S` starts in `AUTO`. Warnings for exposure bounds appear on `AP`/`EV` tiles and never silently send out-of-range values.
- **Acceptance:** `ExposureControllerTest` (EV_100 equation, 1/3 EV `2^{k/3}` quantization/clamping, ISO computation) and `ApertureAdvisorTest` (`N_req <= N_1` open-up, interior stop-down minimal stop, `N_req > N_m` clamp+warning, exact boundary, m=0/1 disable, manual override bypass, fixed aperture no writes); emulator/unit request assertions verify `LENS_APERTURE` only sent when variable and in S/M.

### 10.5 User `.cube` 3D LUT Import — Phase 2
- **Import flow:** Quick Settings `User LUTs` (and the Look sheet) -> `Import .cube` launches the system `ACTION_OPEN_DOCUMENT` picker with MIME `*/*` and validates extension/content in `CubeLutParser` (per §9.7). Parsing runs on `Dispatchers.IO` with the 16 MiB cap; success shows title, lattice size, and `Use` action; failure shows the exact validation reason and leaves existing LUT/active selection intact. Imported files are stored atomically in `context.filesDir/luts/` (max 8 LUTs); no broad storage permission is requested.
- **Selection & intensity:** The Look sheet lists built-in looks (`NEUT`, `CHRM`, `MONO`) and imported User LUTs (radio selection). Selecting a User LUT activates it as the final grade stage; the `Look Intensity` slider (0%–100%, 1% steps, default 100%, tabular value) sets `μ`; both selection and intensity persist. Deleting the active LUT falls back to no User LUT + base look; deletion requires confirmation and plays `frmln_discard`. A `LUT` suffix indicator on the seam pill (`<base> + LUT`) shows an active User LUT.
- **Rendering & provenance:** `grade.wgsl` evaluates the LUT with the tetrahedral 4-fetch formula in the encoded sRGB domain and blends by `μ`; preview uses the same lattice/domain; the `.dng` is never modified by LUTs; the JPEG C2PA manifest records `frmln.lut` + `frmln.lutMix` per §9.7.
- **Acceptance:** `CubeLutParserTest` (R-fastest ordering with an asymmetric test lattice, `17^3/33^3/65^3` accepted, invalid size/1D/truncated/NaN/domain/bounds/oversize rejected atomically, title sanitization, 8-LUT quota), `TetrahedralLutTest` (identity exactness at `000`/`111` and on the neutral axis; shared-face continuity; affine-LUT exactness vs analytical), `GpuSelfTest` LUT vector, end-to-end JPEG checks at intensity 0/50/100% and C2PA manifest parameter assertions.

### 10.6 Live Manual Assist Overlays — Phase 2
- **Preview-only scope:** Overlays render in the preview compositor after the live look grade and OETF, before display; they are never written to `.dng`, `.jpg`, thumbnails, share files, or histogram statistics. Toggling an overlay never enqueues a develop job and never changes captured file bytes.
- **Focus Peaking:** Enabled when the `PEAK` utility slot is on **and** focus mode is `MF` and GPU preview is active. Compute encoded preview luminance `L = 0.2126 R_enc + 0.7152 G_enc + 0.0722 B_enc`; apply a 3×3 Sobel operator on `L`:
  `gx = [[-1,0,1],[-2,0,2],[-1,0,1]] * L`, `gy = [[-1,-2,-1],[0,0,0],[1,2,1]] * L` (top row first), edge magnitude `m = sqrt(gx² + gy²) / 4` (normalized to `[0,1]` for step edges). Default threshold `τ_pk = 0.10`, full-coverage width `0.20`: coverage `α = clamp((m - τ_pk) / 0.20, 0, 1) · 0.85`. Where `α > 0`, blend the encoded pixel toward International Orange `#FF5A1F` (sRGB `(1.0, 0.35294, 0.12157)`): `out = mix(pixel, #FF5A1F, α)`. In `AF-S` or with `PEAK` off, no peaking is drawn; the `PEAK` chip is muted in `AF-S`.
- **Highlight Zebras:** Enabled whenever the `ZEBRA` utility slot is on, in any focus/mode state, on the display-encoded graded preview. Mask pixel where `max(R_enc, G_enc, B_enc) >= 0.98` (98% normalized display code, i.e. 8-bit code value `>= 250/255 ≈ 0.9804` after quantization; threshold is fixed at `0.98` pre-quantization, inclusive `>=`). Within masked pixels, draw diagonal stripes anchored to preview pixel coordinates: stripe membership `((x + y) mod 8) < 3` (8-px period, 3-px wide, 45° stripes); stripe pixels are blended 85% toward Bone White `#F2F2F0`: `out = mix(pixel, #F2F2F0, 0.85)`; non-stripe masked pixels and all unmasked pixels are unchanged. Threshold unchanged across looks; overlays stack in a fixed order: Focus Peaking is applied first, then Highlight Zebras is applied last with its mask always evaluated on the pre-overlay encoded pixel so clip stripes remain legible, and zebra stripes overwrite the peaking tint where both apply.
- **Performance & acceptance:** Preview overlay pass targets `< 2 ms` at 1080p; `PreviewOverlayMathTest`/`GpuSelfTest` verify Sobel and `>= 0.98` threshold/8-px stripe outputs on synthetic frames; byte-equality check proves DNG/JPEG identical with overlays on/off; UI tests verify PEAK only draws in MF.

### 10.7 Multi-Frame Capture Modes — Phase 3
- **AEB (`-1 / 0 / +1 EV` RAW burst):** Toggle in Quick Settings (`AEB 3-Frame Bracket`). When armed, one shutter press runs three sequential captures through the single-flight coordinator at offsets `{-1, 0, +1}` EV relative to the base exposure, producing three full output sets (each DNG + JPEG in `RAW+JPG`, or three DNGs in `RAW-ONLY`). Base exposure/key rules:
  - `P` (AE ON) uses `baseIndex + round(offset/δ)` only when both ±1 EV targets are exactly representable and in range. Unlock AE for compensation, wait for the matching settled result, and restore the previous state afterward. Otherwise use manual offsets when supported. Report unavailable if neither path is feasible.
  - `S`: scale shutter time `t_offset = t · 2^{offset}`, snapped to `SENSOR_INFO_EXPOSURE_TIME_RANGE`; if clamped, apply any remaining EV to auto ISO; if still outside range, clamp and mark the frame's actual offset (warning chip/diagnostic).
  - `M`: scale shutter `t_offset = t · 2^{offset}` clamped to range; remaining EV applied to ISO within `[S_min, S_max]`; else clamp and record the nominal offset (`-1`, `0`, or `+1`) in the C2PA `frmln.aeb` parameter while logging the achieved actual offset in the capture diagnostic.
  - Run precapture once, hold focus and aperture when supported, and follow the mode-specific AE rules above. Publish each DNG sequentially, scheduling development only for paired output. Record achieved offset as `EV_base−EV_frame` from matching results.
  - Filenames share a base timestamp with suffixes `_AEB-1`, `_AEB0`, `_AEB+1` (e.g., `FRMLN_261229_143502_AEB-1.dng/.jpg`); gallery pairs each suffix stem and shows an `AEB` pill on each tile. A `CANCEL` chip visible during the burst aborts remaining frames and keeps completed frames; a mid-burst error keeps completed frames, reports the failure, and resets to idle. Turning `AEB` off mid-burst stops remaining frames after current. C2PA manifests follow §4.5 with `frmln.aeb` parameter.
- **Intervalometer:** Configuration sheet in Quick Settings: `Interval` integer seconds `1–3600` (default 5 s), `Shots` integer count `1–999` (default 10), `Start` / `Stop`. While armed/running, firing follows `t_n = t0 + n · interval` on `SystemClock.elapsedRealtime()`; each shot executes the full current still pipeline (respecting exposure mode, look, ratio, RAW-Only, User LUT, aperture assist). If the pipeline is busy at `t_n`, the shot fires immediately on the next IDLE and the subsequent schedule is shifted by the observed delay (no overlapping captures, no dropped shots). Status chip shows `INT 5s · 03/10` with countdown ring around the shutter and a `Stop` action; screen stays on (`FLAG_KEEP_SCREEN_ON`). `Stop`, `onPause`/background, screen-off, or camera disconnect cancels the sequence immediately, preserves completed captures, and clears armed state (no background foreground service in v1.3). `AEB` and `Intervalometer` are mutually exclusive: arming one disarms the other; both use the single-flight capture lock.
- **Acceptance:** `MultiFrameControllerTest` (AEB offset math and clamping per P/S/M, filename suffixes, cancel/partial-results, single precapture, RAW-Only compatibility) and `IntervalometerTest` (fake clock: drift-corrected schedule, busy-delay shift, completion progress state, cancel/background, mutual exclusion). On-device verification: AEB bracket exposures within `±0.05 EV` of targets (where hardware permits), 10-shot interval run at 5 s has zero overlaps and ≤ 50 ms jitter.

## Companion editor and deferred development

The camera hands the editor a primary content URI and read access to the available pair. An isolated editor may open a single image, one matching pair, or two to eight compatible Bayer frames. Fused mode uses linear RAW samples and a coarse spatial color transfer from the oriented JPEG. The user can switch sources. Versioned recipes retain controls and the frame configuration by source digest. Undo and redo are session-local.

After crop and rotation, native output bypasses scaling. The 1.5x and 2x passes use edge-directed reconstruction and gated sharpening bounded by the nearest four source texels. A six-tap separable Lanczos kernel supplies the CPU fallback. Export writes a quality-98 JPEG in Pictures/FRMLN, with selected capture metadata and no inherited signature. Only an unchanged JPEG previously exported by the writing app is eligible for replacement. The GPS caption is opt-in and independent of EXIF retention.

Capture spools sensor samples before streaming the DNG. Pending jobs retain the negative, sensor spool, crop, shutter epoch, EXIF, available location, signing claims and packed processing settings. The 500 MiB free-space check protects capture. RAW-only skips the develop queue. Instant, Smart (default, four seconds) and Batch (15 seconds) start after the last flush. Active capture prevents starting another job. Gallery promotion and backgrounding bypass the delay. One worker drains at a time. Interrupted work returns to pending, failed work remains retryable. The foreground service hands timed-out work to recovery.

Low and Medium apply progressively stronger luminance and chroma filtering. Base ISO attenuates both levels. The luminance weighting tapers into highlights, with a positive minimum for enabled modes. Off retains the baseline chroma restoration.
