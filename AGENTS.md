# FRMLN — Repository Agent Instructions

## Project Context
**FRMLN (`com.frmln.camera`)** is a native Android manual still camera built in **Kotlin + Jetpack Compose**, **Camera2 (`ImageFormat.RAW_SENSOR` + `DngCreator`)**, **Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06` / Dawn Vulkan)**, and **C2PA Content Credentials (`c2pa-android:0.1.2`)**.

The goal is to bypass OEM ISP over-sharpening and HDR flattening by capturing unprocessed 16-bit Bayer RAW (`.dng`) files and developing consistent, film-graded companion `.jpg` images on-device through a banded WebGPU compute pipeline, controlled via a machined modular single-screen HUD.

## Authoritative Documentation
Read these before modifying architecture, dependencies, shaders, UI, or signing:
- `docs/SRS.md` — Complete requirements (v1.3.0), §9 **normative** mathematical/physics pipeline (normalization, lens shading, exact demosaic kernels, dual-illuminant calibration, spatial filters, tetrahedral LUT, exposure/aperture math), §10 scope-additions behavioral contracts (RAW-Only, gestures, deck remap/presets, aperture assist, User LUT, preview overlays, multi-frame), error handling, and signing security model.
- `docs/IMPLEMENTATION_PLAN.md` — Threading model, Math-to-Module Wiring table, package-level tasks, verification gates, and dual signing architecture.
- `docs/UI_SPEC.md` — Machined modular HUD, design tokens, mode state machine, compact 3-primitive logo, 6-step ratio math, direct viewfinder gestures, remappable deck/presets, User LUT sheet, overlays, quick settings, vernier physics, and synthesized mechanical audio.
- `docs/UI_UX_STANDARDS.md` — Mandatory UI/UX engineering and interaction standards (hairline grid cohesion, integrated shutter design, geometric tabular typography, strict mode-lock feedback, system navigation gesture exclusion, coalesced smooth controls, and look traceability).
- `docs/TESTING_AND_PR_STANDARDS.md` & `CONTRIBUTING.md` — Mandatory 4-pillar automated testing architecture (Kotest + Turbine + PITest, headless WGSL + `tint`, Paparazzi/Roborazzi + instrumented DNG/C2PA round-trips, Konsist + strict Detekt), PR-only merge policy, required test results & UI screenshots, and cyclic commit workflow.
- `docs/VERIFICATION_LOG.md` — Living record of all executed tests, simulation results, real-DNG lab findings, and open hardware verification items.
- `docs/adr/` — Accepted Architecture Decision Records (quality-first policy, deferred develop queue, editor zoom/control order, Mono Pro watermark, CPU fallback responsiveness, versioning/release). Read the relevant ADR before changing that area and add a superseding ADR for any decision change.

## Git & GitHub Account Policy (Mandatory)
This machine switches between multiple GitHub accounts. **Every commit, push, PR, and `gh` command for this repository MUST use the personal account `Omprakash-p06` over HTTPS:**
- Before any `git commit`, verify repo-local identity (`git config --local user.name` == `Omprakash-p06` and repo-local `user.email` is set — never rely on global work identity).
- Before any `git push` or `gh` CLI call, verify `gh auth status` shows `Omprakash-p06` as the active `github.com` account (protocol: `https`). If another account is active, run `gh auth switch --hostname github.com --user Omprakash-p06` first.
- Never print, log, or commit GitHub tokens (`gho_*`), keystores, or passwords.

## Technical Invariants

### 1. Cross-Device 6-Step RAW Normalization (Exact — `docs/SRS.md` §9)
Treat SRS §§9.1–9.9 as normative. Use Double for the color solver and f32 for shader arithmetic. Keep reference accuracy distinct from half-float storage and display quantization.
1. Validate RAW16 stride, sensor origin and CFA parity. Select dynamic black (four mosaic sites, zero allowed) and white independently before static fallback. Preserve signed `(p−B_c)/(W−B_c)` through spatial filtering.
2. Request shading map mode ON and read the matching `STATISTICS_LENS_SHADING_CORRECTION_MAP`. Apply bilinear R/Ge/Go/B gains in registered sensor coordinates, with identity fallback.
3. Use the four exact /16 Malvar kernels, phase-preserving reflection and two real neighboring rows per side. Test all CFA layouts, signed ramps and band seams.
4. Normalize the camera neutral once by maximum. Iterate reciprocal-temperature matrix blending with §9.4 bounded uv projection. Apply the shared highlight guard then either forward with inverse calibration and reference gains or inverse color chain with Bradford and scene-Y normalization.
5. Check `X·W50=1` and `M·1=1` with §9.4 working whites. Apply one combined camera-to-ProPhoto transform. Preserve original DNG calibration. Require §9.9 neutral fixtures before any look.
6. Use guarded normalized noise, orthonormal chroma residuals and untouched Y. Compute `log2(max(Y,1e−4))`, nonnegative variance, two f32 box stages and one frame-anchored base/detail gain.
7. Grade in §9.7 order. Apply exposure and ProPhoto-to-linear-sRGB matrix, then NEUT, CHRM or MONO scalar curve with its signed 33³ direction table. Generate and reparse offline, verify monotone rays, exact sRGB OETF, encoded user cube mix, quantization and histogram before overlays.

### 2. Camera2, EXIF & Memory Safety
- Handle full precapture AE/AF lock sequencing with timeout fallback before firing `RAW_SENSOR` capture requests.
- Stream `.dng` files using `DngCreator.writeInputStream(...)` with explicit `setOrientation(...)` and active frameline crop tags.
- Guard JPEG EXIF / APP1 segment serialization against the 64 KB APP1 segment limit and preserve exact unsigned rational EXIF tags without stripping provenance segments.
- Always call `image.close()` immediately after copying/handing off the `RAW_SENSOR` plane to prevent `ImageReader` session stalls.
- Support `setFocusAndMeteringPoint`, live preview looks (`NEUT`, `CHRM`, `MONO`), and aperture control only when `LENS_INFO_AVAILABLE_APERTURES` exposes multiple stops; fixed-aperture devices never send `LENS_APERTURE`.
- **RAW-Only (`§10.1`):** `CaptureFormat` persists; in `RAW_ONLY`, `CapturePolicy` guarantees Branch B (`BandedDevelopEngine`/JPEG/GPU resources) is **never** scheduled while the shared precapture → RAW handoff → spool → DNG streaming → tag patch → C2PA → MediaStore path runs unchanged. Toggle applies to subsequent captures only and remains available when GPU development is unavailable.
- **Exposure (§9.8)** Use multiplicative shutter/ISO detents, additive compensation converted to device indices and advertised f-stops. In S AUTO choose the widest stop satisfying the ISO floor. Check raw ISO demand before clamping. Manual override bypasses steering, P omits aperture, M uses manual selection and fixed lenses hide AP. Record actual bracket exposure.
- **Multi-frame (`§10.7`):** `AEB` is a single-flight 3-frame `-1 / 0 / +1 EV` RAW burst with per-mode offset/clamp rules, one precapture before frame `-1`, suffixes `_AEB-1`/`_AEB0`/`_AEB+1`, cancel keeps completed frames; `Intervalometer` is `1–3600 s` / `1–999` shots scheduled on `elapsedRealtime()`, drift-corrected, no overlapping captures, stops on background/screen-off/camera disconnect, no background service. `AEB` and `Intervalometer` are mutually exclusive; both respect `RAW-Only`.

### 3. Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06`)
- Pin all `GPUDevice` and `GPUQueue` calls to a single dedicated `CoroutineDispatcher` (`createWebGpu`).
- Use nested `.Builder` descriptor classes and wrap shader compilation/dispatch in `pushErrorScope()` / `popErrorScope()`.
- Default to 64 output rows. Read `2+2r` RAW halo rows per side with guided filtering (up to 84 total), two per side without spatial. Test 40-row strips too. Include f32 scratch and staging in GPU <64 MB and combined <80 MB budgets. Release transient buffers on memory trim.
- Run a deterministic synthetic Bayer `GpuSelfTest` on startup before enabling GPU development, including vectors for Malvar `/16` kernels, lens shading, guided-filter flat invariance, tetrahedral LUT identity/neutral axis/shared-face continuity, exact OETF, Sobel peaking, and `>= 0.98` zebra threshold; on failure fall back cleanly to DNG-only/RAW-Only.
- **User LUT (`§9.7`, `§10.5`):** parse Adobe Cube 1.0 on `Dispatchers.IO` (R-fastest `i + N·j + N²·k`, `N ∈ {17,33,65}`, `DOMAIN_MIN/MAX`, finite data, `16 MiB` input cap, all-or-nothing rejection); store as float32 RGB + JSON metadata atomically under app-scoped `filesDir/luts/`, max 8 LUTs, never persist SAF URIs; upload as `texture_3d<f32>` `rgba32float` read by integer `textureLoad` (no sampler); preview and develop share the identical lattice/domain/tetrahedral branch/mix; `.dng` bytes are never altered.
- **Preview overlays (`§10.6`):** Focus Peaking (`#FF5A1F`, Sobel 3×3 on encoded luma, `m/4`, `α = clamp((m-0.10)/0.20,0,1)·0.85`, `MF` only) and Highlight Zebras (`max(R,G,B) >= 0.98`, `((x+y) mod 8) < 3`, 85% `#F2F2F0`) are preview-pass only, never affect DNG/JPEG bytes, thumbnails, or histogram statistics; zebra mask evaluated on pre-overlay pixels and applied after peaking.

