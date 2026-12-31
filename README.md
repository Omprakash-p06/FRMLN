<p align="center">
  <img src="assets/logo/frmln-poster.svg" alt="FRMLN — Manual RAW Camera for Android" width="100%" />
</p>

<h1 align="center">FRMLN</h1>

<p align="center">
  <strong>Pure optical RAW. Zero OEM processing.</strong><br />
  A machined manual still camera &amp; non-destructive RAW studio for Android — 16-bit Camera2 RAW, deterministic WebGPU film development, verified JPG+RAW detail fusion, integrated recipe editing, and hardware-backed C2PA provenance.
</p>

<p align="center">
  <a href="https://github.com/Omprakash-p06/FRMLN/releases/tag/v1.0.0">
    <img src="https://img.shields.io/badge/version-v1.0.0%20(28)-111111?style=flat-square" alt="Version v1.0.0 (28)" />
  </a>
  <a href="https://github.com/Omprakash-p06/FRMLN/actions/workflows/ci.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/Omprakash-p06/FRMLN/ci.yml?branch=main&style=flat-square&label=CI" alt="CI Status" />
  </a>
  <img src="https://img.shields.io/badge/Android-9%2B%20(API%2028--36)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 9+ (API 28-36)" />
  <img src="https://img.shields.io/badge/Kotlin-2.1.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.1.20" />
  <img src="https://img.shields.io/badge/WebGPU-1.0.0--alpha06%20%2F%20WGSL-005A9C?style=flat-square" alt="WebGPU 1.0.0-alpha06 / WGSL" />
  <img src="https://img.shields.io/badge/C2PA-0.1.2%20(ES256)-0F172A?style=flat-square" alt="C2PA 0.1.2 (ES256)" />
</p>

---

## Why FRMLN

Modern smartphone cameras push every photograph through aggressive vendor ISP pipelines—oversharpened halos, flattened multi-frame HDR, and smeared shadow texture. **FRMLN** bypasses the OEM ISP completely: every shutter press captures an unprocessed 16-bit Bayer RAW sensor file (`.dng`), queues deterministic on-device development through a hardware-normalized WebGPU compute pipeline, and pairs each capture with hardware-backed C2PA Content Credentials.

---

## Interface

A single-screen, edge-to-edge **`5×4` uniform modular instrument matrix** anchored flush beneath the live viewfinder—no floating cards, no cluttered chrome, and zero accidental system-navigation captures.

| `5×4` Modular HUD (`v1.0.0`) | Multi-Frame &amp; Assist `TOOLS` | Quick Settings &amp; GPU Renderer |
| :---: | :---: | :---: |
| <img src="docs/screenshots/v1.0.0/01_camera_hud.jpg" alt="FRMLN v1.0.0 5x4 Modular HUD" width="240" /> | <img src="docs/screenshots/v1.0.0-rc.1/02_tools_sheet.jpg" alt="FRMLN Tools Sheet" width="240" /> | <img src="docs/screenshots/v1.0.0-rc.12/settings.png" alt="FRMLN Quick Settings" width="240" /> |

### Film Roll &amp; In-App RAW Editor (`v1.0.0`)

| Film Roll Grid (`RAW+` / `JPG`) | C2PA-Signed Detail Inspector | In-App Editor (`2.0×` Upscale) |
| :---: | :---: | :---: |
| <img src="docs/screenshots/v1.0.0/02_film_roll.jpg" alt="FRMLN Film Roll Grid" width="240" /> | <img src="docs/screenshots/v1.0.0/03_detail_c2pa.jpg" alt="FRMLN C2PA Signed Detail" width="240" /> | <img src="docs/screenshots/v1.0.0/04_editor_upscale.jpg" alt="FRMLN In-App Editor 2.0x Upscale" width="240" /> |

---

## Core Capabilities

