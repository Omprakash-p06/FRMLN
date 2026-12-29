# Software Requirements Specification (SRS) — FRMLN (Frameline)

**Document Version:** 1.0.0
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
- Both the application binary (`.apk`/`.aab`) and exported photos (C2PA Content Credentials) are cryptographically signed under FRMLN's own identity.

### 1.3 Scope & Boundaries
- **In Scope:** Rear still photography (`RAW_SENSOR` + companion graded JPEG), full manual/priority exposure control, tap-to-focus/metering, variable aperture where hardware supports it, live GPU preview looks, 6-step aspect-ratio framelines, `MediaStore` + `FileProvider` film roll, APK/AAB release signing, and C2PA photo provenance signing.
- **Out of Scope (v1.0):** Video recording, front-camera RAW capture, cloud photo sync, social sharing feeds, in-app purchases/subscriptions.

---

## 2. System Architecture & End-to-End Dataflow

```text
[Physical Sensor]
       |
       v (Camera2 CaptureSession - HandlerThread)
+--------------------+     60fps      +-------------------------------+
| Preview Surface    | -------------> | Live Preview Look Renderer    | -> Compose Viewfinder
+--------------------+                +-------------------------------+
       |
       | Shutter (UI / Volume Key) -> Precapture AE/AF Lock -> Single-Flight Capture
       v
+--------------------+
| ImageReader        |  ImageFormat.RAW_SENSOR (16-bit 1-plane Bayer, maxImages = 2)
| + TotalCaptureResult|  + CameraCharacteristics
+--------------------+
       |
       +---> [Branch A: DngWriter (IO Dispatcher)]
       |        DngCreator.writeInputStream(...) + Orientation + Crop + Optional Location
       |        -> MediaStore: Pictures/FRMLN/FRMLN_yyMMdd_HHmmss.dng
       |
       +---> [Branch B: RawMetadataExtractor + ColorMatrixSolver]
                Extracts blackLevel[4], whiteLevel, preCorrectionActiveArray,
                STATISTICS_LENS_SHADING_MAP, SENSOR_NEUTRAL_COLOR_POINT,
                SENSOR_COLOR_TRANSFORM1/2, SENSOR_CALIBRATION_TRANSFORM1/2,
                SENSOR_NOISE_PROFILE -> computes cameraToProPhoto (3x3)
                       |
                       v (Dedicated Single-Thread WebGPU Dispatcher)
                [BandedDevelopEngine: Horizontal Strips (bandRows = 64, 2-row halo)]
                  Pass 1 (develop.wgsl): Black/White -> Lens Shading -> 5x5 Demosaic -> WB -> ProPhoto RGB
                  Pass 2 (spatial.wgsl): Separable Blur -> Guided Filter -> Noise-Scaled Chroma Denoise
                  Pass 3 (grade.wgsl)  : Exposure -> Percentile Filmic Curve -> 3D LUT -> sRGB -> 256-bin Histogram
                       |
                       v (BufferUsage.MapRead + mapAsync -> Strip Stitch -> Frameline Crop)
                [JpegExifWriter] (64 KB APP1 Segment Guard, Unsigned Rational EXIF)
                       |
                       v (Background Provenance Worker)
                [ProvenanceSigner (c2pa-android, ES256 StrongBox/KeyStore)]
                       -> MediaStore: Pictures/FRMLN/FRMLN_yyMMdd_HHmmss.jpg
```

---

## 3. Cross-Device 6-Step RAW Normalization Specification

To guarantee that a Sony IMX/LYT sensor, a Samsung GN/HP sensor, and an OmniVision sensor produce matching color and tonality under the same FRMLN look, **Stages 1–5 must execute identically on every device before any creative look (`grade.wgsl`) runs**:

### Stage 1 — Linear Energy Normalization
- **Camera2 Inputs:** `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, `SENSOR_BLACK_LEVEL_PATTERN` (4-element CFA pattern) / `SENSOR_DYNAMIC_BLACK_LEVEL`, `SENSOR_INFO_WHITE_LEVEL` (fallback `1023`/`4095`/`16383` per bit depth).
- **Math:** For each 16-bit raw pixel $R(x, y)$ at CFA channel $c \in \{0, 1, 2, 3\}$:
  $$L(x, y) = \operatorname{clamp}\left(\frac{R(x, y) - B_c}{W - B_c},\ 0.0,\ 1.0\right)$$
- **Invariant:** Aligns all 10-bit, 12-bit, and 14-bit sensors onto a physically linear $[0.0, 1.0]$ photon-energy scale.

### Stage 2 — Per-CFA-Channel Lens Shading Correction
- **Camera2 Inputs:** `CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE = ON` -> `CaptureResult.STATISTICS_LENS_SHADING_MAP` (4-channel `[R, Ge, Go, B]` gain grid of dimensions $G_w \times G_h$).
- **Math:** Map pixel coordinate $(x, y)$ normalized over `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE` to UV $(u, v) \in [0, 1]^2$, bilinearly sample channel $c$'s gain $g_c(u, v)$, and compute $L'(x, y) = L(x, y) \cdot g_c(u, v)$.
- **Fallback:** If a device omits `STATISTICS_LENS_SHADING_MAP`, substitute a $1 \times 1$ identity gain map `[1.0, 1.0, 1.0, 1.0]` and log a capability warning.

### Stage 3 — Deterministic Bayer Demosaicing
- **Camera2 Inputs:** `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` (`RGGB`, `GRBG`, `GBRG`, `BGGR`).
- **Algorithm:** 5x5 edge-aware Malvar-He-Cutler linear demosaic in `develop.wgsl`, requiring a 2-row top/bottom overlap halo on each horizontal strip so strip seams are mathematically impossible.

### Stage 4 — White-Balance Neutralization
- **Camera2 Inputs:** `CaptureResult.SENSOR_NEUTRAL_COLOR_POINT` (3 `Rational` values $[r_n, g_n, b_n]$), with fallback to `COLOR_CORRECTION_GAINS`.
- **Math:** Compute white-balance multipliers $w = [g_n / r_n,\ 1.0,\ g_n / b_n]$ and apply to demosaiced sensor RGB before color-space projection.

### Stage 5 — Dual-Illuminant Calibration to Linear ProPhoto RGB (`cameraToProPhoto`)
- **Camera2 Inputs:** `SENSOR_REFERENCE_ILLUMINANT1/2` (e.g., Standard A 2856K & D65 6500K), `SENSOR_COLOR_TRANSFORM1/2`, `SENSOR_CALIBRATION_TRANSFORM1/2`, optional `SENSOR_FORWARD_MATRIX1/2`.
- **Algorithm (`ColorMatrixSolver.kt`):**
  1. Iteratively solve the scene's correlated color temperature (CCT) from `SENSOR_NEUTRAL_COLOR_POINT` using Robertson/McCamy inversion against the dual illuminants.
  2. Linearly interpolate `ColorMatrix` ($CM$) and `CalibrationTransform` ($CC$) by inverse-CCT weight $t \in [0, 1]$.
  3. Compute `XYZ_to_Camera` $= CC \cdot CM$, invert to `Camera_to_XYZ_D50` (applying Bradford chromatic adaptation if needed), and multiply by the fixed `XYZ_D50_to_ProPhotoRGB` 3x3 matrix.
- **Invariant:** Neutral scene gray (`cameraWhite`) maps to $(1.0, 1.0, 1.0)$ within $\pm 10^{-4}$ across all illuminants.

### Stage 6 — Device-Adaptive Noise & Tone Anchoring
- **Noise Scaling:** Extract `CaptureResult.SENSOR_NOISE_PROFILE` (`Pair<Double, Double>[]` representing shot noise $S$ and read noise $O$ per channel). Pass normalized `[S, O]` into `spatial.wgsl` so high-ISO chroma denoise scales automatically to the sensor's physical noise floor.
- **Tone Anchoring:** Compute frame luminance percentiles ($P_{0.05}, P_{0.50}, P_{0.995}$) from the linear strip pass to anchor highlight roll-off and shadow recovery without hard clipping on lower-DR sensors.

---

## 4. Functional Requirements

| ID | Requirement | Detailed Behavior & Acceptance Criteria |
|---|---|---|
| **FR-01** | **Unprocessed 16-Bit RAW Capture** | Validates 1-plane `ImageFormat.RAW_SENSOR` buffer; streams `.dng` via `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)`, optional coarse location, and active frameline crop tags. Saved `.dng` opens cleanly in Darktable and Adobe Lightroom with accurate colors and orientation. |
| **FR-02** | **Manual & Priority Exposure Control** | Supports `P` (Auto), `S` (Shutter Priority), and `M` (Manual) modes. Shutter Speed, ISO, and EV Compensation adjust in exact 1/3 EV steps clamped to `CameraCapabilityProbe` hardware bounds. Double-tapping any parameter resets it to Auto (`0.0` for EV). |
| **FR-03** | **Focus, Metering & Variable Aperture** | Supports tap-to-focus/metering (`CONTROL_AF_REGIONS` / `CONTROL_AE_REGIONS` mapped to sensor coordinates), calibrated Manual Focus (`LENS_FOCUS_DISTANCE` in diopters when `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` is available), and `LENS_APERTURE` selection when `LENS_INFO_AVAILABLE_APERTURES` has $> 1$ stop. |
| **FR-04** | **Banded WebGPU RAW Development** | Develops every RAW capture into a companion `.jpg` via `androidx.webgpu` (`develop.wgsl` -> `spatial.wgsl` -> `grade.wgsl`) in horizontal strips (`bandRows = 64` + halo) without dropping viewfinder frames or exceeding memory budgets. |
| **FR-05** | **Live Preview Look** | Applies the active look (`NEUT`, `CHRM`, `MONO`) in real time to the 60 fps viewfinder preview so framing and tonal contrast match the developed JPEG. |
| **FR-06** | **6-Step Frameline Ratio Ladder** | Supports stepping up/down through `4:3`, `7:6`, `1:1`, `3:2`, `16:9`, and `2:1`. Viewfinder renders illuminated corner framelines + outer matte; developed JPEG crops cleanly to the selected ratio while the `.dng` preserves the full 4:3 sensor frame. |
| **FR-07** | **Hardware Shutter, Audio & Haptics** | Volume Up/Down triggers capture via `MainActivity.onKeyDown` without modifying media volume. Shutter release, module toggles, 1/3 EV vernier ticks, and all 6 frameline ratio transitions emit distinct original synthesized mechanical sounds (`SoundPool`) and haptic detents. |
| **FR-08** | **64 KB EXIF APP1 Guard & Film Roll** | Serializes unsigned rational EXIF metadata safely without exceeding the 64 KB JPEG APP1 segment limit. Film-roll gallery displays paired `.dng`/`.jpg` badges, exposure EXIF strip, C2PA badge, and shares untouched file bytes via `FileProvider`. |
| **FR-09** | **Dual Signing (APK + C2PA Photos)** | Release builds sign with our PKCS12 keystore (`_keys/frmln-release.jks`). Exported JPEGs/DNGs embed ES256 C2PA `c2pa.created` manifests via `c2pa-android` (`claim_generator = "FRMLN/<versionName>"`) with honest UI badges (`StrongBox Local`, `KeyStore Local`, `C2PA Verified`, `Unsigned`). |
| **FR-10** | **OEM Capability & Driver Fallback** | Probes hardware capabilities at startup and gracefully degrades missing features (`RAW_SENSOR`, `STATISTICS_LENS_SHADING_MAP`, manual focus, variable aperture, StrongBox). Runs a deterministic synthetic Bayer `GpuSelfTest` on startup; falls back cleanly to DNG-only capture if Vulkan/Dawn fails. |

---

## 5. Non-Functional Requirements

| Category | Requirement | Target / Verification Metric |
|---|---|---|
| **Latency** | Shutter release to next-shot ready | $< 150\ \text{ms}$ (single-flight lock released immediately after `Image` buffer handoff) |
| **Latency** | 12 MP banded GPU JPEG development | $< 800\ \text{ms}$ on mid-range Snapdragon/Dimensity GPUs |
| **Latency** | Startup `GpuSelfTest` | $< 250\ \text{ms}$ |
| **Latency** | Audio/haptic feedback on dial/ratio step | $< 20\ \text{ms}$ via preloaded `SoundPool` |
| **Memory** | Peak GPU + native intermediate memory | $< 80\ \text{MB}$ even on 50 MP sensors (`bandRows = 64`, immediate `image.close()`, `DngCreator.writeInputStream`, `ComponentCallbacks2` cache trim) |
| **Stability** | Burst resilience | 5 consecutive rapid shots complete with 0 `ImageReader` stalls, 0 ANRs, and 0 OOMs |
| **Code Quality** | Static analysis & test gates | 0 `detekt` issues (`maxIssues: 0`), 0 `ktlint` errors, 0 `lintDebug` errors, 100% unit test pass rate |

---

## 6. Dual Signing & Provenance Security Model

### 6.1 Application Binary Signing (APK / AAB)
- **Keystore:** Private PKCS12 RSA-4096 keystore stored outside Git at `../_keys/frmln-release.jks`.
- **Configuration:** `app/build.gradle.kts` loads credentials from gitignored `keystore.properties` or CI environment variables (`FRMLN_KEYSTORE_PATH`, `FRMLN_STORE_PASSWORD`, `FRMLN_KEY_ALIAS`, `FRMLN_KEY_PASSWORD`). Debug builds compile with zero signing setup.
- **Distribution:** Direct APK releases use APK Signature Scheme v2/v3; Google Play releases upload `.aab` bundles signed with this key as the **Upload Key** under Google Play App Signing.

### 6.2 Photo Provenance Signing (C2PA)
- **Tier 1 — Local Device Signing (Offline, Immediate):** Generates an EC P-256 key inside Android **StrongBox** (falling back to **Android Keystore**) paired with a local self-signed X.509 certificate chain. Guarantees cryptographic tamper-evidence (any pixel/EXIF modification invalidates the ES256 signature). UI displays `StrongBox Local` or `KeyStore Local`—never misrepresenting local certs as CA-verified.
- **Tier 2 — Attested CA-Backed Signing (Public Trust Path):** Generates a StrongBox EC P-256 key + Certificate Signing Request (CSR) bundled with an **Android Key Attestation** certificate chain. An FRMLN attestation backend verifies (a) Google hardware attestation root, (b) StrongBox security level, and (c) our release APK signing certificate SHA-256 digest, then issues a short-lived leaf certificate chained to a recognized C2PA Trust List CA. UI displays `C2PA Verified`.

---

## 7. Error Handling & OEM Quirk Matrix

| Failure Mode | Detection | Recovery / User Feedback |
|---|---|---|
| Device lacks `CAPABILITIES_RAW` | `CameraCapabilityProbe` at startup | Surface non-crashing capability banner; disable RAW toggle cleanly |
| `STATISTICS_LENS_SHADING_MAP` null | `RawMetadataExtractor` | Substitute 1x1 identity gain map `[1, 1, 1, 1]`; log diagnostic |
| Precapture AE/AF lock timeout | 1.5s timeout on `CaptureSession` callback | Proceed with immediate `RAW_SENSOR` capture using current AE/AF state |
| Vulkan/Dawn `GpuSelfTest` failure | Pixel tolerance check $> \epsilon$ or Dawn exception | Disable GPU JPEG develop; save `.dng` only and display driver diagnostic badge |
| `ComponentCallbacks2.TRIM_MEMORY_*` | Application memory callback | Release transient GPU staging buffers, LUT caches, and thumbnail bitmaps |
| StrongBox unavailable on device | `StrongBoxUnavailableException` | Fall back transparently to `KeyStoreSigner` (`KeyStore Local`) |