### 4. UI, Branding & Audio (`docs/UI_SPEC.md`)
- Before any UI change read the Instrument grid contract in `docs/UI_SPEC.md` and inspect `InstrumentDeck.kt` and `VernierCell.kt` in the shared imaging theme. Camera, roll, editor, frame studio and utilities use one edge-to-edge grid with square cells and shared 1 dp lines. No separated cards, rounded controls, stock sliders, shadows or glass effects.
- Reuse the shared cells, active accent, typography, EV ruler and detent spacing. Extend the shared module first if a new primitive is needed. Keep touch targets at least 48 dp, support range semantics and test drag, reset, Back and the active accent on-device. Run `verifyInstrumentDeck` with the standard checks and record visual evidence and uncovered cases in the verification log.
- Horizontal vernier scrubbing inside modular tiles (`EV`, `SS`, `ISO`, `FOCUS`), concentric dual-ring shutter, illuminated corner framelines across the 6-step ratio ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`).
- **Direct viewfinder gestures (`§10.2`):** horizontal ratio scrub (`|dx| >= 12dp`, `|dx| > 1.5·|dy|`, outside `24dp` edge zones, `48dp` detents, left = forward, wraps) preserves tap-to-focus (`< 8dp`); left edge (within `24dp` viewport) = Film Roll (Phase 2), right edge = Quick Settings (Phase 1), trigger `>= 64dp` or `>= 600dp/s`; cancel aborts; viewport-local zones never block system gestures.
- **Deck & presets (`§10.3`):** long-press `500ms` remaps a card to its native function or one of `WB`, `GRID`, `PRESET`, `AP`, `HISTO`, `PEAK`, `ZEBRA` with unique swap and `Reset deck` (defaults Row 3 `WB`/`GRID`); built-in presets (`Slow Shutter — Water`, `Slow Shutter — Light Trails`, `Action Freeze`, `Street Mono`, `Neutral Document`) apply their full bundle atomically with hardware clamping and manual edits switch to `Custom`.
- **Compact 3-primitive logo** (top-left `┌` + bottom-right `┘` bone-white brackets framing a centered solid `#FF5A1F` dot; full poster in `assets/logo/frmln-poster.svg`).
- **Original synthesized mechanical `.wav` sound effects** via `SoundPool` for shutter, module clicks, vernier ticks, and all 6 frameline ratio transitions; gesture/remap/preset/sheet events reuse these originals (no third-party audio/assets); all tokens, typography, layout, and error/status surfaces follow `docs/UI_SPEC.md`.