- **Unprocessed 16-Bit Bayer RAW (`.dng`) + Multi-Lens OIS:** Direct `ImageFormat.RAW_SENSOR` capture streamed via `DngCreator` across all verified rear optical RAW lenses (e.g., `15MM` / `24MM` / `47MM`) with sequential camera teardown, normalized hardware OIS (`EIS` off), continuous focus restoration, and a deferred RAW processing queue.
- **Cross-Device RAW Normalization:** Calibrates black/white levels, 4-channel lens-shading gain grids, 5×5 Malvar–He–Cutler demosaic, neutral white balance, and dual-illuminant CCT matrix interpolation into device-independent linear **ProPhoto RGB** before creative grading.
- **Banded WebGPU Compute Engine (`:modules:core-imaging`):** Original WGSL compute shaders running on AndroidX Jetpack WebGPU (Dawn Vulkan) in overlapping horizontal strips—delivering `5×5` bilateral luma &amp; opponent-chroma denoising, guided spatial tone mapping, burst stacking, native-resolution `1.5×`/`2.0×` EASU+RCAS upscaling, and 33³ tetrahedral LUTs (`NEUT`, `CHRM`, `MONO`) plus custom `.cube` LUT import and mix controls.
- **Machined `5×4` Modular Control Deck:** Uniform hairline matrix (`ROLL | WB | GRID | LOOK | TOOLS` over `LENS / MODE / FOCUS | EV + Shutter | SPEED | ISO`), spring-animated sliding `SPEED`/`ISO` drums, strict mode-lock guidance (`AUTO` / `S` / `M`), 4 native RAW aspect ratios (`1:1`, `6:7`, `3:4`, `2:3`) via an unclipped `88dp` curtain handle, custom synthesized 48 kHz mechanical audio cues, and restrained haptics.
- **Multi-Frame Capture (`TOOLS` Sheet):** Sequential **`-1 / 0 / +1 EV` AEB bracketing** (`_AEB-1`, `_AEB0`, `_AEB+1`) and a drift-corrected **Intervalometer** (`1–3600s`, `1–999` shots) with mutual exclusion and clean background cancellation.
- **Film Roll, `JPG + RAW` Merge &amp; Frame Studio:** Full-screen gallery with rangefinder vector navigation (`>` / `←`), full-resolution pinch zoom, and a **`JPG | RAW | MERGE`** 3-mode inspector. `MERGE` verifies matching C2PA signatures across the pair and runs low-memory `128`-row banded strip fusion (`< 4 MB` JVM heap) to transfer 16-bit RAW micro-detail and highlight latitude into the graded look. **Frame Studio** exports framed &amp; watermarked JPEGs across four frame templates with selectable captions, and opens paired assets directly in the in-app **FRMLN Editor**.
- **Integrated Recipe Editor (`:modules:editor`):** Bundled Android library module (`com.frmln.editor`) powered by `:modules:core-imaging`—featuring top-aligned adjustment sliders right beneath the preview, a cached `640px` interactive drag proxy with multi-core row rendering, native `1:1` upscaling, and non-destructive recipe history with no separate launcher icon.
- **Cryptographic Provenance &amp; Signed Geotags:** Signed Android release builds (`.apk` / `.aab`), verified signed geotags, and C2PA Content Credentials (`c2pa-android`, ES256 via Android **StrongBox** / **KeyStore**) embedded on `.dng`, `.jpg`, and combined masters.

---

## Architecture &amp; Modules

| Module | Package / Role |
|---|---|
| **`:app`** | `com.frmln.camera` — Camera2 capture pipeline, deferred RAW job queue, `5×4` modular HUD, Film Roll, Frame Studio, C2PA signing, location, audio, and update feed. |
| **`:modules:core-imaging`** | Shared WebGPU/WGSL compute runtime, `EditorPipeline`, `EditRecipe`, `DualSourceFusionEngine`, `BurstStackEngine`, `UpscalerEngine`, `BrandingRenderer`, `Studio`, color calibration, and shared instrument UI theme tokens. |
| **`:modules:editor`** | `com.frmln.editor` (Library) — Bundled non-destructive recipe editor module launched directly from Film Roll. |

---

## Tech Stack

