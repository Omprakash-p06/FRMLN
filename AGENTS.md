# FRMLN — Repository Agent Instructions

## Project Context
**FRMLN (`com.frmln.camera`)** is a native Android manual still camera built in **Kotlin + Jetpack Compose**, **Camera2 (`ImageFormat.RAW_SENSOR` + `DngCreator`)**, **Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06` / Dawn Vulkan)**, and **C2PA Content Credentials (`c2pa-android:0.1.2`)**.

The goal is to bypass OEM ISP over-sharpening and HDR flattening by capturing unprocessed 16-bit Bayer RAW (`.dng`) files and developing consistent, film-graded companion `.jpg` images on-device through a banded WebGPU compute pipeline, controlled via a machined modular single-screen HUD.

## Authoritative Documentation
Read these before modifying architecture, dependencies, shaders, UI, or signing:
- `docs/SRS.md` — Complete requirements (v1.2.0), §9 **normative** mathematical/physics pipeline (normalization, lens shading, exact demosaic kernels, dual-illuminant calibration, spatial filters, tetrahedral LUT, exposure/aperture math), §10 scope-additions behavioral contracts (RAW-Only, gestures, deck remap/presets, aperture assist, User LUT, preview overlays, multi-frame), error handling, and signing security model.
- `docs/IMPLEMENTATION_PLAN.md` — Threading model, Math-to-Module Wiring table, package-level tasks, verification gates, and dual signing architecture.
- `docs/UI_SPEC.md` — Machined modular HUD, design tokens, mode state machine, compact 3-primitive logo, 6-step ratio math, direct viewfinder gestures, remappable deck/presets, User LUT sheet, overlays, quick settings, vernier physics, and synthesized mechanical audio.

## Git & GitHub Account Policy (Mandatory)
This machine switches between multiple GitHub accounts. **Every commit, push, PR, and `gh` command for this repository MUST use the personal account `Omprakash-p06` over HTTPS:**
- Before any `git commit`, verify repo-local identity (`git config --local user.name` == `Omprakash-p06` and repo-local `user.email` is set — never rely on global work identity).
- Before any `git push` or `gh` CLI call, verify `gh auth status` shows `Omprakash-p06` as the active `github.com` account (protocol: `https`). If another account is active, run `gh auth switch --hostname github.com --user Omprakash-p06` first.
- Never print, log, or commit GitHub tokens (`gho_*`), keystores, or passwords.

## Technical Invariants

### 1. Cross-Device 6-Step RAW Normalization (Exact — `docs/SRS.md` §9)
All creative grading (`grade.wgsl`, built-in looks, User `.cube` LUTs) must operate strictly on device-independent linear **ProPhoto RGB** produced by the exact §9 math (float32 shaders, float64 solver math; matrices row-major, column vectors):
1. **Linear energy normalization (§9.1):** per-channel black (`SENSOR_DYNAMIC_BLACK_LEVEL` precedence, else `SENSOR_BLACK_LEVEL_PATTERN` `[R, Gr, Gb, B]`) and `x = clamp((p - B_c) / max(W - B_c, 1), 0, 1)` on tightly packed 16-bit `RAW_SENSOR` aligned to `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`; white fallback `1023/4095/16383/65535`.
2. **4-channel bilinear lens shading (§9.2):** `STATISTICS_LENS_SHADING_MAP` with `MODE_ON`, channel order `[R, Ge, Go, B]` selected by CFA site, normalized pre-correction coordinates, edge-clamped bilinear sample, gains applied (never inverted/re-normalized), float headroom above `1.0`; missing/non-positive gain falls back to identity `[1,1,1,1]`.
3. **Exact `/16` Malvar-He-Cutler 5×5 demosaic (§9.3):** `K_G_at_RB` (center 8), `K_RB_at_G_h` (center 10, transpose `_v` for the vertical case), `K_R_at_B_or_B_at_R` (center 12); runtime CFA selection for `RGGB`/`GRBG`/`GBRG`/`BGGR`, edge-replicated 2-row halo, negative clamp only. No approximated or truncated kernels.
4. **White-balance neutralization + CCT blend (§9.4):** `w = (g_n/r_n, 1, g_n/b_n)` with `COLOR_CORRECTION_GAINS` fallback; scene CCT via McCamy clamped to `[min(T1,T2), max(T1,T2)]`; inverse-CCT weight `g = clamp((1/T - 1/T2)/(1/T1 - 1/T2), 0, 1)` (single illuminant `g = 1`); `M(g) = (1-g)M2 + gM1` for `CM`/`CC`/`FM`; forward-matrix precedence (D50-referred, no extra adaptation) else color matrix + Bradford `T→D50`; exact `XYZ_D50 → linear ProPhoto` matrix; fallback sRGB→D65→Bradford D50 marked `uncalibrated`.
5. **Quantization/correction transforms** (`SENSOR_COLOR_TRANSFORM1/2`, `SENSOR_FORWARD_MATRIX1/2`, `SENSOR_CALIBRATION_TRANSFORM1/2` and reference-illuminant CCTs queried with the `SENSOR_` prefix; `diag(w) · cameraWhite = (1,1,1)`; neutral maps to `(1,1,1)` in linear ProPhoto within `±1e-4` across `[2856 K, 6500 K]`).
6. **Spatial restoration (§9.5–9.6):** `SENSOR_NOISE_PROFILE` variance `σ²(x) = S·x + O`; opponent `Y/C1/C2`; 5×5 edge-weighted chroma denoise (`σ_s = 1.5`, `k_n = 8.0`, `α ≤ 0.85`) with bit-exact luma; self-guided log-luminance filter `I = log2(Y + 1e-4)` with `r = clamp(round(min(W,H)/512), 2, 4)`, `ε = 0.01`; percentile anchors `P05/P50/P99.5`; shadow `s = 0.25`, highlight `h = 0.5`, clarity `κ = 0.15`; ratio-preserving recombination.
7. **Grade order (§9.7 — normative):** exposure push `2^ev` → percentile filmic curve → built-in 33³ linear base look (trilinear) → exact `ProPhoto → linear sRGB (D65)` matrix → exact piecewise sRGB OETF (`12.92c` / `1.055c^(1/2.4) - 0.055`; never `c^(1/2.2)`) → optional User LUT tetrahedral 4-fetch/6-tetrahedron in encoded sRGB → intensity mix `(1-μ)e_pre + μ e_lut` → quantize `floor(clamp·255 + 0.5)` → pre-overlay 256-bin histogram.

### 2. Camera2, EXIF & Memory Safety
- Handle full precapture AE/AF lock sequencing with timeout fallback before firing `RAW_SENSOR` capture requests.
- Stream `.dng` files using `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)` and active frameline crop tags.
- Guard JPEG EXIF / APP1 segment serialization against the 64 KB APP1 segment limit and preserve exact unsigned rational EXIF tags without stripping provenance segments.
- Always call `image.close()` immediately after copying/handing off the `RAW_SENSOR` plane to prevent `ImageReader` session stalls.
- Support `setFocusAndMeteringPoint`, live preview looks (`NEUT`, `CHRM`, `MONO`), and aperture control only when `LENS_INFO_AVAILABLE_APERTURES` exposes multiple stops; fixed-aperture devices never send `LENS_APERTURE`.
- **RAW-Only (`§10.1`):** `CaptureFormat` persists; in `RAW_ONLY`, `CapturePolicy` guarantees Branch B (`BandedDevelopEngine`/JPEG/GPU resources) is **never** scheduled while the shared precapture → RAW handoff → spool → DNG streaming → tag patch → C2PA → MediaStore path runs unchanged. Toggle applies to subsequent captures only and remains available when GPU development is unavailable.
- **Exposure & aperture assist (`§9.8`):** `ExposureController` uses `EV_100` and exact 1/3 EV `2^{k/3}` snapping/clamping; S-mode `ApertureAdvisor` computes `N_req = sqrt(t·2^(E-c)·S0/100)`, selects the widest stop if `N_req <= N_1`, else the smallest stop `>= N_req`, else clamps at `N_m` + `AccentAmber` warning, and auto ISO `S_req = clamp(S0·(N*/N_req)², Smin, Smax)`; `P` omits `LENS_APERTURE`, `M` uses manual stop, manual `AP` override bypasses assist, `m <= 1` disables and hides `AP`.
- **Multi-frame (`§10.7`):** `AEB` is a single-flight 3-frame `-1 / 0 / +1 EV` RAW burst with per-mode offset/clamp rules, one precapture before frame `-1`, suffixes `_AEB-1`/`_AEB0`/`_AEB+1`, cancel keeps completed frames; `Intervalometer` is `1–3600 s` / `1–999` shots scheduled on `elapsedRealtime()`, drift-corrected, no overlapping captures, stops on background/screen-off/camera disconnect, no background service. `AEB` and `Intervalometer` are mutually exclusive; both respect `RAW-Only`.

### 3. Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06`)
- Pin all `GPUDevice` and `GPUQueue` calls to a single dedicated `CoroutineDispatcher` (`createWebGpu`).
- Use nested `.Builder` descriptor classes and wrap shader compilation/dispatch in `pushErrorScope()` / `popErrorScope()`.
- Process high-MP frames in horizontal strips (`bandRows = 64`) with the fused per-side halo `r + 2` raw rows (≤ 76 input rows/band for `r = 4`); working set ≤ 3 RGBA16F band buffers + 1 RGBA8 band + 33³ base LUT + optional User LUT (~4.4 MB) ≈ 23–28 MB; release transient GPU buffers on `ComponentCallbacks2` (`onTrimMemory` / `onLowMemory`).
- Run a deterministic synthetic Bayer `GpuSelfTest` on startup before enabling GPU development, including vectors for Malvar `/16` kernels, lens shading, guided-filter flat invariance, tetrahedral LUT identity/neutral axis/shared-face continuity, exact OETF, Sobel peaking, and `>= 0.98` zebra threshold; on failure fall back cleanly to DNG-only/RAW-Only.
- **User LUT (`§9.7`, `§10.5`):** parse Adobe Cube 1.0 on `Dispatchers.IO` (R-fastest `i + N·j + N²·k`, `N ∈ {17,33,65}`, `DOMAIN_MIN/MAX`, finite data, `16 MiB` input cap, all-or-nothing rejection); store as float32 RGB + JSON metadata atomically under app-scoped `filesDir/luts/`, max 8 LUTs, never persist SAF URIs; upload as `texture_3d<f32>` `rgba32float` read by integer `textureLoad` (no sampler); preview and develop share the identical lattice/domain/tetrahedral branch/mix; `.dng` bytes are never altered.
- **Preview overlays (`§10.6`):** Focus Peaking (`#FF5A1F`, Sobel 3×3 on encoded luma, `m/4`, `α = clamp((m-0.10)/0.20,0,1)·0.85`, `MF` only) and Highlight Zebras (`max(R,G,B) >= 0.98`, `((x+y) mod 8) < 3`, 85% `#F2F2F0`) are preview-pass only, never affect DNG/JPEG bytes, thumbnails, or histogram statistics; zebra mask evaluated on pre-overlay pixels and applied after peaking.

