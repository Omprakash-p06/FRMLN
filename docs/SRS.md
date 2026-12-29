# Software Requirements Specification (SRS) — FRMLN (Frameline)

**Document Version:** 1.2.0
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
- Every capture simultaneously develops a companion film-graded `.jpg` on-device through an original, deterministic **WebGPU compute pipeline** that normalizes sensor hardware differences into linear **ProPhoto RGB** before any creative look executes.
- All controls live on a single-screen **machined modular Jetpack Compose HUD** with 1/3 EV horizontal vernier scrubbing, a 6-step frameline crop ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`), live preview looks, and synthesized mechanical audio/haptics.
- The HUD extends into a tactile instrument: a RAW-Only (Skip GPU Grade) capture switch, direct horizontal viewfinder drag and edge-pull gestures, long-press remappable deck cards, one-tap shooting presets, smart variable-aperture assist, user-imported `.cube` 3D LUTs with an intensity mix control, optional live Focus Peaking and Highlight Zebras, and multi-frame AEB/intervalometer capture.
- Both the application binary (`.apk`/`.aab`) and exported photos (C2PA Content Credentials) are cryptographically signed under FRMLN's own identity.

### 1.3 Scope & Boundaries
- **In Scope:** Rear still photography (`RAW_SENSOR` + companion graded JPEG, plus RAW-Only `.dng`-only capture that bypasses WebGPU JPEG development), full manual/priority exposure control, tap-to-focus/metering, variable aperture with smart assist where hardware supports it, live GPU preview looks, 6-step aspect-ratio framelines, direct viewfinder gesture control (horizontal ratio drag + edge-pull quick settings and film roll), remappable modular deck cards and shooting presets, user `.cube` 3D LUT import/evaluation with intensity control, optional preview Focus Peaking and Highlight Zebras, AEB RAW bracketing and intervalometer capture, `MediaStore` + `FileProvider` film roll, APK/AAB release signing, and C2PA photo provenance signing.
- **Out of Scope (v1.2):** Video recording, front-camera RAW capture, cloud photo sync, social sharing feeds, in-app purchases/subscriptions, multi-frame HDR exposure blending, pixel-shift/super-resolution, cloud LUT sync, background interval capture via foreground services.

### 1.4 Definitions
| Term | Meaning |
|---|---|
| **Active array** | `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` rectangle in raw sensor coordinates; the full 4:3 raw frame FRMLN captures and normalizes. |
| **Frameline crop** | The center crop of the active array selected by the 6-step ratio ladder; applied to the developed JPEG and stored as a non-destructive DNG default-crop hint. |
| **Precapture** | Camera2 AE/AF convergence phase (`CONTROL_AE_PRECAPTURE_TRIGGER = START`) executed before the `TEMPLATE_STILL_CAPTURE` request. |
| **Single-flight** | At most one RAW capture request and one in-flight GPU develop job at any time; the shutter cannot enqueue a second frame until the first is handed off. |
| **Spool** | A file in `context.cacheDir/capture/` holding a copied RAW frame after `Image.close()`, so no `Image` buffer stays open during post-processing. |
| **Look** | One of the three original creative grades: `NEUT`, `CHRM`, `MONO`. |
| **Band** | One horizontal strip of the RAW frame processed by the banded WebGPU pipeline, `bandRows = 64` output rows plus a fused per-side halo of `r + 2` raw rows (2 demosaic rows + spatial box radius `r = clamp(round(min(W,H)/512), 2, 4)`), i.e. at most 76 input rows for `bandRows = 64`. |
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
                STATISTICS_LENS_SHADING_MAP, SENSOR_NEUTRAL_COLOR_POINT,
                SENSOR_COLOR_TRANSFORM1/2, SENSOR_CALIBRATION_TRANSFORM1/2,
                SENSOR_FORWARD_MATRIX1/2, SENSOR_NOISE_PROFILE -> cameraToProPhoto (3x3)
                       |
                       v (Dedicated Single-Thread WebGPU Dispatcher)
                [BandedDevelopEngine: Horizontal Strips (bandRows = 64, fused halo r+2 per side)]
                  Pass 1 (develop.wgsl): Linear Normalization -> 4-Ch Bilinear Lens Shading
                                          -> 5x5 Malvar-He-Cutler Demosaic -> WB -> cameraToProPhoto
                  Pass 2 (spatial.wgsl): Guided Filter on log2 Luma (base/detail) + Noise-Profile Chroma Denoise
                  Pass 3 (grade.wgsl)  : Exposure -> Percentile Filmic -> Base Look LUT -> ProPhoto->sRGB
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
- **Camera2 Inputs:** `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, `SENSOR_BLACK_LEVEL_PATTERN` (4 ints in row-major CFA order `[R, Gr, Gb, B]`), `SENSOR_DYNAMIC_BLACK_LEVEL` (per-row, when non-null and non-zero), `SENSOR_INFO_WHITE_LEVEL`.
- **Bit-depth handling:** The RAW buffer is 16-bit little-endian; the sensor's actual white level is taken from `SENSOR_INFO_WHITE_LEVEL`. Only when that key is missing or non-positive, infer from `SENSOR_INFO_BITS_PER_PIXEL` / `SENSOR_INFO_MAX_ANALOG_SENSITIVITY`-independent defaults: `<= 10 bit -> 1023`, `<= 12 bit -> 4095`, `<= 14 bit -> 16383`, otherwise `65535`.
- **Black level selection:** For row `y`, use `SENSOR_DYNAMIC_BLACK_LEVEL[y]` when the array is present and has a non-zero entry for the row; otherwise use the static `SENSOR_BLACK_LEVEL_PATTERN[c]`. A null pattern falls back to `0`.
- **Math:** For each 16-bit raw pixel sample $p(x, y)$ at CFA channel $c \in \{0, 1, 2, 3\}$ (2×2 position index `(y & 1) * 2 + (x & 1)`), with denominator guard `max(W - B_c, 1)`:
  $$x_{\text{lin}}(x, y) = \operatorname{clamp}\left(\frac{p(x, y) - B_c}{W - B_c},\ 0.0,\ 1.0\right)$$
- **Invariant:** Aligns all 10-bit, 12-bit, and 14-bit sensors onto a physically linear $[0.0, 1.0]$ photon-energy scale. Pixels at or below $B_c$ clamp to exactly `0.0`; pixels at or above $W$ clamp to `1.0` and are counted in the highlight-clipping statistic used by the tone anchor. Canonical formulation and buffer alignment are in §9.1.

### Stage 2 — Per-CFA-Channel Lens Shading Correction
- **Camera2 Inputs:** `CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE = STATISTICS_LENS_SHADING_MAP_MODE_ON` on the preview, precapture, and RAW still requests -> `CaptureResult.STATISTICS_LENS_SHADING_MAP` (`LensShadingMap`, 4 channels `[R, Ge, Go, B]`, dimensions $G_w \times G_h$ from `getColumnCount()` / `getRowCount()`).
- **Math:** Normalize pixel coordinates over the **capture result's** `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` (not the post-correction active array) to $(u, v) \in [0, 1]^2$:
  $$u = \frac{x - \text{active.left}}{W_{pre} - 1},\quad v = \frac{y - \text{active.top}}{H_{pre} - 1}$$
  Sample each channel's gain grid bilinearly with edge clamp:
  $$gx = \operatorname{clamp}(u \cdot (G_w - 1),\ 0,\ G_w - 1),\quad gy = \operatorname{clamp}(v \cdot (G_h - 1),\ 0,\ G_h - 1)$$
  and compute $x_{\text{flat}}(x, y) = x_{\text{lin}}(x, y) \cdot g_c(u, v)$ before demosaicing, where `c` follows the sensor CFA channel for that 2×2 position (`R` -> channel 0, green on even rows / `Ge` -> channel 1, green on odd rows / `Go` -> channel 2, `B` -> channel 3). Gains already represent multiplicative correction factors supplied by the lens-shading calibration; never invert them. Exact bilinear weights and channel selection are in §9.2.