### 5. Dual Signing Rules
- **APK/AAB Signing:** `app/build.gradle.kts` reads gitignored `keystore.properties` or `FRMLN_KEYSTORE_*` env vars pointing to `../_keys/frmln-release.jks`. Never commit keystores, certificates, or passwords; keep debug builds compiling without release credentials.
- **C2PA Photo Signing:** Use `c2pa-android` (`Builder`, `Signer`, `StrongBoxSigner`, `KeyStoreSigner`, ES256) with claim generator `FRMLN/<versionName>`. JPEG `c2pa.adjustedColor` records `frmln.look`, `frmln.ratio`, and when applicable `frmln.lut` (title + lattice SHA-256), `frmln.lutMix` (integer `0`–`100`), and `frmln.aeb` (`-1`/`0`/`+1`); DNG carries `c2pa.created` only. Surface honest UI badges (`StrongBox Local`, `KeyStore Local`, `C2PA Verified`, `Unsigned`).

### 6. Mandatory PR Governance, Cyclic Commits & 4-Pillar Testing (`docs/TESTING_AND_PR_STANDARDS.md`)
- **PR-Only Rule (Global):** Every commit targeting `main` MUST go through a Pull Request with green CI checks, explicit automated verification results, and screenshots/recordings proving clean working behavior and UI rendering (`.github/PULL_REQUEST_TEMPLATE.md`). Direct pushes to `main` are prohibited (`scripts/git-hooks/pre-push` + branch protection).
- **Cyclic Atomic Workflow:** Always work on a feature branch in tight verified loops: `change -> test -> commit -> next change -> repeat`. Every commit must follow Conventional Commits (`<type>(<optional-scope>): <imperative subject>`, `<= 72` chars, lowercase, no trailing period), compile, and pass local checks on its own. Keep PRs small (`< 200–400` lines, single responsibility) and enable hooks via `git config core.hooksPath scripts/git-hooks`.
- **4-Pillar Automated Testing:**
  1. *JVM Logic & State:* Kotest property-based testing (exposure, lens shading, color math, crop invariants), Cash App Turbine + `kotlinx-coroutines-test` (Camera2 & capture state machines), and PITest mutation testing on core domain packages.
  2. *GPU & Shaders:* Headless WGSL compute tests (`wgpu-native`/Dawn/SwiftShader) with synthetic 16-bit Bayer patterns across all 4 CFA layouts + static `tint`/`naga` linting in CI.
  3. *Visual & Hardware Integration:* Paparazzi/Roborazzi JVM golden-frame regression for the Compose HUD under extreme values, plus Android instrumented `DngCreator` + `c2pa-rs` StrongBox/KeyStore round-trips.
  4. *Architectural & Concurrency Static Analysis:* Konsist AST rules (no `android.*`/Camera2 leaks in pure math/color modules; `AutoCloseable` resource discipline), `ktlintCheck`, Android `lintDebug`, and strict Detekt coroutine/exception/nullability rules (`maxIssues: 0`).