| Layer | Technology |
|---|---|
| **Language &amp; UI** | Kotlin `2.1.20`, Jetpack Compose (BOM `2025.02.00`), Material 3, `Inter` (`tnum`) + `IBM Plex Mono` |
| **Build &amp; SDK** | AGP `8.9.1`, `compileSdk 36`, `targetSdk 35`, `minSdk 28`, `arm64-v8a` |
| **Camera Capture** | Android `Camera2` (`ImageFormat.RAW_SENSOR`, `DngCreator`, `STATISTICS_LENS_SHADING_MAP`, `OIS`) |
| **GPU Compute** | AndroidX Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06` / Dawn Vulkan) + WGSL |
| **Provenance** | `c2pa-android:0.1.2` (`c2pa-rs` ES256, StrongBox / Android Keystore) |
| **Quality &amp; Release** | `ktlint` (`12.2.0`), `detekt` (`1.23.8`, `maxIssues: 0`), Android Lint, JUnit `4.13.2`, R8/ProGuard, GitHub Actions CI &amp; Release |

---

## Repository Layout

```text
frmln/
├── .github/workflows/
│   ├── ci.yml                       # PR governance, ktlint, detekt, lint, unit tests, debug build
│   └── release.yml                  # Tagged v* signed release APK & AAB workflow
├── assets/logo/
│   └── frmln-poster.svg             # Brand lockup & repository banner
├── docs/
│   ├── SRS.md                       # Software Requirements Specification
│   ├── IMPLEMENTATION_PLAN.md       # Phased roadmap, signing & post-1.0 scope
│   ├── UI_SPEC.md                   # Visual tokens, logo geometry & audio spec
│   ├── UI_UX_STANDARDS.md           # Normative 5×4 modular HUD & interaction standards
│   ├── DEVICE_MATRIX.md             # Verified physical hardware profiles & fault coverage
│   ├── TESTING_AND_PR_STANDARDS.md  # Automated testing pillars & PR governance
│   ├── VERIFICATION_LOG.md          # Measured build, GPU, merge & hardware test ledger
│   └── adr/                         # Architecture Decision Records (ADRs)
├── config/detekt/detekt.yml         # Static analysis configuration (maxIssues: 0)
├── gradle/libs.versions.toml        # Centralized dependency & plugin version catalog
├── modules/
│   ├── core-imaging/src/main/
│   │   ├── assets/shaders/          # WGSL compute shaders (develop, spatial, grade)
│   │   ├── assets/luts/             # Calibrated 33³ direction tables (NEUT, CHRM, MONO)
│   │   └── java/com/frmln/
│   │       ├── imaging/             # Studio, EditorPipeline, EditRecipe, Fusion, Burst, Branding, Upscaler
│   │       └── camera/              # Shared camera, color, gpu & instrument UI theme primitives
│   └── editor/src/main/
│       └── java/com/frmln/editor/   # Standalone recipe editor Activity & viewmodels
└── app/src/main/java/com/frmln/camera/
    ├── audio/                       # Synthesized 48 kHz SoundPool cues & haptic policy
    ├── camera/                      # Camera2 session, AEB, intervalometer, C2PA, RawJpgCombiner
    ├── location/                    # Verified signed geotagging
    ├── provenance/                  # Content Credentials & attestation helpers
    ├── queue/                       # Deferred RAW processing job queue
    ├── ui/                          # Modular 5×4 HUD, curtain settings, tools & FilmRoll
    └── update/                      # Release update feed integration
```

---

## Build &amp; Signing

### Prerequisites
- JDK 17+ (CI uses Temurin JDK 21)
- Android SDK (`compileSdk = 36`, `targetSdk = 35`, `minSdk = 28`, `arm64-v8a`)
- Physical Android device with `Camera2` `CAPABILITIES_RAW` for live capture testing

### Verification &amp; Debug Build
```bash
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon
```

### Signed Release Build (APK / AAB)
Configure local gitignored `keystore.properties` (from `keystore.properties.example`) or export `FRMLN_KEYSTORE_PATH`, `FRMLN_STORE_PASSWORD`, `FRMLN_KEY_ALIAS`, `FRMLN_KEY_PASSWORD` (and optional `FRMLN_C2PA_TSA_URL`), then run:
```bash
./gradlew assembleRelease   # Signed direct-install APK (app-release.apk)
./gradlew bundleRelease     # Signed Play Store App Bundle (app-release.aab)
```

### Contributing &amp; Governance
All changes to `main` go through a Pull Request with green CI gates, Conventional Commits (`<= 72` chars, lowercase, no trailing period), verification results, and anonymized UI screenshots.
- Enable local hooks once after cloning: `git config core.hooksPath scripts/git-hooks`
- See [CONTRIBUTING.md](CONTRIBUTING.md) and [docs/TESTING_AND_PR_STANDARDS.md](docs/TESTING_AND_PR_STANDARDS.md).

---

## Release &amp; Documentation
- **[Download FRMLN `v1.0.0`](https://github.com/Omprakash-p06/FRMLN/releases/tag/v1.0.0)** (Signed `app-release.apk` &amp; `app-release.aab`)
- **[Software Requirements Specification](docs/SRS.md)**
- **[Implementation Plan &amp; Post-1.0 Scope](docs/IMPLEMENTATION_PLAN.md)**
- **[UI &amp; Brand Specification](docs/UI_SPEC.md)** · **[UI/UX Standards](docs/UI_UX_STANDARDS.md)**
- **[Device Matrix](docs/DEVICE_MATRIX.md)** · **[Verification Log](docs/VERIFICATION_LOG.md)** · **[Architecture Decision Records](docs/adr/README.md)**

---

<p align="center">
  Built by <strong>Omprakash Panda</strong> (<code>@Omprakash-p06</code>)
</p>
