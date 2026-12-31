# ADR 0002 — Deferred RAW develop queue and honest save status

- Status: Accepted
- Date: 2026-12-31
- Scope: `CaptureStore`, `DevelopQueueCoordinator`, `DeferredDevelopService`,
  camera UI notices

## Context

Between rc14 and rc16 (commit `c66a45b`), companion JPEG development moved out of
`CaptureStore.writePair` into `DevelopQueueCoordinator` / `DeferredDevelopService`.
Capture now returns after the DNG is written and the job is durably queued, so the
shutter-to-UI time is shorter while `develop ms` and `encode ms` remain comparable to
rc14 (measured ~3.2-3.3 s develop and 0.2-0.5 s encode on device). The old status
`RAW queued` did not make that handoff clear and stayed visible, which looked like a
lost JPEG or a silently reduced-quality save.

`INSTANT` mode is only a queue cadence (`0 ms` delay), not a different image path.
`SMART_4S` waits 4 s and `BATCH_15S` waits 15 s before the same full-resolution
developer runs. The developer still consumes the full RAW, applies the full pipeline,
and publishes the full-crop JPEG.

## Decision

1. Keep the durable deferred queue: capture completes after RAW write and queue
   persistence; a foreground service drains jobs at the selected cadence.
2. Keep the same full-resolution developer and quality-98 final encode behind the
   queue. `INSTANT` changes only when the queue starts draining, never the output.
3. Make status honest:
   - queue handoff shows `RAW saved · JPG queued` as a transient notice;
   - `DevelopQueueCoordinator.published` emits only after a job actually publishes;
   - the camera UI shows `JPG saved` on that event.
4. `RAW-ONLY` continues to bypass the JPEG branch and never enqueues development.
5. Any future queue optimization must be measured separately from develop time and
   must not remove jobs, lower dimensions, or lower final JPEG quality.

## Consequences

- The user can see that RAW is saved immediately while JPEG work continues.
- Capture latency measurements must distinguish shutter-to-RAW and shutter-to-JPEG.
- `DeferredDevelopService` remains the owner of background draining; no new
  background service is introduced.

## Verification

- On-device logs show `RAW saved · JPG queued`, queue refresh, `Develop start`,
  `develop ms`, `Develop published`, and `JPG saved`.
- The full gate (`ktlintCheck`, `detekt`, `lintDebug`, `testDebugUnitTest`,
  `assembleDebug`) is run after changes.