- **Fallback:** If a device omits `STATISTICS_LENS_SHADING_MAP`, or any sampled gain is non-finite or $\le 0$, substitute a $1 \times 1$ identity gain map `[1.0, 1.0, 1.0, 1.0]` and emit a capability diagnostic (shown as a non-blocking info chip in About/Diagnostics).

### Stage 3 — Deterministic Bayer Demosaicing
- **Camera2 Inputs:** `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` (`RGGB = 0`, `GRBG = 1`, `GBRG = 2`, `BGGR = 3`).
- **Algorithm:** 5×5 edge-aware Malvar-He-Cutler linear demosaic in `develop.wgsl`, requiring a 2-row top/bottom overlap halo on each horizontal strip so strip seams are mathematically impossible. The 2×2 channel map `(y & 1) * 2 + (x & 1)` is resolved at runtime from the CFA arrangement; if the key is missing, fall back to `RGGB` and log a diagnostic. Exact `/16` kernels, `alpha = 1/2`, `beta = 5/8`, `gamma = 3/4`, runtime kernel selection, and border clamping are normative in §9.3.
- **Green positions:** The two green sites (`Gr`, `Gb`) are treated as the same green channel with independent shading/black calibration up to this point; the demosaic kernel outputs linear `RGB` at full output resolution (each 2×2 cell becomes 4 RGB texels). Output values are not clipped above `1.0` (highlight headroom is retained in float32/float16); negative missing-channel ring values clamp to `0.0` immediately after the 5×5 convolution.

### Stage 4 — White-Balance Neutralization
- **Camera2 Inputs:** `CaptureResult.SENSOR_NEUTRAL_COLOR_POINT` (3 `Rational` values $[r_n, g_n, b_n]$ = sensor response of a neutral subject normalized to the green channel).
- **Math:** Validate all three values are finite and $> 0$; compute:
  $$w = \left[\frac{g_n}{r_n},\ 1.0,\ \frac{g_n}{b_n}\right]$$
  and multiply demosaiced sensor RGB by $w$ before color-space projection.
- **Fallback:** When `SENSOR_NEUTRAL_COLOR_POINT` is absent or invalid, read `CaptureResult.COLOR_CORRECTION_GAINS` (`RggbChannelVector`) and normalize it to green:
  $$w = \left[\frac{\text{red}}{\text{green}},\ 1.0,\ \frac{\text{blue}}{\text{green}}\right]$$
  If neither exists, use `[1.0, 1.0, 1.0]` and log a diagnostic.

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

- **Algorithm (`ColorMatrixSolver.kt`):**
  1. **Scene CCT estimate:** From the neutral color point $[r_n, g_n, b_n]$ (or `COLOR_CORRECTION_GAINS`), derive the scene illuminant chromaticity using McCamy's cubic approximation: $n = (x - 0.3320)/(y - 0.1858)$, $CCT = -449 n^3 + 3525 n^2 - 6823.3 n + 5520.33$, with $(x, y)$ computed from the sensor white point after a D65-normalized sensor-to-XY conversion; clamp the result to the range spanned by the two reference illuminants `[T_min, T_max]`.
  2. **Inverse-CCT blend weight `g`:** With scene CCT `T` clamped to the range spanned by the two reference illuminants and `T_1`, `T_2` the reference CCTs for illuminant 1 and illuminant 2:
     $$g = \operatorname{clamp}\left(\frac{1/T - 1/T_2}{1/T_1 - 1/T_2},\ 0,\ 1\right)$$
     `g = 1` selects illuminant 1 and `g = 0` selects illuminant 2; single-illuminant devices (`T_1 == T_2`) use `g = 1`. This is the reciprocal-temperature (mired) weight `g = (m - m_2) / (m_1 - m_2)` with `m = 10^6 / T`, `m_i = 10^6 / T_i`.
  3. **Matrix interpolation:** Linear element-wise interpolation $M(g) = (1 - g)\,M_2 + g\,M_1$ for $CM(g)$ and $CC(g)$ (and $FM(g)$ when forward matrices exist). If only one of the calibration/color transform pairs exists, use it for both illuminants. If `SENSOR_FORWARD_MATRIX1/2` is present, treat `FM(g)` as the camera-to-XYZ (D50) transform, applying `CC(g)` only when the device's calibration transform is not identity.
  4. **Camera-to-XYZ(D50):** Preferred chain: $XYZ_{D50} = FM(g) \cdot CC(g) \cdot RGB_{wb}$, where $RGB_{wb} = \operatorname{diag}(w) \cdot RGB_{sensor}$ is the Stage 4 white-balanced sensor RGB. Fallback when no forward matrix exists: $XYZ_{ref} = CC(g) \cdot CM(g) \cdot RGB_{wb}$, then apply the Bradford chromatic adaptation matrix from the scene illuminant white point to D50. Final fallback when all sensor matrices are missing: use the documented default linear sRGB/D65-primaries-to-XYZ(D50) chain and mark the capture metadata `uncalibrated`. Exact Bradford matrices and white-points are in §9.4.
  5. **ProPhoto projection:** Invert $XYZ \to Camera$ to obtain `Camera_to_XYZ_D50`, then multiply by the fixed D50 XYZ-to-linear-ProPhoto matrix:
     $$\begin{bmatrix} 1.3459433 & -0.2556075 & -0.0511118 \\ -0.5445989 & 1.5081673 & 0.0205351 \\ 0 & 0 & 1.2118128 \end{bmatrix}$$
     storing the resulting 3×3 row-major `cameraToProPhoto = M_XYZ_D50_to_ProPhoto * Camera_to_XYZ_D50` uniform (float32) and the Stage 4 multipliers `wb = [w_r, 1.0, w_b]` in the GPU parameter block. `develop.wgsl` outputs `RGB_prophoto = cameraToProPhoto * (wb * RGB_demosaiced)`.
- **Invariant:** White-balance normalization gives `diag(w) * cameraWhite = (1, 1, 1)` (where `cameraWhite = [1/w_r, 1, 1/w_b]` is the raw neutral response normalized to green), and a full-scale neutral scene gray maps to linear ProPhoto `(1.0, 1.0, 1.0)` within $\pm 10^{-4}$ across all illuminants. Unit test `ColorMatrixSolverTest` verifies this for synthetic Standard A (2856K) and D65 (6500K) sensors and for every CCT in `[2856K, 6500K]` sampled at 100K steps.

### Stage 6 — Device-Adaptive Noise, Edge-Preserving Base/Detail & Tone Anchoring
- **Noise Scaling:** Extract `CaptureResult.SENSOR_NOISE_PROFILE` (`Pair<Double, Double>[]` where each pair is `(S, O)` per channel for the standard model $\sigma^2(x) = S \cdot x + O$ on signal $x$). Normalize each channel pair by $(W - B_c)^2$ into normalized linear units (`S_c'`, `O_c'`) and pass `noiseS[3]`, `noiseO[3]` into `spatial.wgsl`; the noise-scaled edge-weighted smoothing runs strictly on opponent chroma channels `(C1, C2)` while luminance `Y` is passed through untouched (no luma smoothing; grain preserved). High-ISO chroma blend strength scales with $\sqrt{S \cdot Y + O}$ (§9.5).
- **Guided Base/Detail Split:** `spatial.wgsl` runs a self-guided edge-preserving filter on log-luminance $I = \log_2(Y + 10^{-4})$ using separable horizontal/vertical box blurs, producing base layer $q_i$ and detail layer $d_i = I_i - q_i$ (§9.6). Clarity scales the detail layer; percentile-anchored highlight roll-off and shadow recovery act on the base layer with anchors $P_{0.05}$ (black floor), $P_{0.50}$ (mid-gray anchor), and $P_{0.995}$ (highlight roll-off start). Clamp $P_{0.995}$ into $[0.5, 1.0]$. If fewer than 1000 valid pixels are sampled, use defaults `(0.0, 0.18, 0.9)`. Because spatial filtering exceeds the 2-row demosaic halo, each band's raw input includes a fused per-side halo of `r + 2` rows (§9.6).
- **Tone Anchoring:** The filmic curve shoulder in `grade.wgsl` begins at the anchored `P0.995` so lower-dynamic-range sensors roll off highlights smoothly instead of hard-clipping; grade-stage exposure push and percentile filmic mapping are defined in §9.7.

