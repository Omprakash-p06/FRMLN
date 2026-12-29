# FRMLN — Testing Architecture, Commit & Pull Request Standards

This document defines the mandatory verification strategy, commit discipline, and Pull Request (PR) governance for **FRMLN (`com.frmln.camera`)**. Every contributor and automated agent working in this repository MUST follow these standards without exception.

---

## 1. Automated Verification Strategy (4 Pillars)

Standard example-based unit tests only verify edge cases someone remembered to write. Across FRMLN's Kotlin, Camera2, WebGPU, and C2PA stack, we combine property-based testing, headless GPU shader verification, visual/hardware regression tests, and architectural static analysis to catch silent math, concurrency, and pixel bugs automatically.

### Pillar 1 — Logic & State Verification on the JVM (`Kotest` + `Turbine` + `PITest`)
- **Property-Based Testing ([Kotest Property Testing](https://kotest.io/docs/proptest/property-based-testing.html)):**
  - Generate thousands of randomized inputs for exposure math (`ExposureController`, `ApertureAdvisor`), DNG metadata extraction (`RawMetadataExtractor`), dual-illuminant color matrices (`ColorMatrixSolver`), frameline crop geometry (`FramelineRatio`), and `STATISTICS_LENS_SHADING_CORRECTION_MAP` grids.
  - Assert mathematical invariants on every generated case: exposure duration/ISO never overflows or violates hardware clamps, lens-shading gains are finite and `>= 1.0`, invalid/zero sensor dimensions never divide by zero, neutral gray maps to neutral RGB, and crop origins/dimensions remain even-aligned inside sensor bounds.
- **State Machine & Flow Testing (Cash App Turbine + `kotlinx-coroutines-test`):**
  - Camera2 lifecycle transitions (`Closed -> Opening -> Configured -> Precapturing -> Capturing -> Error`), single-flight capture locking, AEB/Intervalometer cancellation, and UI reducers must be tested with Turbine.
  - Assert exact `StateFlow`/`SharedFlow` emission sequences when rapid shutter presses, ratio steps, lens switches, GPU device loss, and lifecycle pauses collide.
- **Mutation Testing ([PITest](https://pitest.org/)):**
  - Run PITest against core pure-Kotlin domain packages (`color/`, `camera/` pure solvers/mappers/policies, `looks/` `.cube` parser & tetrahedral reference, `provenance/` manifest builders, `camera/` EXIF APP1 guard).
  - Bytecode mutations (e.g., `<` to `<=`, `&&` to `||`, arithmetic operator swaps) must be killed by assertions; surviving mutants indicate dead assertions or untested branches and must be resolved before milestone sign-off.

### Pillar 2 — Automated GPU & Shader Logic Verification (`WGSL` + Dawn / `wgpu-native`)
Logic defects in WGSL compute shaders (off-by-one Bayer CFA offsets, clipped highlight color shifts, inverted `RGGB`/`BGGR` channels, strip-seam discontinuities) silently corrupt images rather than crashing the app.
- **Headless Native Shader Execution (`wgpu-native` / Dawn):**
  - Execute the exact production `.wgsl` compute shaders (`develop.wgsl`, `spatial.wgsl`, `grade.wgsl`) in CI on a host GPU or software Vulkan (`SwiftShader` / `Lavapipe`) outside Android.
- **Synthetic 16-Bit Bayer Test Patterns:**
  - Feed deterministic synthetic 16-bit Bayer RAW buffers (pure red/green/blue patches, checkerboard, 2D affine linear ramps, clipped-white sky blocks, below-black Gaussian dark frames) through the debayer, spatial, and grading passes across all 4 CFA arrangements (`RGGB`, `GRBG`, `GBRG`, `BGGR`) and strip heights (`40` and `64` rows).
  - Assert exact per-channel output tolerances against the double-precision reference solver and verify zero seam discontinuities across strip boundaries.
- **Static Shader Linting (`tint` / `naga`):**
  - Validate every `.wgsl` shader in CI using Dawn's `tint` (or `naga`) compiler to statically catch uninitialized variables, out-of-bounds buffer indexing, storage/uniform alignment mismatches, and invalid WGSL extensions before deploying to Android hardware.

### Pillar 3 — Hardware, Visual & Pipeline Integration Testing (JVM + Android Instrumented)
Hardware-bound APIs (`Camera2`, `HardwareBuffer`, `DngCreator`, `StrongBox`) must be isolated behind testable interfaces, with visual HUD and hardware boundaries verified automatically.
- **Golden-Frame / Visual Regression ([Paparazzi](https://github.com/cashapp/paparazzi) or [Roborazzi](https://github.com/takahirom/roborazzi)):**
  - Render the Jetpack Compose viewfinder HUD (telemetry bar, histogram, frameline masks, vernier tiles, focus peaking/zebra indicators, permission gate, error banners, sheets) on the JVM with extreme mock values (`1/8000s`, `30"`, `ISO 51200`, `RAW-ONLY`, `GPU UNAVAILABLE`, ultra-narrow/tall viewports, long LUT titles) to catch layout clipping, text wrapping, or overlapping telemetry without booting an emulator.
- **Deterministic `DngCreator` & `c2pa-rs` Round-Trips (Android Instrumented):**
  - On a physical device (or CI device lab), pass a deterministic `TotalCaptureResult` + synthetic RAW buffer through `DngCreator` and `DngTagPatcher`, sign both `.dng` and `.jpg` with `c2pa-android` (exercising both `StrongBoxSigner` and TEE `KeyStoreSigner` fallback paths), and programmatically parse back the resulting DNG/EXIF tags and C2PA manifest to verify cryptographic validity and zero APP1/APP11 corruption.

### Pillar 4 — Architectural & Concurrency Static Analysis (`Konsist` + `ktlint` + `Detekt`)
- **Architectural AST Rules ([Konsist](https://docs.konsist.lemonappdev.com/)):**
  - Enforce structural invariants via JVM unit tests inspecting the Kotlin AST:
    - Pure math, color science, exposure, ratio, and `.cube` LUT parser modules must never import `android.*` or `android.hardware.camera2.*`.
    - Every wrapper around `Image`, `HardwareBuffer`, `GPUBuffer`, `GPUTexture`, or single-thread executors must implement `AutoCloseable` (or `Closeable`) and have explicit release discipline.
    - Every ViewModel and coordinator must inject dispatchers rather than hardcoding `Dispatchers.IO`/`Dispatchers.Default` or using `GlobalScope`.
- **Detekt Coroutine, Exception & Nullability Rules (`config/detekt/detekt.yml`):**
  - Maintain `maxIssues: 0` with strict rules enabled: `GlobalScopeUsage`, `InjectDispatcher`, `RedundantSuspendModifier`, `SuspendFunWithFlowReturnType`, `SleepInsteadOfDelay`, `SwallowedException`, `TooGenericExceptionCaught`, `UnsafeCallOnNullableType`, and `UnsafeCast`.
  - Combined with `ktlintCheck` and Android `lintDebug` (`abortOnError = true`), formatting, concurrency leaks, and swallowed exceptions fail the build before human review.

---

## 2. Cyclic Commit Workflow (Mandatory)

All development MUST execute in tight, verified cycles:

```text
change -> test -> commit -> next change -> repeat
```

1. **Branch from `main`:** Never commit feature, fix, or governance work directly to `main`. Create a focused topic branch (`feat/...`, `fix/...`, `refactor/...`, `test/...`, `ci/...`, `docs/...`, `chore/...`).
2. **Make one atomic change:** Scope each edit to a single logical responsibility (never mix formatting cleanups with behavioral changes).
3. **Test immediately:** Run the relevant verification gates locally (`./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug`) before staging.
4. **Commit atomically:** Record the verified change with a Conventional Commit message under the repository-local Git identity (`Omprakash-p06`).
5. **Repeat:** Move to the next logical slice on the same branch (or a stacked PR if the diff approaches 400 lines).

---

## 3. Commit Standards (Conventional Commits)

Every commit message MUST conform to [Conventional Commits 1.0.0](https://www.conventionalcommits.org/):

```text
<type>(<optional-scope>): <imperative subject>

<optional body explaining WHY, not just WHAT>

<optional footer: BREAKING CHANGE / issue refs>
```

### Rules
- **Allowed types:** `feat`, `fix`, `refactor`, `perf`, `test`, `build`, `ci`, `docs`, `chore`.
- **Imperative subject:** Write as a command (`fix(exposure): prevent divide-by-zero on zero shutter`), lowercase, max **72 characters** (target <= 50), **no trailing period**.
- **Atomic & green:** Every commit must compile and pass local quality gates on its own.
- **No secrets or build artifacts:** Never commit keystores (`*.jks`), `keystore.properties`, `local.properties`, API tokens, or generated `build/` outputs.

---

## 4. Pull Request (PR) Standards (Global Repository Rule)

**Every change reaching `main` MUST go through a Pull Request.** Direct pushes to `main` are prohibited (blocked by `scripts/git-hooks/pre-push` and repository branch protection).

### Size & Scope
- Keep PRs small: target **under 200–400 changed lines**. Break larger milestones into vertical slices or stacked PRs.
- Single responsibility: one PR solves one issue or delivers one vertical slice.

### PR Title & Required Evidence
- **Title:** Must follow Conventional Commit syntax (`<type>(<scope>): <subject>`), because Squash/Merge PR titles become `main` history.
- **Structured Description (`.github/PULL_REQUEST_TEMPLATE.md`):**
  1. **What & Why:** Problem statement, spec/issue links, and intent.
  2. **How / Architecture Notes:** Concurrency, memory budget, shader layout, or Camera2/C2PA trade-offs.
  3. **Automated Verification Results (Mandatory):** Exact commands run and pass/fail summaries (`ktlintCheck`, `detekt`, `lintDebug`, `testDebugUnitTest`, `assembleDebug`, plus property/shader/instrumented checks when applicable).
  4. **Clean Working & UI Screenshots (Mandatory):** Attach screenshots or screen recordings proving clean working behavior and UI rendering (Compose HUD, Paparazzi/Roborazzi snapshots, rendered DNG/JPEG visual comparisons, or device captures). For non-visual backend/docs PRs, explicitly state `N/A — no UI or rendering changes` and attach clean terminal/CI verification output.
  5. **Risk & Rollback:** Device-specific edge cases, fallback behavior, or rollback notes.

### Automated Gatekeepers & Review Etiquette
- **CI must be green before review/merge:** `ktlintCheck`, `detekt` (`maxIssues: 0`), `lintDebug`, `testDebugUnitTest`, `assembleDebug`, PR title check, and PR commit message check.
- **Self-review first:** Inspect the full PR diff before requesting review; remove dead code, stray logs, and temporary files.
- **Conventional Comments:** Prefix review notes with `blocker:`, `suggestion:`, `nit:`, or `question:`.
- **CODEOWNERS (`.github/CODEOWNERS`):** Critical paths (WGSL shaders, WebGPU engine, Camera2 pipeline, C2PA signing, CI workflows, Detekt/Gradle config) require designated owner approval.

---

## 5. Local Enforcement Setup

Enable the tracked repository Git hooks once after cloning:

```bash
git config core.hooksPath scripts/git-hooks
```

- `scripts/git-hooks/commit-msg` — validates Conventional Commit format, subject length (`<= 72`), no trailing period, and hygiene rules on every commit.
- `scripts/git-hooks/pre-push` — blocks direct pushes to `main` and runs `./gradlew ktlintCheck detekt testDebugUnitTest --no-daemon` before pushing.
