<p align="center">
  <img src="assets/logo/frmln-poster.svg" alt="FRMLN — Manual RAW Camera for Android" width="100%" />
</p>

<h1 align="center">FRMLN</h1>

<p align="center">
  <strong>Pure optical RAW. Zero OEM processing.</strong><br />
  A machined manual still camera for Android — 16-bit Camera2 RAW, deterministic WebGPU film development, verified JPG+RAW detail fusion, and hardware-backed C2PA provenance.
</p>

<p align="center">
  <code>v1.0.0-rc.1</code> &nbsp;&middot;&nbsp;
  <code>Android 9+ (API 28–36)</code> &nbsp;&middot;&nbsp;
  <code>Kotlin + Jetpack Compose</code> &nbsp;&middot;&nbsp;
  <code>WebGPU / WGSL</code> &nbsp;&middot;&nbsp;
  <code>C2PA ES256</code>
</p>

---

## Why FRMLN

Modern smartphone cameras push every photograph through aggressive vendor ISP pipelines—oversharpened halos, flattened multi-frame HDR, and smeared shadow texture. **FRMLN** bypasses the OEM ISP completely: every shutter press captures an unprocessed 16-bit Bayer RAW sensor file (`.dng`) and develops a companion film-graded `.jpg` on-device through a deterministic, hardware-normalized WebGPU compute pipeline.

---

## Interface

A single-screen, edge-to-edge **`5×4` uniform modular instrument matrix** anchored flush beneath the live viewfinder—no floating cards, no cluttered chrome, and zero accidental system-navigation captures.

| Perfected `5×4` Modular HUD | Multi-Frame & Assist `TOOLS` | Quick Settings & Accent Themes |
| :---: | :---: | :---: |
| <img src="docs/screenshots/v1.0.0-rc.1/01_hud_5x4_matrix.jpg" alt="FRMLN 5x4 Modular HUD" width="260" /> | <img src="docs/screenshots/v1.0.0-rc.1/02_tools_sheet.jpg" alt="FRMLN Tools Sheet" width="260" /> | <img src="docs/screenshots/v1.0.0-rc.1/03_settings_device_name.jpg" alt="FRMLN Quick Settings" width="260" /> |

---

## Core Capabilities

- **Unprocessed 16-Bit Bayer RAW (`.dng`) + Multi-Lens OIS:** Direct `ImageFormat.RAW_SENSOR` capture streamed via `DngCreator` across all verified rear optical RAW lenses (e.g., `15MM` / `24MM` / `47MM`) with sequential camera teardown, normalized hardware OIS (`EIS` off), and full-resolution `4:3` live preview.
- **Cross-Device RAW Normalization:** Calibrates black/white levels, 4-channel lens-shading gain grids, 5×5 Malvar–He–Cutler demosaic, neutral white balance, and dual-illuminant CCT matrix interpolation into device-independent linear **ProPhoto RGB** before creative grading.
- **Banded WebGPU Compute Engine:** Original WGSL compute shaders running on AndroidX Jetpack WebGPU (Dawn Vulkan) in overlapping horizontal strips—keeping peak GPU memory low while delivering chroma denoising, guided spatial tone mapping, and 33³ tetrahedral LUTs (`NEUT`, `CHRM`, `MONO`) plus custom `.cube` LUT import and mix controls.
- **Machined `5×4` Modular Control Deck:** Uniform hairline matrix (`ROLL | WB | GRID | LOOK | TOOLS` over `LENS / MODE / FOCUS | EV + Shutter | SPEED | ISO`), spring-animated sliding `SPEED`/`ISO` drums, strict mode-lock guidance (`AUTO` / `S` / `M`), 4 native RAW aspect ratios (`1:1`, `6:7`, `3:4`, `2:3`) via an unclipped `88dp` curtain handle, custom synthesized 48 kHz mechanical audio cues, and restrained haptics.
- **Multi-Frame Capture (`TOOLS` Sheet):** Sequential **`-1 / 0 / +1 EV` AEB bracketing** (`_AEB-1`, `_AEB0`, `_AEB+1`) and a drift-corrected **Intervalometer** (`1–3600s`, `1–999` shots) with mutual exclusion and clean background cancellation.
- **Film Roll & Verified `JPG + RAW` Merge:** Full-screen gallery with rangefinder vector navigation (`>` / `←`), full-resolution pinch zoom, and a **`JPG | RAW | MERGE`** 3-mode inspector. `MERGE` verifies matching C2PA signatures across the pair, runs low-memory `128`-row banded strip fusion (`< 4 MB` JVM heap) with a live progress overlay to transfer 16-bit RAW micro-detail and highlight latitude into the graded look, C2PA-signs the combined master, and shares originals or merged masters via `FileProvider`.
- **Dual Cryptographic Signing:** Signed Android release builds (`.apk` / `.aab`) plus C2PA Content Credentials (`c2pa-android`, ES256 via Android **StrongBox** / **KeyStore**) embedded on `.dng`, `.jpg`, and combined masters.