### 3.1 Per-Capture Metadata Contract (`RawCaptureMetadata`)
`RawMetadataExtractor.kt` packs the following immutable record from `CameraCharacteristics` + `TotalCaptureResult`; it is the single input object for `DngWriter`, `ColorMatrixSolver`, and `BandedDevelopEngine`:

| Field | Source | Fallback |
|---|---|---|
| `rawWidth`, `rawHeight` | RAW `Image.getWidth()/getHeight()` | required, abort capture if 0 |
| `preCorrectionRect` | `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` | `SENSOR_INFO_ACTIVE_ARRAY_SIZE` -> full image |
| `cfaArrangement` | `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` | `RGGB` (`0`) + diagnostic |
| `bitsPerPixel` | `SENSOR_INFO_BITS_PER_PIXEL` | derived from white level |
| `whiteLevel` | `SENSOR_INFO_WHITE_LEVEL` | `1023/4095/16383/65535` by bit depth |
| `blackLevel[4]` | `SENSOR_BLACK_LEVEL_PATTERN` / `SENSOR_DYNAMIC_BLACK_LEVEL` | `0` |
| `lensShadingMap` + dimensions | `STATISTICS_LENS_SHADING_MAP` (`LENS_SHADING_MAP_MODE_ON`) | 1×1 identity + diagnostic |
| `neutralColorPoint[3]` | `SENSOR_NEUTRAL_COLOR_POINT` | `COLOR_CORRECTION_GAINS` normalized to green -> `[1,1,1]` |
| `cameraWhite[3]` | `[1/w_r, 1/w_g, 1/w_b]` inverse of stage-4 multipliers | `[1,1,1]` |
| `referenceIlluminant1/2` | `REFERENCE_ILLUMINANT1/2` (queried with the `SENSOR_` prefix) | D65 (1) / Standard A (2) |
| `colorTransform1/2` | `SENSOR_COLOR_TRANSFORM1/2` | sRGB-derived default + `uncalibrated` flag |
| `calibrationTransform1/2` | `SENSOR_CALIBRATION_TRANSFORM1/2` | identity |
| `forwardMatrix1/2` | `SENSOR_FORWARD_MATRIX1/2` | null (fallback chain in Stage 5) |
| `noiseProfileS[3]`, `noiseProfileO[3]` | `SENSOR_NOISE_PROFILE` | `S = 0.0001`, `O = 0.00001` |
| `sensorOrientation` | `SENSOR_ORIENTATION` degrees (0/90/180/270) | `0` |
| `exposureTimeNs`, `sensitivityIso`, `aperture`, `focalLengthMm`, `focusDistanceDiopters`, `evCompensation` | `SENSOR_EXPOSURE_TIME`, `SENSOR_SENSITIVITY`, `LENS_APERTURE` (result), `LENS_FOCAL_LENGTH`, `LENS_FOCUS_DISTANCE`, `CONTROL_AE_EXPOSURE_COMPENSATION` | omitted from EXIF if null |
| `postRawSensitivityBoost` | `CONTROL_POST_RAW_SENSITIVITY_BOOST` | `100` |
| `uncalibrated` | true when color matrices or lens shading fell back | `false` |

---

## 4. Functional Requirements

