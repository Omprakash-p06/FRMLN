# ADR 0005 — Full-resolution CPU fallback without UI stalls

- Status: Accepted
- Date: 2026-12-31
- Scope: `CpuDevelopBackend`, `EditorPipeline`, `UpscalerEngine`,
  `DualSourceFusionEngine`

## Context

When GPU development or upscaling is unavailable, the CPU fallback runs the full
resolution DNG and upscale pipeline (the test device has a 256 MB heap growth limit,
so memory and scheduling care are required). Slow full-resolution rendering is
acceptable; UI lag while it runs is not. The user asked to keep full-resolution DNGs
and accept slower rendering while preserving responsiveness.

## Decision

1. Keep full-resolution CPU paths; never downscale DNG or deliverable output to
   make CPU fallback faster.
2. Run CPU fallback work on background-priority threads only (`WebGpuDispatcher` /
   develop service / editor `processor`). The main thread never performs pixel
   rendering.
3. Insert cooperative yields in CPU loops:
   - 1 ms `SystemClock.sleep` between CPU develop bands and inside the linear
     DNG renderer (`CpuDevelopBackend`);
   - 1 ms sleeps every 16 rows in the CPU upscaler fallback;
   - `yield()` every 8 rows plus `ensureActive()` in `EditorPipeline.adjust` so
     cancellation and pending renders are observed promptly.
4. Keep peak memory bounded with banded output and existing buffer lifetimes; if a
   future change raises peak memory, document and test it on the 256 MB device.
5. Editor full render stays single-flight on the dedicated processor thread, with
   the previous bitmap visible and a rendering overlay while it runs.

## Consequences

- CPU rendering has a small, bounded overhead from yields (about 0.1-0.3 s per
  full-resolution pass) in exchange for scheduler breathing room.
- Quality, dimensions, and output bytes are unchanged.
- Cancelling or switching tabs can stop the adjustment loop at the next yield.

## Verification

- `:modules:core-imaging:testDebugUnitTest`, `ktlintCheck`, and `detekt` pass.
- On-device lag feel and full-resolution 1:1/2x editor checks are logged in
  `docs/VERIFICATION_LOG.md`; any remaining latency is a tooling-dependent finding,
  not a quality trade-off.