---

## Tech Stack

| Layer | Technology |
|---|---|
| **Language & UI** | Kotlin 2.1, Jetpack Compose, Material 3, `Inter` (`tnum`) + `IBM Plex Mono` |
| **Camera Capture** | Android `Camera2` (`ImageFormat.RAW_SENSOR`, `DngCreator`, `STATISTICS_LENS_SHADING_MAP`, `OIS`) |
| **GPU Compute** | AndroidX Jetpack WebGPU (`androidx.webgpu` / Dawn Vulkan) + WGSL |
| **Provenance** | `c2pa-android` (`c2pa-rs` ES256, StrongBox / Android Keystore) |
| **Quality & Release** | `ktlint`, `detekt` (`maxIssues: 0`), Android Lint, JUnit, R8/ProGuard, GitHub Actions CI & Release |

---

## Repository Layout

```text
frmln/
├── .github/workflows/
│   ├── ci.yml                       # PR governance, static analysis, lint, unit tests, debug build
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
│   └── VERIFICATION_LOG.md          # Measured build, GPU, merge & hardware test ledger
├── config/detekt/detekt.yml         # Static analysis configuration (maxIssues: 0)
├── gradle/libs.versions.toml        # Version catalog
└── app/src/main/
    ├── assets/shaders/              # WGSL compute shaders (develop, spatial, grade)
    ├── assets/luts/                 # Calibrated 33³ direction tables (NEUT, CHRM, MONO)
    └── java/com/frmln/camera/
        ├── audio/                   # Synthesized 48 kHz SoundPool cues & haptic policy
        ├── camera/                  # Camera2 session, AEB, intervalometer, C2PA, RawJpgCombiner
        ├── color/                   # Dual-illuminant CCT solver & .cube LUT engine
        ├── gpu/                     # Single-thread WebGPU dispatcher, banded runner, self-test
        └── ui/                      # Modular 5×4 HUD, curtain settings, tools & FilmRoll
```

---

## Build & Signing

### Prerequisites
- JDK 17+ (CI uses Temurin JDK 21)
- Android SDK (`compileSdk = 36`, `targetSdk = 35`, `minSdk = 28`, `arm64-v8a`)
- Physical Android device with `Camera2` `CAPABILITIES_RAW` for live capture testing

### Verification & Debug Build
```bash
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon
```

### Signed Release Build (APK / AAB)
Configure local gitignored `keystore.properties` (from `keystore.properties.example`) or export `FRMLN_KEYSTORE_PATH`, `FRMLN_STORE_PASSWORD`, `FRMLN_KEY_ALIAS`, `FRMLN_KEY_PASSWORD` (and optional `FRMLN_C2PA_TSA_URL`), then run:
```bash
./gradlew assembleRelease   # Signed direct-install APK (R8 minified)
./gradlew bundleRelease     # Signed Play Store App Bundle (AAB)
```

### Contributing & Governance
All changes to `main` go through a Pull Request with green CI gates, Conventional Commits (`<= 72` chars, lowercase, no trailing period), verification results, and anonymized UI screenshots.
- Enable local hooks once after cloning: `git config core.hooksPath scripts/git-hooks`
- See [CONTRIBUTING.md](CONTRIBUTING.md) and [docs/TESTING_AND_PR_STANDARDS.md](docs/TESTING_AND_PR_STANDARDS.md).

---

## Documentation
- **[Software Requirements Specification](docs/SRS.md)**
- **[Implementation Plan & Post-1.0 Scope](docs/IMPLEMENTATION_PLAN.md)**
- **[UI & Brand Specification](docs/UI_SPEC.md)** · **[UI/UX Standards](docs/UI_UX_STANDARDS.md)**
- **[Device Matrix](docs/DEVICE_MATRIX.md)** · **[Verification Log](docs/VERIFICATION_LOG.md)**

---

<p align="center">
  Built by <strong>Omprakash Panda</strong> (<code>@Omprakash-p06</code>)
</p>