| ID | Requirement | Detailed Behavior & Acceptance Criteria |
|---|---|---|
| **FR-01** | **Unprocessed 16-Bit RAW Capture** | Validates 1-plane `ImageFormat.RAW_SENSOR` buffer (`planeCount == 1`, `rowStride >= width * 2`, `pixelStride == 2`, 16-bit little-endian, sufficient buffer size); streams `.dng` via `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)`, optional coarse location, and patched DNG tags (`ColorMatrix1/2` 50721/50722, `CameraCalibration1/2` 50723/50724, `ForwardMatrix1/2` 50964/50965, `AsShotNeutral` 50728, `DefaultCropOrigin/Size` 50719/50720). Saved `.dng` opens cleanly in Darktable and Adobe Lightroom with accurate colors and orientation; full active-array pixel data is always retained. |
| **FR-02** | **Manual & Priority Exposure Control** | Supports `P` (Auto), `S` (Shutter Priority), and `M` (Manual) modes. Shutter speed, ISO, and EV compensation adjust in exact 1/3 EV steps clamped to `CameraCapabilityProbe` bounds (`SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_SENSITIVITY_RANGE`, `CONTROL_AE_COMPENSATION_RANGE` / `CONTROL_AE_COMPENSATION_STEP`). Manual exposure sets `CONTROL_AE_MODE = OFF` with `SENSOR_EXPOSURE_TIME = SENSOR_FRAME_DURATION` and `SENSOR_SENSITIVITY`. Double-tapping any parameter resets it to Auto (`0.0` for EV). |
| **FR-03** | **Focus, Metering & Variable Aperture** | Supports tap-to-focus/metering (`CONTROL_AF_REGIONS` / `CONTROL_AE_REGIONS` mapped to sensor coordinates, weight 1000 on the metering rectangle and 0 elsewhere, minimum rectangle size `min(W, H) / 20`), calibrated Manual Focus (`LENS_FOCUS_DISTANCE` in diopters when `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` is available; normalized fallback otherwise), and `LENS_APERTURE` selection with `CONTROL_AE_MODE = OFF` when `LENS_INFO_AVAILABLE_APERTURES` has > 1 stop. |
| **FR-04** | **Banded WebGPU RAW Development** | Develops every RAW capture into a companion `.jpg` via `androidx.webgpu` (`develop.wgsl` -> `spatial.wgsl` -> `grade.wgsl`) in horizontal strips (`bandRows = 64` + 2-row halo) without dropping viewfinder frames or exceeding memory budgets. Peak GPU transient memory stays `< 64 MB`; a failed GPU self-test or device-lost event degrades to DNG-only capture. |
| **FR-05** | **Live Preview Look** | Applies the active look (`NEUT`, `CHRM`, `MONO`) in real time to the 60 fps viewfinder preview so framing and tonal contrast match the developed JPEG. Preview look path runs at display resolution (long edge capped at 1080 px) with a downsampled preview LUT; preview frames are dropped rather than queued while a full-resolution develop job is active. |
| **FR-06** | **6-Step Frameline Ratio Ladder** | Supports stepping up/down through `4:3`, `7:6`, `1:1`, `3:2`, `16:9`, and `2:1`. Viewfinder renders illuminated corner framelines + outer matte; developed JPEG crops cleanly to the selected ratio with even-pixel origin/dimensions while the `.dng` preserves the full 4:3 sensor frame and records the ratio only as a non-destructive default-crop hint. |
| **FR-07** | **Hardware Shutter, Audio & Haptics** | Volume Down/Up (`KEYCODE_VOLUME_DOWN = 25`, `KEYCODE_VOLUME_UP = 24`, plus `KEYCODE_CAMERA = 27` when present) trigger capture via `MainActivity.onKeyDown` without modifying media volume; key repeat (`repeatCount > 0`) is ignored and the event is consumed through `onKeyUp`. Shutter release, module toggles, 1/3 EV vernier ticks, and all 6 frameline ratio transitions emit distinct original synthesized mechanical sounds (`SoundPool`) and haptic detents. |
| **FR-08** | **64 KB EXIF APP1 Guard & Film Roll** | Serializes unsigned rational EXIF metadata safely without exceeding the 64 KB JPEG APP1 segment limit (payload cap 65,533 bytes including the 2-byte length field); optional EXIF fields are dropped in priority order when the cap is reached. Film-roll gallery displays paired `.dng`/`.jpg` badges, exposure EXIF strip, C2PA badge, and shares untouched file bytes via `FileProvider`. |
| **FR-09** | **Dual Signing (APK + C2PA Photos)** | Release builds sign with our PKCS12 keystore (`_keys/frmln-release.jks`). Exported JPEGs/DNGs embed ES256 C2PA `c2pa.created` manifests via `c2pa-android` (`claim_generator = "FRMLN/<versionName>"`) with honest UI badges (`StrongBox Local`, `KeyStore Local`, `C2PA Verified`, `Unsigned`). |
| **FR-10** | **OEM Capability & Driver Fallback** | Probes hardware capabilities at startup and gracefully degrades missing features (`RAW_SENSOR`, `STATISTICS_LENS_SHADING_MAP`, manual focus, variable aperture, StrongBox). Runs a deterministic synthetic Bayer `GpuSelfTest` on startup (< 250 ms); falls back cleanly to DNG-only capture if Vulkan/Dawn fails or the GPU device is lost. |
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
| **Preview repeating** | `TEMPLATE_PREVIEW`, `setRepeatingRequest` | `CONTROL_MODE = AUTO`; `CONTROL_AE_MODE = ON` (auto) or `OFF` with `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION` (equal), `SENSOR_SENSITIVITY`; AF mode: `CONTINUOUS_PICTURE` (auto), `AUTO` (tap-AF), or `OFF` + `LENS_FOCUS_DISTANCE` (manual `MF`); `CONTROL_AE_EXPOSURE_COMPENSATION`; `CONTROL_AE_REGIONS` / `CONTROL_AF_REGIONS`; `STATISTICS_LENS_SHADING_MAP_MODE = ON`. | `EDGE_MODE = OFF`, `COLOR_CORRECTION_ABERRATION_MODE = OFF`, `CONTROL_VIDEO_STABILIZATION_MODE = OFF`; `CONTROL_ZOOM_RATIO` on API 30+ else `SCALER_CROP_REGION`; `LENS_APERTURE` when variable; `LENS_OPTICAL_STABILIZATION_MODE = ON` when `LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION` contains `ON`. |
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
- `DngCreator(cameraCharacteristics, captureResult)` writes from the spool `FileInputStream` via `writeInputStream(FileOutputStream, Size(rawWidth, rawHeight), inputStream, 0L)`.
- Set `setOrientation(sensorToExifOrientation)` where `0° -> 1`, `90° -> 6`, `180° -> 3`, `270° -> 8` (using `SENSOR_ORIENTATION` relative to portrait-locked display).
- Call `setLocation(...)` only when the user opted into coarse location and a fresh cached fix exists.
- **Tag patch:** After `DngCreator` closes, open the temp DNG with a TIFF/IFD reader-writer (`DngTagPatcher.kt`) and patch/insert at IFD0:
  - `ColorMatrix1` (50721), `ColorMatrix2` (50722) — rational 3×3 derived by `ColorMatrixSolver` (sensor RGB -> XYZ reference illuminant). If `SENSOR_FORWARD_MATRIX1/2` is present, keep `DngCreator`-written forward matrices and patch `ForwardMatrix1` (50964) / `ForwardMatrix2` (50965) only when the solver's values are finite and non-singular.
  - `CameraCalibration1` (50723), `CameraCalibration2` (50724) — calibration transforms when present.
  - `AsShotNeutral` (50728) — rational 3-vector of the raw neutral response, normalized to green: `[r_n/g_n, 1.0, b_n/g_n]`; when the neutral point is missing, use the reciprocal of the white-balance multipliers (`1/w = [1/w_r, 1.0, 1/w_b]`, which equals the Stage 4 `cameraWhite`).
  - `DefaultCropOrigin` (50719), `DefaultCropSize` (50720) — set to the active frameline crop in *raw sensor coordinates* as a non-destructive default render hint. Full active-array data remains in the raw strip so any DNG reader can reset to the full 4:3 frame.
- **Atomicity:** Patch a temp copy, verify the IFD parses and all patched tags read back, then move over the spool name; publish to `MediaStore` only after success. If patching throws, publish the unpatched `DngCreator` output (valid DNG) and log `uncalibrated = true`.
- **Naming:** `FRMLN_yyMMdd_HHmmss.dng` and `FRMLN_yyMMdd_HHmmss.jpg` share the same stem; collision suffix `_01`, `_02` appended consistently to both files.

### 4.4 JPEG EXIF / APP1 64 KB Guard Contract
- JPEG structure: SOI (`FFD8`), APP1 EXIF (`FFE1`), optional APP11 JUMBF C2PA manifest (preserved byte-for-byte), DQT, SOF0, DHT, SOS, scan data, EOI.
- **Limit:** APP1 length field is 2 bytes and includes itself, so the maximum EXIF payload is **65,533 bytes** (`payload + 2 <= 65535`). The encoder rejects any segment where `payload.size + 2 > 65535` with `IllegalArgumentException("APP1 segment exceeds 64 KB")`; the guard is enforced inside `ExifApp1Guard.encodeTiff()`, not only at call sites.
- **Overflow policy:** If the serialized TIFF/EXIF payload exceeds 65,533 bytes, drop optional fields in this order until it fits: (1) embedded EXIF thumbnail, (2) `MakerNote`, (3) `UserComment` / `ImageDescription`, (4) GPS block, (5) non-essential descriptive tags (`Artist`, `Copyright`). Mandatory tag set is never dropped: `Orientation`, `Make`, `Model`, `Software`, `DateTimeOriginal`, `OffsetTimeOriginal`, `ExposureTime`, `FNumber`, `ISOSpeedRatings`/`PhotographicSensitivity`, `FocalLength`, `FocalLengthIn35mmFilm`, `ExposureProgram`, `WhiteBalance`, `ExifVersion = "0232"`.
- **Types:** Unsigned rationals (`RATIONAL`: two `uint32` big-endian, denominator `> 0`) for `ExposureTime`, `FNumber`, `FocalLength`, `ApertureValue`; signed rational (`SRATIONAL`) for `ExposureBiasValue`; `SHORT` for `ISOSpeedRatings`, `FocalLengthIn35mmFilm`, `Orientation`; ASCII strings NUL-terminated. Reject/repair zero denominators (`denominator = 0 -> 1`).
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
| **Memory** | Peak GPU + native intermediate memory | `< 80 MB` even on 50 MP sensors. Raw frame lives in the disk spool, never duplicated as a second full-resolution heap array. GPU working set = band input (≤ 76 rows = `bandRows + 2*(r+2)` × width × 2 B) + up to three RGBA16F working band buffers (≤ 76 × width × 8 B each) + RGBA8 output band (64 × width × 4 B) + built-in 33³ RGBA16F LUT (~287 KB) + optional active User LUT (max 65³ RGBA32F, ~4.4 MB) + histogram buffer (1 KB) + preview overlay pass buffers (≤ 1080p RGBA8) ≈ 23–28 MB for an 8256-px-wide sensor; `bandRows = 64`, immediate `image.close()`, `DngCreator.writeInputStream`, `ComponentCallbacks2` trim cache eviction. |
| **Stability** | Burst resilience | 5 consecutive rapid shots complete with 0 `ImageReader` stalls, 0 ANRs, 0 OOMs; at most 1 pending develop job is queued, and the RAW spool guarantees capture never blocks on JPEG development |
| **Stability** | Capture spool hygiene | Spool files deleted after successful publish or after 3 failed attempts; startup cleanup removes spool files older than 24 h |
| **Color accuracy** | Neutrality invariant | Neutral scene gray maps to `(1.0, 1.0, 1.0)` within `±1e-4` across 2856K–6500K in `ColorMatrixSolverTest` |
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
| `STATISTICS_LENS_SHADING_MAP` null or invalid gain | `RawMetadataExtractor` | Substitute 1x1 identity gain map `[1, 1, 1, 1]`; mark diagnostic chip |
| `SENSOR_NEUTRAL_COLOR_POINT` missing | `RawMetadataExtractor` | Fallback to `COLOR_CORRECTION_GAINS` normalized to green; else `[1, 1, 1]` |
| `SENSOR_COLOR_TRANSFORM*` / `CALIBRATION_TRANSFORM*` missing | `ColorMatrixSolver` | Use forward matrix if available -> single-illuminant -> default sRGB chain; set `uncalibrated` and log |
| Precapture AE/AF lock timeout | 1500 ms deadline on `CaptureSession` callback | Proceed with immediate `TEMPLATE_STILL_CAPTURE` using current AE/AF state |
| Shutter speed / ISO not exactly representable | Quantize requested value to nearest supported step inside `SENSOR_INFO_EXPOSURE_TIME_RANGE` / `SENSOR_INFO_SENSITIVITY_RANGE` | Snap UI tile to the quantized value and mark boundary haptic; never send an out-of-range request |
| Manual focus calibration `UNCALIBRATED` | `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` | Map normalized slider `[0, 1]` logarithmically to `[0, LENS_INFO_MINIMUM_FOCUS_DISTANCE]`; `0 diopters = infinity`; fallback 0 when `MINIMUM_FOCUS_DISTANCE` missing |
| Single fixed aperture | `LENS_INFO_AVAILABLE_APERTURES` length ≤ 1 or null | Hide `AP` chip; do not send `LENS_APERTURE` |
| Preview size unsupported (`IllegalArgumentException` from `createCaptureSession`/surface config) | `CameraSessionController` on surface setup | Walk ordered candidate list (`1920x1080`, `1280x720`, best-fit to display aspect ≤ sensor resolution), retry session once, then surface `ErrorRed` |
| Camera disconnected or `CameraDevice` error | `StateCallback.onDisconnected/onError`, `CameraAccessException` | Release session/`ImageReader`, mark pipeline `ERROR`, show `ErrorRed` banner with retry; re-probe on `onResume` |
| Camera in use / access denied | `CameraAccessException.CAMERA_IN_USE` / `SecurityException` | Show banner ("Camera busy or permission revoked"), keep app responsive, re-request `CAMERA` permission if revoked |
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

