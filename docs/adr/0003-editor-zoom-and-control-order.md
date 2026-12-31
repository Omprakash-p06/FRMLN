# ADR 0003 — Editor pinch zoom, 1:1 inspection, and sliders above options

- Status: Accepted
- Date: 2026-12-31
- Scope: `EditorMainActivity`, `EditorZoom`, editor spec in `docs/UI_SPEC.md`

## Context

The editor showed only a fit-to-screen preview. There was no way to inspect native
pixels or confirm that 1.5x/2x upscale output increased actual resolution. The
adjustment sliders also sat below their option keys, making each tab read options
first and controls second.

## Decision

1. Add pure zoom math in `EditorZoom.kt`: `fitScale`, `oneToOneZoom`, `clampPan`,
   `MAX_ZOOM = 16f`, `MIN_FULL_ZOOM = 1.02f`, and `ONE_TO_ONE_TOLERANCE = 0.02f`.
2. Render the image as a single Compose `Image` transformed with `graphicsLayer`
   scale and translation. No per-frame full bitmap is allocated while panning or
   pinching.
3. Keep the preview pass for fit view and debounced interaction. When zoom crosses
   into full-resolution inspection, run the full pipeline render (`edge = 0`)
   off the main thread, keep showing the previous bitmap while it renders, and
   debounce preview work so UI stays responsive.
4. Provide explicit `1:1` and `Fit` keys. `1:1` sets the zoom to native
   resolution; hold-to-compare temporarily shows the fit preview labelled `ORIGINAL`.
5. Show an overlay badge with the rendered pixel dimensions (`FULL WxH · xN` or
   `1:1 · WxH`) so upscale output can be verified visually.
6. Touch gestures: pinch and pan consume pointers only for multi-touch or zoom > 1
   so tap, long-press, and vertical swipe actions keep working in fit view.
7. On every editor tab, place adjustment sliders in the `GridRow` directly above
   the option keys. Rows remain four equal cells with `EmptyCell` fillers where
   needed; no stock sliders or rounded controls.
8. Keep interactive preview bitmaps at or below `MAX_INTERACTIVE_PIXELS = 16 MP`
   (64 MB) to stay under the Compose/Canvas hardware draw limit (100 MB) and the
   device heap budget. Interactive 1.5x/2x inspection renders from the cached
   1920 px preview source and labels the overlay `UPSCALE`/`PREVIEW`; export
   (`export = true`) always runs the full-resolution pipeline and reports the
   actual exported `W×H` on the saved toast. This was added after a 6144x6144
   interactive bitmap crashed the editor on device (`Canvas: trying to draw too
   large bitmap`).

## Consequences

- Full-resolution DNG editing on CPU can take seconds; the screen remains
  interactive and shows rendering progress/previous image while it completes.
- Upscale dimensions are inspectable without exporting.
- Editor rows keep the shared spreadsheet grid contract.

## Verification

- `EditorZoomTest` covers fit, 1:1 zoom, clamping, and zoom thresholds.
- On-device checks record pinch/pan, `1:1`/`Fit` bounds, overlay dimensions, and
  slider-before-options order on each tab.