- **Verification Tracking:** Record all test runs, findings, and resolved defects in `docs/VERIFICATION_LOG.md`.
- **Required Local & CI Gate:**
```bash
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon
```

- Spreadsheet rule: every control row is a four-cell GridRow of fixed CellHeight, commands keep fixed slots, the photograph takes all remaining height and no band is left unused. See docs/UI_SPEC.md Spreadsheet rules. GridRowTest and verifyInstrumentDeck must pass.

### 7. Quality-First & Performance Guardrails
- Priority order is fixed: **resolution, DNG integrity, bitrate and JPEG fidelity first; responsiveness second; speed last**. Never trade output resolution or quality for capture/develop latency. No downscale, extra crop, or lower-quality encode may be introduced for speed without a superseding ADR and explicit approval.
- Full native sensor `.dng` output (dimensions, depth, bytes) is never altered by performance work. `.dng` files remain the full-resolution source of truth.
- Deliverable JPEGs (capture companion, editor/Frame Studio export, Raw+JPG combined copy) use the shared quality-98 policy (`DEVELOP_JPEG_QUALITY = 98`; `RawJpgCombiner`/`Studio` 98). GPU and CPU developers must keep final quality identical. Preview-only caches/edge renders (`1920`/`2560` px, 512/90 thumbnail) are UI aids, never deliverables.
- Capture timing claims must separate shutter-to-RAW handoff from shutter-to-JPEG publish. `INSTANT` is a queue cadence (`0 ms`), not a reduced-quality path; `SMART_4S`/`BATCH_15S` wait before the same full-resolution developer. See ADR 0002.
- While a JPEG job is queued, UI reports `RAW saved · JPG queued` and emits `JPG saved` only from the coordinator publish event. Never imply completion before publication.