- **Coordinates & alignment:** The RAW spool holds tightly packed 16-bit little-endian samples (`p(x, y)`) for the `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` rectangle (`left, top, width, height`). Shader texture coordinates are active-array-relative; raw padding (`rowStride > width * 2`) is removed at handoff. Pixels outside the active rectangle are never read into the pipeline.
- **CFA lookup:** The 2×2 position index is `c = ((y & 1) * 2 + (x & 1))`, resolved through the runtime arrangement table (`RGGB`, `GRBG`, `GBRG`, `BGGR`) to the channel identity `{R, Gr, Gb, B}`. The same parity bits steer kernel choice in §9.3.
- **Black level `B_c`:** `B_c = dynamicBlack[y]` when `SENSOR_DYNAMIC_BLACK_LEVEL` exists and that row entry is `> 0`; otherwise `B_c = blackPattern[c]` (`SENSOR_BLACK_LEVEL_PATTERN`, row-major `[R, Gr, Gb, B]`); missing pattern falls back to `0`.
- **White level `W`:** `SENSOR_INFO_WHITE_LEVEL`; fallback `1023` (`≤10` bit), `4095` (`≤12`), `16383` (`≤14`), else `65535`.
- **Normalization law (exact):**
  $$x_{\text{lin}}(x, y) = \operatorname{clamp}\!\left(\frac{p(x, y) - B_c}{\max(W - B_c,\,1)},\ 0.0,\ 1.0\right)$$
- **Guards & statistics:** If `W <= B_c`, use denominator `1` and emit diagnostic `whiteLevelInvalid`. Count samples with `p >= W` into the highlight-clipping statistic. Values at or below `B_c` are exactly `0.0`; values at or above `W` are exactly `1.0`.

### 9.2 4-Channel Bilinear Lens Shading (`develop.wgsl` — Stage 2)

- **Map acquisition:** Requests set `STATISTICS_LENS_SHADING_MAP_MODE = STATISTICS_LENS_SHADING_MAP_MODE_ON`; `CaptureResult.STATISTICS_LENS_SHADING_MAP` yields a 4-channel grid of dimensions `W_g = getColumnCount()`, `H_g = getRowCount()` in channel order `[R, Ge, Go, B]` (map gain layout row-major over `v`, then `u`).
- **CFA channel selection at raw site `(x, y)`:**
  - `R` site -> channel `0` (`R`)
  - `G` site on an even sensor row -> channel `1` (`Ge`)
  - `G` site on an odd sensor row -> channel `2` (`Go`)
  - `B` site -> channel `3` (`B`)
  This mapping holds for every CFA arrangement once the site's color identity is resolved in §9.1; it preserves separate shading calibration for the two green sites.
- **Normalized grid coordinates** over the capture result's pre-correction active rectangle (origin `active.left/top`, size `W_pre × H_pre`):
  $$u = \operatorname{clamp}\!\left(\frac{x - x_{\text{act}}}{W_{\text{pre}} - 1},\, 0,\, 1\right),\qquad v = \operatorname{clamp}\!\left(\frac{y - y_{\text{act}}}{H_{\text{pre}} - 1},\, 0,\, 1\right)$$
  $$gx = \operatorname{clamp}\!\left(u\,(W_g - 1),\, 0,\, W_g - 1\right),\qquad gy = \operatorname{clamp}\!\left(v\,(H_g - 1),\, 0,\, H_g - 1\right)$$
- **Bilinear gain sample:** Let `i0 = floor(gx)`, `j0 = floor(gy)`, `i1 = min(i0 + 1, W_g - 1)`, `j1 = min(j0 + 1, H_g - 1)`, `fx = gx - i0`, `fy = gy - j0`. With `G[ch][row][col]` the stored gain:
  $$g_c(u,v) = (1-f_y)\big[(1-f_x)\,G_c[j_0,i_0] + f_x\,G_c[j_0,i_1]\big] + f_y\big[(1-f_x)\,G_c[j_1,i_0] + f_x\,G_c[j_1,i_1]\big]$$
- **Application (pre-demosaic, per raw sample):**
  $$x_{\text{flat}}(x, y) = x_{\text{lin}}(x, y)\cdot g_c(u, v)$$
  Gains are applied as supplied (never inverted, never re-normalized). Output is not clamped above `1.0` so highlights remain in float headroom.
- **Fallback:** Missing map, non-finite gain, or any sampled gain `<= 0` selects the 1×1 identity grid `[1, 1, 1, 1]` and emits a capability diagnostic.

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
- Samples outside the active array replicate the nearest active edge pixel (within the 2-px border).
- After convolution, clamp negative values to `0.0` (`max(0.0, v)`); values above `1.0` remain unclipped.
- Flat-field invariant: every kernel sums to `16`, so any constant mosaic value returns that value exactly; on a neutral flat field all three channels agree.
- **Strip halo:** Every output pixel's 5×5 support spans rows `y-2..y+2`, so each develop band needs 2 input rows above and 2 below (`bandRows = 64` -> 68 raw rows before spatial expansion). The full pipeline's fused spatial halo is defined in §9.6.

### 9.4 DNG Dual-Illuminant Calibration (`ColorMatrixSolver.kt` + `develop.wgsl` — Stages 4–5)

