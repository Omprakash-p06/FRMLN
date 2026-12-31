# ADR 0001 — Quality-first priority and JPEG 98 deliverables

- Status: Accepted
- Date: 2026-12-31
- Scope: capture, develop, editor export, frame studio

## Context

rc14 inline development encoded companion JPEGs at quality 95. Later rc builds moved
development to a deferred queue; capture-to-toast latency dropped, which raised the
question whether image quality, resolution, or bitrate had been traded away.
Resolution, DNG fidelity, and JPEG grade are the product's first priority; speed and
responsiveness come after those are preserved.

## Decision

1. Full native sensor DNG (`4096x3072` on the test device, ~27.7 MB) is always written
   untouched in resolution and depth. No performance change may downscale, crop, or
   requantize DNG data.
2. Deliverable JPEGs (capture companion, editor export, frame studio export, and
   RAW+JPG combined copies) use quality 98. Capture developers share
   `DEVELOP_JPEG_QUALITY = 98` in `BandedDevelopEngine.kt`; the GPU and CPU paths must
   not diverge on final quality. `RawJpgCombiner` and `Studio.saveEdit` use 98 as well.
3. Preview-only caches (HUD thumbnail at 512/quality 90, preview edge renders at
   `1920`/`2560` px) are UI aids only. They never replace or alter deliverable files.
4. Performance work must preserve output dimensions and quality; it targets background
   scheduling, memory lifetime, and cooperative yields instead of reducing output.
5. Any future quality, resolution, or bitrate trade-off requires a superseding ADR,
   explicit user approval, and a verification-log entry.

## Consequences

- Companion JPEG files are slightly larger and encode a little slower than rc14's
  quality-95 output; DNG and crop dimensions are unchanged.
- GPU and CPU fallback output use the same final JPEG quality constant.
- Raw+JPG merge copies and editor exports remain at the same quality-98 level.

## Verification

- `docs/VERIFICATION_LOG.md` records the rc14-to-current pipeline diff and output
  dimension checks (`4092x2728` crop JPEG, `4096x3072` DNG).
- Unit builds cover the shared constant usage through compilation and the full gate;
  real-device capture checks are logged per rc build.
