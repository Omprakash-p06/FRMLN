<p align="center">
  <img src="assets/logo/frmln-poster.svg" alt="FRMLN — Manual RAW Camera for Android" width="100%" />
</p>

# FRMLN (Frameline)

**FRMLN** is a native Android manual still camera built in **Kotlin + Jetpack Compose**, **Camera2 (`RAW_SENSOR`)**, **Jetpack WebGPU (`androidx.webgpu`)**, and **C2PA Content Credentials (`c2pa-android`)**.

Modern smartphone cameras run every frame through heavy vendor ISP pipelines—aggressive edge sharpening, multi-frame HDR flattening, and opaque noise smearing. FRMLN bypasses the OEM ISP entirely: every shutter press captures an unprocessed 16-bit Bayer RAW sensor file (`.dng`) and develops a companion film-graded `.jpg` on-device through a deterministic, hardware-normalized WebGPU compute pipeline.

---

## Core Capabilities

- **Unprocessed 16-Bit Bayer RAW (`.dng`):** Direct `ImageFormat.RAW_SENSOR` capture streamed through `DngCreator` with explicit sensor orientation, full 4:3 sensor preservation, and frameline crop metadata.
- **Cross-Device RAW Normalization:** Every capture is calibrated out of device-specific sensor quirks (black/white level, 4-channel lens-shading map, Bayer CFA demosaic, neutral white balance, dual-illuminant CCT matrix interpolation) into device-independent linear **ProPhoto RGB** before any creative grade runs.
- **Banded WebGPU Compute Engine:** Original WGSL compute shaders running on Chromium Dawn (`androidx.webgpu`) in horizontal strips (`bandRows`) to keep peak GPU memory low even on 50 MP sensors, paired with a startup GPU self-test.
- **Live Preview Look:** Real-time viewfinder grading preview reflecting the active look (`NEUT`, `CHRM`, `MONO`) alongside tap-to-focus/metering and hardware variable-aperture support where available.
- **Machined Modular HUD & 6-Step Framelines:** Single-screen Jetpack Compose instrument deck with horizontal vernier scrubbing tiles (1/3 EV detents), concentric dual-ring shutter, hardware volume-key capture, custom synthesized mechanical audio cues, and a 6-step frameline crop ladder (`4:3`, `7:6`, `1:1`, `3:2`, `16:9`, `2:1`).
- **Dual Cryptographic Signing:** Signed Android release builds (`.apk` / `.aab`) plus C2PA Content Credentials photo provenance via `c2pa-android` (`StrongBoxSigner` / `KeyStoreSigner`, ES256).

---

## Tech Stack

| Layer | Technology |
|---|---|
| **Language & UI** | Kotlin 2.1, Jetpack Compose, Material 3, `IBM Plex Mono` + `Inter` |
| **Camera Capture** | Android `Camera2` (`ImageFormat.RAW_SENSOR`, `DngCreator`, `STATISTICS_LENS_SHADING_MAP`) |
| **GPU Compute** | AndroidX Jetpack WebGPU (`androidx.webgpu:1.0.0-alpha06` / Dawn Vulkan) + WGSL |
| **Provenance** | `c2pa-android` (`c2pa-rs` ES256, StrongBox / Android Keystore) |
| **Quality Gates** | `ktlint`, `detekt` (`maxIssues: 0`), Android Lint, JUnit, Kotest, Turbine, PITest, Konsist, Paparazzi/Roborazzi, Headless WGSL (`tint`), Instrumented Tests |

---

## Repository Layout