**White balance normalization (Stage 4):**
- Neutral color point `n = (r_n, g_n, b_n)` from `SENSOR_NEUTRAL_COLOR_POINT`; validate finite and `> 0`. Multipliers:
  $$w = \left(\frac{g_n}{r_n},\ 1.0,\ \frac{g_n}{b_n}\right) = (w_r, 1.0, w_b),\qquad \text{cameraWhite} = \left(\frac{1}{w_r},\ 1.0,\ \frac{1}{w_b}\right) = \left(\frac{r_n}{g_n},\ 1.0,\ \frac{b_n}{g_n}\right)$$
  so `diag(w) * cameraWhite = (1, 1, 1)` exactly.
- Fallback when neutral point is missing/invalid: `COLOR_CORRECTION_GAINS` normalized to green gives `w = (red/green, 1, blue/green)`; if neither exists, `w = (1,1,1)` + diagnostic.

**Scene CCT and inverse-CCT blend weight `g`:**
- Convert the neutral point (or fallback gains) to a chromaticity `(x, y)` via the D65-normalized sensor-to-XY transform, apply McCamy's cubic:
  $$n_m = \frac{x - 0.3320}{y - 0.1858},\qquad CCT = -449\,n_m^3 + 3525\,n_m^2 - 6823.3\,n_m + 5520.33$$
  and clamp the scene CCT `T = clamp(CCT, min(T1,T2), max(T1,T2))` where `T1`, `T2` are the reference illuminant CCTs (table in Stage 5).
- Blend weight (weight of illuminant 1):
  $$g = \operatorname{clamp}\!\left(\frac{1/T - 1/T_2}{1/T_1 - 1/T_2},\ 0,\ 1\right)$$
  Equivalently in mireds (`m = 10^6/T`): `g = (m - m2)/(m1 - m2)`. If `|T1 - T2| < 1e-6` (single illuminant), `g = 1`. `g = 1` at `T = T1` selects illuminant 1; `g = 0` at `T = T2` selects illuminant 2.
- Interpolate matrices element-wise:
  $$M(g) = (1 - g)\,M_2 + g\,M_1 \quad\text{for } CM(g),\; CC(g),\; FM(g)$$
  If one pair (`CM1/2`, `CC1/2`, `FM1/2`) is missing, use the other as both illuminants; `CC` defaults to identity; if `CC(g)` is identity, skip its multiply.

**Camera-to-XYZ(D50) chain:**
1. **Forward-matrix path (preferred):** `XYZ_D50 = FM(g) · CC(g) · (w ⊙ RGB_demosaiced)`. `FM1/2` are D50-referred `ForwardMatrix` values from `SENSOR_FORWARD_MATRIX1/2`; no chromatic adaptation is applied on this path.
2. **Color-matrix path (no forward matrix):** `XYZ_ref = CC(g) · CM(g) · (w ⊙ RGB_demosaiced)` where `CM1/2` are `SENSOR_COLOR_TRANSFORM1/2`. Then adapt the scene illuminant white point (from `T`, normalized to `Y = 1`) to D50 with Bradford:
   $$M_{\text{Bradford}}(T \to D50) = M_{BF}^{-1}\cdot\operatorname{diag}\!\left(\frac{\rho_{D50}}{\rho_T},\frac{\gamma_{D50}}{\gamma_T},\frac{\beta_{D50}}{\beta_T}\right)\cdot M_{BF}$$
   $$M_{BF}=\begin{bmatrix}0.8951000 & 0.2664000 & -0.1614000\\ -0.7502000 & 1.7135000 & 0.0367000\\ 0.0389000 & -0.0685000 & 1.0296000\end{bmatrix},\qquad M_{BF}^{-1}=\begin{bmatrix}0.9869929 & -0.1470543 & 0.1599627\\ 0.4323053 & 0.5183603 & 0.0492912\\ -0.0085287 & 0.0400428 & 0.9684867\end{bmatrix}$$
   with cone responses `(ρ, γ, β)^T = M_BF · XYZ_white`, D50 white `XYZ_D50_white = (0.9642, 1.0000, 0.8249)`, and `XYZ_D50 = M_Bradford(T -> D50) · XYZ_ref`.
3. **Default fallback:** If every sensor color/forward matrix is absent or singular/non-finite, use `XYZ_D50 = M_Bradford(D65 -> D50) · M_sRGB_to_XYZ_D65 · (w ⊙ RGB_demosaiced)` with standard sRGB D65 to XYZ coefficients, and flag the capture `uncalibrated`.

**Exact `XYZ_D50 -> linear ProPhoto RGB`:**
$$M_{\text{XYZ}_{D50}\to\text{ProPhoto}} = \begin{bmatrix} 1.3459433 & -0.2556075 & -0.0511118 \\ -0.5445989 & 1.5081673 & 0.0205351 \\ 0.0 & 0.0 & 1.2118128 \end{bmatrix}$$

**Combined uniform:** `cameraToProPhoto = M_XYZ_D50_to_ProPhoto · M_camera_to_XYZ_D50` (3×3 row-major float32). `develop.wgsl` computes:
$$RGB_{\text{ProPhoto}} = M_{\text{cameraToProPhoto}} \cdot \big(w \odot RGB_{\text{demosaiced}}\big)$$
`ColorMatrixSolver` emits the same `cameraWhite`, `ColorMatrix1/2`, `ForwardMatrix1/2`, and `AsShotNeutral = cameraWhite` for `DngTagPatcher`. Invariant: `diag(w) · cameraWhite = (1,1,1)` and full-scale neutral maps to `(1,1,1)` in linear ProPhoto within `±1e-4` across `[2856 K, 6500 K]`.

### 9.5 Noise-Profile Chroma Denoise (`spatial.wgsl`)

- **Noise variance model:** `SENSOR_NOISE_PROFILE` supplies per-channel pairs `(S_c, O_c)` for the normalized signal law
  $$\sigma_c^2(x) = S_c\, x + O_c$$
  Pairs reported in raw DN units are normalized by `(W - B_c)^2`: `S'_c = S_c/(W - B_c)^2`, `O'_c = O_c/(W - B_c)^2`. Missing profile defaults (already normalized units): `S = 1e-4`, `O = 1e-5` per channel. For chroma filtering use effective luminance-law coefficients `S_eff = mean(S'_R, S'_G, S'_B)`, `O_eff = mean(O'_R, O'_G, O'_B)`, so `σ²(x) = S_eff · x + O_eff` and at pixel luminance `σ²(Y_p) = max(S_eff · Y_p + O_eff, 1e-8)`.
- **Opponent transform (linear ProPhoto input RGB):**
  $$Y = 0.2880402\,R + 0.7118741\,G + 0.0000857\,B,\qquad C_1 = R - Y,\qquad C_2 = B - Y$$
  Inverse: `R = Y + C1`, `B = Y + C2`, `G = (Y - 0.2880402 R - 0.0000857 B) / 0.7118741`.
- **Edge-weighted chroma smoothing:** 5×5 window (`|dx|, |dy| <= 2`), `σ_s = 1.5 px`, range variance from the luma noise law:
  $$w_{pq} = \exp\!\left(-\frac{(x_p-x_q)^2 + (y_p-y_q)^2}{2\sigma_s^2} - \frac{(Y_p - Y_q)^2}{2\,\sigma_r^2(p)}\right),\qquad \sigma_r^2(p) = \max(4\,\sigma^2(Y_p), 10^{-8})$$
  $$C_i^{\text{smooth}}(p) = \frac{\sum_q w_{pq}\,C_i(q)}{\sum_q w_{pq}},\qquad i \in \{1,2\}$$
  $$C_i'(p) = (1 - \alpha_p)\,C_i(p) + \alpha_p\,C_i^{\text{smooth}}(p),\qquad \alpha_p = \operatorname{clamp}\!\left(k_n\sqrt{\sigma^2(Y_p)},\ 0,\ 0.85\right)$$
  with `k_n = 8.0` default (uniform; captures high-ISO strength scaling via `sqrt(S·Y+O)`).