### 8. CPU Fallback Responsiveness & Memory Safety
- Keep full-resolution CPU fallback paths; slow full-resolution rendering is acceptable, UI lag is not. CPU pixel work runs only on background-priority threads (dedicated WebGPU dispatcher, develop service, editor `processor`), never on the main thread.
- CPU band/row loops must include cooperative yields (1 ms sleeps between 32-row CPU develop bands and every 16 upscaler fallback rows; `yield()` every 8 rows and `ensureActive()` in `EditorPipeline.adjust`) so cancellation and UI scheduling stay responsive. See ADR 0005.
- Respect device heap limits (test device 256 MB growth limit): keep banded passes, avoid duplicating full-resolution buffers, and verify full-resolution editor/upscale paths on-device after memory-sensitive changes.

### 9. Editor & Watermark Rules
- Editor pinch/pan uses `graphicsLayer` on a single `Image` with pure math in `EditorZoom.kt`; fit view shows the preview pass, and 1x zoomed inspection runs full-resolution (`edge = 0`) off the main thread with debounce and previous-bitmap retention. Interactive previews are capped at `MAX_INTERACTIVE_PIXELS = 16 MP` (below the 100 MB hardware Canvas draw limit); 1.5x/2x interactive inspection uses the cached 1920 px preview source and labels `UPSCALE`/`PREVIEW`, while `export = true` always renders the true full-resolution output and reports its `W×H` on save. Provide `1:1` and `Fit` keys, hold-to-compare `ORIGINAL`, and an overlay badge with pixel dimensions so output is provable. See ADR 0003 and `docs/UI_SPEC.md`.
- On every editor tab, adjustment sliders sit in the `GridRow` above option keys, four equal cells with `EmptyCell` fillers where needed; no stock sliders, cards, rounded controls or shadows.
- Watermark typography is **Mono Pro only**. `WatermarkFontStyle` must not regain a dot/dotted style; the Frame Studio row is `Mono pro`, `Accent dot`, `Signature`, `EmptyCell`. Legacy saved recipes with `DOT_TECH` parse as `MONO_PRO`. See ADR 0004.

### 10. ADRs, Versioning & Release Discipline
- Every user-visible fix or feature commit bumps both `app/build.gradle.kts` and `modules/editor/build.gradle.kts` `versionCode` and `versionName` together (`1.0.0-rc.N`, then final `1.0.0`). Docs-only work does not require a bump. See ADR 0006.
- Record durable engineering decisions in `docs/adr/NNNN-title.md` (context, decision, consequences, verification) and link them from `docs/adr/README.md`.
- Release flow: pass `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon`, build signed release artifact(s), run `scripts/verify-release.sh` with `ANDROID_HOME`, install the signed build on the physical device with adb, exercise camera/editor/frame-studio flows, record logs + screenshots in `docs/VERIFICATION_LOG.md`, then tag only after everything passes. Report blockers (missing SDK/signing/device) honestly.
- Keep the tree clean: never commit `.tmp/` screenshots/logs, keystores, tokens, or generated build output. `main` stays PR-only.