```text
frmln/
├── assets/logo/
│   └── frmln-poster.svg             # Project poster & brand lockup
├── docs/
│   ├── SRS.md                       # Software Requirements Specification
│   ├── IMPLEMENTATION_PLAN.md       # Phased engineering & signing roadmap
│   └── UI_SPEC.md                   # Machined modular HUD, logo & audio spec
├── config/detekt/detekt.yml         # Static analysis rules
├── gradle/libs.versions.toml        # Version catalog
└── app/src/main/
    ├── assets/shaders/              # Original WGSL compute shaders (develop, spatial, grade)
    ├── assets/luts/                 # Original 3D LUTs (Neutral, Chrome, Mono)
    └── java/com/frmln/camera/
        ├── camera/                  # Camera2 capability probe, session, metadata, DngWriter
        ├── color/                   # Dual-illuminant CCT matrix solver & look definitions
        ├── gpu/                     # Single-threaded WebGPU runtime, banded runner, self-test
        ├── provenance/              # C2PA builder, StrongBox/KeyStore signer, attestation client
        └── ui/                      # Theme tokens, viewfinder, modular control deck, film roll
```

---

## Build & Signing

### Prerequisites
- JDK 17+
- Android SDK (API 35, `minSdk = 28`, `arm64-v8a`)
- Physical Android device with `Camera2` `CAPABILITIES_RAW` support for hardware capture testing

### Debug Build & Quality Checks
```bash
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon
```

### Pull Request, Testing & Cyclic Commit Standards
All changes to `main` **must go through a Pull Request** with green CI gates, automated test results, and screenshots of clean working behavior and UI rendering (`.github/PULL_REQUEST_TEMPLATE.md`). Direct pushes to `main` are blocked.
- Enable local enforcement hooks once after cloning: `git config core.hooksPath scripts/git-hooks`
- Follow the cyclic workflow on every feature branch: `change -> test -> commit -> next change -> repeat`
- Keep commits atomic under Conventional Commits (`<= 72` chars, lowercase, no trailing period) and keep PRs focused (`< 200–400` lines).
- See [CONTRIBUTING.md](CONTRIBUTING.md), [docs/TESTING_AND_PR_STANDARDS.md](docs/TESTING_AND_PR_STANDARDS.md), and [docs/VERIFICATION_LOG.md](docs/VERIFICATION_LOG.md).

### Release App Signing (APK / AAB)
1. Generate a private PKCS12 release keystore **outside** the repository:
   ```bash
   keytool -genkeypair -v \
     -keystore ../_keys/frmln-release.jks \
     -storetype PKCS12 -keyalg RSA -keysize 4096 -validity 10000 \
     -alias frmln-release
   ```
2. Copy `keystore.properties.example` to `keystore.properties` (gitignored) and populate your keystore path and passwords, or export `FRMLN_KEYSTORE_PATH`, `FRMLN_STORE_PASSWORD`, `FRMLN_KEY_ALIAS`, and `FRMLN_KEY_PASSWORD` in CI.
3. Build a signed release APK or Play Store App Bundle:
   ```bash
   ./gradlew assembleRelease   # Direct sideload / GitHub Release APK
   ./gradlew bundleRelease     # Google Play App Signing upload AAB
   ```

### Photo Provenance Signing (C2PA)
FRMLN signs exported JPEGs and DNGs with `c2pa-android` using ES256 keys backed by Android **StrongBox** (falling back to Android **Keystore**). See `docs/IMPLEMENTATION_PLAN.md` (Section: *Dual Signing Reference Summary*) and `docs/SRS.md` for local device signing vs. hardware-attested CA-backed signing details.

---

## Documentation
- **[Software Requirements Specification](docs/SRS.md)** — Vision, functional/non-functional requirements, RAW normalization math, and signing requirements.
- **[Implementation Plan](docs/IMPLEMENTATION_PLAN.md)** — Milestone-by-milestone engineering plan, verification gates, and signing architecture.
- **[UI & Brand Specification](docs/UI_SPEC.md)** — Machined modular deck, typography, compact frameline logo, 6-step aspect-ratio ladder, and mechanical sound design.
- **[Testing & PR Standards](docs/TESTING_AND_PR_STANDARDS.md)** — 4-pillar automated testing architecture, Conventional Commits, cyclic workflow, and PR evidence/screenshot requirements.
- **[Verification Log](docs/VERIFICATION_LOG.md)** — Running ledger of executed tests, simulation results, real-DNG findings, and hardware verification status.
- **[Contributing Guide](CONTRIBUTING.md)** — Local Git hook setup, PR checklist, and review etiquette.