- **Luma invariance:** `Y` is passed through bit-exact (`Y' = Y`); no denoise touches luminance, preserving luminance sharpness and grain. The 5×5 window radius is 2 px, within the spatial halo `r >= 2` (§9.6). Recombination happens after base/detail tone mapping in §9.6.

### 9.6 Edge-Preserving Guided Filter & Base/Detail Tone Layers (`spatial.wgsl`)

- **Log-luminance guidance:** From linear input luma `Y` (`max(Y,0)`), define `I = log2(Y + 1e-4)`.
- **Box mean operator:** Radius `r = clamp(round(min(W, H) / 512), 2, 4)` pixels; kernel size `(2r+1) × (2r+1)`. `boxMean(Z)` is implemented as separable horizontal then vertical box averages with edge-clamped sampling (exact mean over the `(2r+1)^2` window).
- **Self-guided filter equations (guidance = filter input = `I`):**
  $$\mu_I = \text{boxMean}(I),\qquad \sigma_I^2 = \max\!\big(\text{boxMean}(I^2) - \mu_I^2,\ 0\big)$$
  $$a_k = \frac{\sigma_I^2(k)}{\sigma_I^2(k) + \varepsilon},\qquad b_k = (1 - a_k)\,\mu_I(k),\qquad \varepsilon = 0.01\ \text{(log2-luminance}^2\text{)}$$
  $$q_i = \text{boxMean}(a)_i\, I_i + \text{boxMean}(b)_i$$
  Detail layer: `d_i = I_i - q_i`. Flat regions (`σ² -> 0`) give `a -> 0`, `q -> mean(I)`, `d -> 0` (no detail); edges (`σ² >> ε`) give `a -> 1`, `q ≈ I` (edge preserved, no halo blur).
- **Fused strip halo:** The vertical box pass needs `r` input rows above and below each output strip; the develop pass itself needs 2 raw rows above/below for the 5×5 demosaic. Therefore each pipeline band reads `bandRows + 2(r + 2)` raw input rows (max `64 + 12 = 76` for `r = 4`); rows beyond the active frame replicate edge rows. All spatial passes operate on output strips aligned to `bandRows = 64`.
- **Percentile anchors:** Computed once per capture from a downsampled linear luminance analysis frame (long edge ≤ 1024 px, after exposure push) or synchronized preview fallback: linear luma percentiles `P05`, `P50`, `P99.5`; clamp `P99.5` to `[0.5, 1.0]`; convert to log domain `q_p = log2(P_p + 1e-4)`. Fewer than 1000 valid samples uses defaults `(P05, P50, P99.5) = (0.0, 0.18, 0.9)` -> `(q05, q50, q99)`.
- **Shadow recovery on the base layer** (`s = 0.25` default, `0 <= s <= 1`, `0` disables):
  $$t = \operatorname{clamp}\!\left(\frac{q_i - q_{05}}{q_{50} - q_{05}},\ 0,\ 1\right),\qquad q_s = \begin{cases} q_{05} + (q_{50} - q_{05})\, t^{\,1/(1+s)}, & q_i < q_{50}\\ q_i, & q_i \ge q_{50}\end{cases}$$
  anchoring `q05` (black floor) and `q50` (mid-gray) exactly; guard `q50 <= q05` by bypassing shadow lift.
- **Highlight roll-off on the base layer** (`h = 0.5` default, units `1/stop`):
  $$q_{hi} = \begin{cases} q_{99} + \dfrac{q_s - q_{99}}{1 + h\,(q_s - q_{99})}, & q_s > q_{99}\\[4pt] q_s, & q_s \le q_{99}\end{cases}$$
  This is C¹ at `q99` (slope 1) with asymptote `q99 + 1/h = q99 + 2` stops, smoothly compressing highlights instead of clipping.
- **Clarity on the detail layer** (`κ = 0.15` default, clamped `[-0.5, 1.0]`):
  $$d_{\text{out}} = (1 + \kappa)\,d_i$$
- **Recombination:** `I_out = q_base + d_out` where `q_base = q_hi`; `Y_out = max(2^{I_out} - 1e-4, 0)`. Preserve color ratios from the chroma-denoised channels of §9.5: `rho1 = C1'/max(Y,1e-4)`, `rho2 = C2'/max(Y,1e-4)`; `R_out = Y_out (1 + rho1)`, `B_out = Y_out (1 + rho2)`, `G_out = Y_out (1 - 0.2880402(1 + rho1) - 0.0000857(1 + rho2))/0.7118741`; clamp negative channels to `0.0` before passing linear ProPhoto `RGBA16F` to `grade.wgsl`.
- **Evaluation order inside `spatial.wgsl`:** split `Y/C1/C2` -> self-guided filter + base/detail `q,d` -> chroma denoise on `C1,C2` -> shadow recovery + highlight roll-off on `q` and clarity on `d` -> luma `Y_out` -> recompose RGB. When spatial is disabled (e.g., minimal preview path or look off), the pass is a pass-through.

### 9.7 Tetrahedral 3D LUT & Grade Pipeline (`CubeLutParser.kt` + `grade.wgsl`)

**Adobe Cube 1.0 parsing contract (`CubeLutParser.kt`):**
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
- Each branch fetches exactly four lattice values: `c000` plus three corners along the chosen simplex. Weights are barycentric and sum to 1; ties (`fr == fg`, etc.) land on shared faces where adjacent branch formulas agree, so the interpolant is continuous. Tetrahedral interpolation reproduces any affine lattice exactly (trilinear error avoided).
- **Neutral-axis fidelity:** Along `fr = fg = fb = f`, each branch reduces to `(1 - f) · c000 + f · c111` (all off-diagonal weights are zero), so neutral input interpolates only the cube diagonal lattice entries. An identity (or neutral-preserving) LUT therefore maps `000 -> 000` exactly, `111 -> 111` exactly, and keeps every gray on the neutral axis with zero hue drift (even for non-affine LUTs whose diagonal entries remain equal-channel).
- **Grade pass order (normative, `grade.wgsl`):**
  1. Exposure push in linear ProPhoto: `c1 = c_in · 2^{evPush}` (monotone EV scalar, units EV).
  2. Percentile-anchored filmic tone curve using `P05`, `P50`, `P99.5` anchors (Stage 6), producing display-linear values.
  3. Active base look (`NEUT`/`CHRM`/`MONO`) 33³ trilinear LUT in the linear working pipeline.
  4. Exact working-space conversion to linear sRGB (D65, Bradford-adapted from D50):
     $$M_{\text{ProPhoto}\to\text{sRGB}_{D65}} = \begin{bmatrix} 2.034075 & -0.727335 & -0.306742 \\ -0.228813 & 1.231731 & -0.002917 \\ -0.008570 & -0.153287 & 1.161856 \end{bmatrix}$$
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
  with f-number `N`, exposure time `t` in seconds, and arithmetic ISO. `EV_100` is independent of both aperture/shutter and ISO; for a scene metered at `E = EV_100` with exposure compensation `c` EV (positive = brighter), the target implied exposure value is `E - c`, i.e. exposure settings satisfy:
  $$\log_2\!\left(\frac{N^2}{t}\right) - \log_2\!\left(\frac{ISO}{100}\right) = E - c$$
