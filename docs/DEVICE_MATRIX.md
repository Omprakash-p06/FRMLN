# FRMLN — Hardware & Device Validation Matrix (`DEVICE_MATRIX.md`)

Tracks physical Camera2 RAW, WebGPU, OIS, multi-lens enumeration, C2PA signing, and JPG+RAW combiner measurements across target Android device classes.

---

## 1. Verified Physical Devices

| Field | `Nothing A059` (Primary Reference Test Unit) |
|---|---|
| **Device / ABI / OS** | `Nothing A059` (`arm64-v8a`), `1080×2392`, Android API 35+ |
| **Rear RAW Lenses Detected** | 3 physical rear RAW+OIS lenses (logical wrapper `id=4` cleanly deduplicated):<br>• **`15MM`** (`id=2`, `f = 1.64mm`, RAW, OIS)<br>• **`24MM`** (`id=0`, `f = 5.56mm`, `4080×3072` RAW, OIS)<br>• **`47MM`** (`id=3`, `f = 7.10mm`, `4096×3072` RAW, OIS) |
| **CFA / White Level** | `RGGB` / `GBRG`, 10-bit RAW (`1023`), active `SENSOR_BLACK_LEVEL_PATTERN` + `STATISTICS_LENS_SHADING_MAP_MODE_ON` |
| **Live Preview Stream** | `2048×1536` (`4:3`, crisp full-res `SurfaceTexture`), `OIS=ON`, `EIS=OFF` |
| **Lens Switch Latency** | `~100 ms` clean sequential `closeAsync` teardown + reopen (0 HAL eviction crashes) |
| **Aperture Stops** | Fixed per lens (`f/1.88` main) — variable-aperture advisor cleanly hidden |
| **WebGPU Self-Test** | `97–111 ms` (`< 250 ms` budget, all 4 Bayer layouts + strip boundaries verified) |
| **12 MP Single-Shot Develop** | `824 ms` GPU develop (optimized down from `2,686 ms`); full end-to-end save `~3.5 s` (capture + DNG + GPU + JPEG + C2PA + MediaStore) |
| **C2PA Hardware Tier** | `StrongBox / KeyStore Local` (`ES256`, `c2pa-android 0.1.2`); external reader verified `Valid` on `.jpg`, `.dng`, and combined master; 1-bit tamper test failed validation as expected |
| **Multi-Frame (AEB & Intervalometer)** | Verified in Phase 3 (see [VERIFICATION_LOG.md](VERIFICATION_LOG.md)) |
| **JPG + RAW Combiner** | Verified on live `Nothing A059` captures (see [VERIFICATION_LOG.md](VERIFICATION_LOG.md)) |
| **Known OEM Quirks Handled** | Logical multi-camera wrapper deduplication (`id=4` wrapping `[2,0,3]`); `ro.product.model` fallback; 10-bit sensor active-array crop parity |

---

## 2. Target Device Expansion Matrix (Pending Physical Hardware Access)

| Device Class | Expected Camera2 / OEM Quirks Covered in Code | Status |
|---|---|---|
| **Google Pixel (Tensor / Pixel 7–9)** | Clean Camera2 `RAW_SENSOR` (`10–12 bit`), StrongBox ES256, `CONTROL_POST_RAW_SENSITIVITY_BOOST`, reliable `STATISTICS_LENS_SHADING_CORRECTION_MAP` | Pending physical device run |
| **Samsung Galaxy S / Ultra Series** | High-MP RAW streams, vendor logical IDs, aggressive lens shading gain maps, variable/multi-lens switching | Pending physical device run |
| **OnePlus / OPPO / realme** | Market-name system properties, quantized shutter/ISO ladders, `OIS` + `EIS` mutual exclusion | Pending physical device run |
| **Xiaomi / vivo (Variable Aperture Class)** | `LENS_INFO_AVAILABLE_APERTURES` > 1 stop (`ApertureAdvisor` stop-down/open-up clamping), optional missing lens-shading map fallback (`1×1` identity) | Pending physical device run |

---

## 3. Fault-Injection & Resilience Coverage (SRS §7)

| Failure Mode | Engineered Fallback / Guard | Verified By |
|---|---|---|
| Missing `STATISTICS_LENS_SHADING_CORRECTION_MAP` or gain `< 1.0` | Identity `1×1` gain grid fallback | `RawFrameTest` + GPU pipeline guard |
| Missing `COLOR_CORRECTION_GAINS` / off-locus neutral | Bracketed 48-step CCT solver + neutral fallback | `ColorMatrixSolverTest` |
| WebGPU unavailable / self-test `> 250 ms` | Automatic `RAW-ONLY` DNG capture fallback; shutter stays enabled | `GpuSelfTestTest`, `CameraUiStateTest` |
| APP1 EXIF segment `> 65,535` bytes | Hard byte-cap guard before JPEG publish | `ExifApp1GuardTest` |
| Camera session eviction (`ERROR_CAMERA_IN_USE`) | Bounded exponential retry backoff (`1s -> 2s -> 4s -> 8s`) | `CameraSessionController` |
| StrongBox unavailable (`StrongBoxUnavailableException`) | Transparent fallback to Android TEE `KeyStoreSigner` (`KEYSTORE_LOCAL`) | `PhotoCredentials` |
| AEB / Intervalometer mutual exclusion & interruption | Arming one disarms the other; cancel/pause retains completed frames & resets armed state | `MultiFrameControllerTest`, `IntervalometerTest`, `MultiFrameOrchestrator` |
| Invalid / corrupt / oversize `.cube` LUT | Atomic reject; active LUT untouched | `CubeLutParserTest`, `CubeLutStoreTest`, instrumented test |
| C2PA signature mismatch / unsigned pair on `MERGE` | Verifies both identities via `PhotoCredentials.signerIdentity`; marks badge `VERIFIED MERGE` only when both signatures match | `RawJpgCombiner`, `C2paManifestBuilderTest` |