### 4. UI, Branding & Audio (`docs/UI_SPEC.md`)
- Machined modular deck: `#0D0E11` chassis, `#181A1F` `8dp`-rounded cards, `5dp` recessed gutters, `1dp` `#262930` bevel, `#FF5A1F` International Orange active accent, `#F2F2F0` Bone White readouts, `IBM Plex Mono` tabular numerals (`tnum`), `Inter` micro-labels.
- Horizontal vernier scrubbing inside modular tiles (`EV`, `SS`, `ISO`, `FOCUS`), concentric dual-ring shutter, illuminated corner framelines across the 6-step ratio ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`).
- **Direct viewfinder gestures (`§10.2`):** horizontal ratio scrub (`|dx| >= 12dp`, `|dx| > 1.5·|dy|`, outside `24dp` edge zones, `48dp` detents, left = forward, wraps) preserves tap-to-focus (`< 8dp`); left edge (within `24dp` viewport) = Film Roll (Phase 2), right edge = Quick Settings (Phase 1), trigger `>= 64dp` or `>= 600dp/s`; cancel aborts; viewport-local zones never block system gestures.
- **Deck & presets (`§10.3`):** long-press `500ms` remaps a card to its native function or one of `WB`, `GRID`, `PRESET`, `AP`, `HISTO`, `PEAK`, `ZEBRA` with unique swap and `Reset deck` (defaults Row 3 `WB`/`GRID`); built-in presets (`Slow Shutter — Water`, `Slow Shutter — Light Trails`, `Action Freeze`, `Street Mono`, `Neutral Document`) apply their full bundle atomically with hardware clamping and manual edits switch to `Custom`.
- **Compact 3-primitive logo** (top-left `┌` + bottom-right `┘` bone-white brackets framing a centered solid `#FF5A1F` dot; full poster in `assets/logo/frmln-poster.svg`).
- **Original synthesized mechanical `.wav` sound effects** via `SoundPool` for shutter, module clicks, vernier ticks, and all 6 frameline ratio transitions; gesture/remap/preset/sheet events reuse these originals (no third-party audio/assets); all tokens, typography, layout, and error/status surfaces follow `docs/UI_SPEC.md`.

### 5. Dual Signing Rules
- **APK/AAB Signing:** `app/build.gradle.kts` reads gitignored `keystore.properties` or `FRMLN_KEYSTORE_*` env vars pointing to `../_keys/frmln-release.jks`. Never commit keystores, certificates, or passwords; keep debug builds compiling without release credentials.
- **C2PA Photo Signing:** Use `c2pa-android` (`Builder`, `Signer`, `StrongBoxSigner`, `KeyStoreSigner`, ES256) with claim generator `FRMLN/<versionName>`. JPEG `c2pa.adjustedColor` records `frmln.look`, `frmln.ratio`, and when applicable `frmln.lut` (title + lattice SHA-256), `frmln.lutMix` (integer `0`–`100`), and `frmln.aeb` (`-1`/`0`/`+1`); DNG carries `c2pa.created` only. Surface honest UI badges (`StrongBox Local`, `KeyStore Local`, `C2PA Verified`, `Unsigned`).

### 6. Quality Gates
Every milestone and PR must pass:
```bash
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest
```