- **1/3 EV step quantization and clamping:** Every EV-scaled quantity (`t`, `ISO`, `EV` compensation, and `N` in EV domain `2 log2 N`) advances in exact multiplicative steps `2^{k/3}`: for reference `q0` and hardware bounds `[q_min, q_max]`,
  $$k = \operatorname{clamp}\!\left(\operatorname{round}\!\left(3\log_2\frac{q}{q_0}\right),\ k_{lo},\ k_{hi}\right),\qquad q_k = q_0 \cdot 2^{k/3}$$
  with `q0 = 1 s` (shutter), `q0 = ISO 100` (sensitivity, rounded to integer ISO: `round(100 · 2^{k/3})`), `q0 = 1` (EV compensation grid mapped onto `CONTROL_AE_COMPENSATION_STEP`), and `k_lo/k_hi` derived from `[SENSOR_INFO_EXPOSURE_TIME_RANGE]`, `[SENSOR_INFO_SENSITIVITY_RANGE]`, or `CONTROL_AE_COMPENSATION_RANGE`. Values are clamped to hardware bounds; if a device exposes coarser quantization, the final request snaps to the nearest supported step inside the bounds (never out of range).
- **Required f-number for Shutter Priority at base ISO:** In `S` mode, let `S0 = SENSOR_INFO_SENSITIVITY_RANGE.lower` (base ISO), `t` the user's shutter time, `E` the metered scene `EV_100`, and `c` the EV compensation. Solving the exposure equation for `N` at `ISO = S0`:
  $$N_{\text{req}}(t) = \sqrt{\,t \cdot 2^{\,E - c} \cdot \frac{S_0}{100}\,}$$
- **Stop selection over `LENS_INFO_AVAILABLE_APERTURES`:** Sort available stops ascending `A = {N_1 < N_2 < ... < N_m}` (smallest f-number = widest). If `m <= 1`, assist is disabled. With assist in `AUTO`:
  - If `N_req <= N_1`: select `N* = N_1` (open to widest available aperture — low light / fast motion).
  - Else if `N_req <= N_m`: select `N* = min { N_i ∈ A : N_i >= N_req }` (stop down just enough that base-ISO exposure does not overexpose).
  - Else (`N_req > N_m`): select `N* = N_m` (smallest aperture) and flag an overexposure warning; even at base ISO the selected shutter would overexpose (`AccentAmber` on `AP`/`EV`).
- **Auto ISO implied by selection:** From the same exposure equation:
  $$S_{\text{req}} = \operatorname{clamp}\!\left(S_0 \left(\frac{N^*}{N_{\text{req}}}\right)^2,\ S_{\min},\ S_{\max}\right)$$
  then snap to the 1/3 EV grid (§9.8 step-quantization) and clamp to `SENSOR_INFO_SENSITIVITY_RANGE`. If `S_req > S_max`, clamp to `S_max` and flag an exposure-bound warning; if computed `S_req < S_min`, clamp and flag overexposure. `ExposureController` writes `SENSOR_SENSITIVITY` and `LENS_APERTURE` under `CONTROL_AE_MODE = OFF` for the S-mode loop; `LENS_APERTURE` is included only when `m > 1`.
- **Manual override:** The `AP` chip offers `AUTO` plus the raw hardware stops `A`. Selecting a stop stores `manualN`; `ApertureAdvisor` then skips steering and `ExposureController` uses `manualN` (with the same `S_req` equation and warnings). Returning to `AUTO` resumes automatic selection; `P` mode does not send `LENS_APERTURE` (automatic), and `M` mode uses the manual stop only. Fixed-aperture devices never expose `AP` or send `LENS_APERTURE`.
- **Sanity check example:** `E = 3`, `c = 0`, `t = 1/30 s`, `S0 = 100`, `A = {1.8, 2.8}`: `N_req = sqrt((1/30) · 8) ≈ 0.516 <= 1.8` -> select widest `f/1.8`, `S_req = 100 · (1.8/0.516)^2 ≈ 1217` -> snap to 1/3 EV grid (ISO ~1250) within range. With `E = 12`, `t = 1/2 s`, `N_req = sqrt(0.5 · 4096) ≈ 45.25 > 2.8` -> select `f/2.8`, ISO clamps to base (`S_req < 100`) and overexposure warning shows.

---

## 10. Scope Additions — Behavioral Contracts & Acceptance

This section defines the behavior of the seven v1.2 scope additions. UI details live in `UI_SPEC.md`; module/test wiring lives in `IMPLEMENTATION_PLAN.md`.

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
- **Selection & intensity:** The Look sheet lists built-in looks (`NEUT`, `CHRM`, `MONO`) and imported User LUTs (radio selection). Selecting a User LUT activates it as the final grade stage; the `Look Intensity` slider (0%–100%, 1% steps, default 100%, tabular value) sets `μ`; both selection and intensity persist. Deleting the active LUT falls back to no User LUT + base look; deletion requires confirmation and plays `frmln_discard`. A `LUT` suffix indicator on the seam pill (`NEUT + LUT`) shows an active User LUT.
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
  - `P` (AE ON): per-frame `CONTROL_AE_EXPOSURE_COMPENSATION = clamp(base + offset, compensation range)` when both ±1 EV steps are representable; otherwise fall back to manual shutter/ISO offsets below.
  - `S`: scale shutter time `t_offset = t · 2^{offset}`, snapped to `SENSOR_INFO_EXPOSURE_TIME_RANGE`; if clamped, apply any remaining EV to auto ISO; if still outside range, clamp and mark the frame's actual offset (warning chip/diagnostic).
  - `M`: scale shutter `t_offset = t · 2^{offset}` clamped to range; remaining EV applied to ISO within `[S_min, S_max]`; else clamp and record the nominal offset (`-1`, `0`, or `+1`) in the C2PA `frmln.aeb` parameter while logging the achieved actual offset in the capture diagnostic.
  - Branch A runs for every frame; Branch B is scheduled per frame per capture mode; frames are published sequentially. Precapture runs once before frame `-1`, then frames `0` and `+1` reuse the locked AE/AF state (AE OFF/manual offsets; AF locks are re-triggered if AF mode auto requires, reusing the same focus region).
  - Filenames share a base timestamp with suffixes `_AEB-1`, `_AEB0`, `_AEB+1` (e.g., `FRMLN_261229_143502_AEB-1.dng/.jpg`); gallery pairs each suffix stem and shows an `AEB` pill on each tile. A `CANCEL` chip visible during the burst aborts remaining frames and keeps completed frames; a mid-burst error keeps completed frames, reports the failure, and resets to idle. Turning `AEB` off mid-burst stops remaining frames after current. C2PA manifests follow §4.5 with `frmln.aeb` parameter.
- **Intervalometer:** Configuration sheet in Quick Settings: `Interval` integer seconds `1–3600` (default 5 s), `Shots` integer count `1–999` (default 10), `Start` / `Stop`. While armed/running, firing follows `t_n = t0 + n · interval` on `SystemClock.elapsedRealtime()`; each shot executes the full current still pipeline (respecting exposure mode, look, ratio, RAW-Only, User LUT, aperture assist). If the pipeline is busy at `t_n`, the shot fires immediately on the next IDLE and the subsequent schedule is shifted by the observed delay (no overlapping captures, no dropped shots). Status chip shows `INT 5s · 03/10` with countdown ring around the shutter and a `Stop` action; screen stays on (`FLAG_KEEP_SCREEN_ON`). `Stop`, `onPause`/background, screen-off, or camera disconnect cancels the sequence immediately, preserves completed captures, and clears armed state (no background foreground service in v1.2). `AEB` and `Intervalometer` are mutually exclusive: arming one disarms the other; both use the single-flight capture lock.
- **Acceptance:** `MultiFrameControllerTest` (AEB offset math and clamping per P/S/M, filename suffixes, cancel/partial-results, single precapture, RAW-Only compatibility) and `IntervalometerTest` (fake clock: drift-corrected schedule, busy-delay shift, completion progress state, cancel/background, mutual exclusion). On-device verification: AEB bracket exposures within `±0.05 EV` of targets (where hardware permits), 10-shot interval run at 5 s has zero overlaps and ≤ 50 ms jitter.
