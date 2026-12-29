# FRMLN — UI/UX Design & Interaction Standards (`UI_UX_STANDARDS.md`)

**Status:** Normative (applies to all Compose UI, gesture, audio, and pipeline-feedback code under `com.frmln.camera.ui.*`)
**Design Ethos:** Machined Optical Instrument — zero ornament, zero ambiguity, zero accidental input.

---

## 1. Visual Grammar & Grid Cohesion

1. **Unified Hairline Architecture:** All deck modules sit flush inside a single edge-to-edge matte obsidian surface (`#07080A`) partitioned strictly by `1dp` architectural hairlines (`#2A2E37`). Never nest detached floating rounded cards or inner bordered boxes inside grid cells.
2. **Integrated Hero Shutter:** The primary shutter control must feel structurally built into its 2-row cell—never pasted on top as a separate card. Render a bold, solid accent circular shutter disc flush within the cell margins with FRMLN's 3-primitive mark (`┌ ● ┘`) engraved cleanly in matte obsidian at its center.
3. **Dual-Line Functional Motion:** Animations must carry real instrument telemetry, never decorative loops:
   - Top-left frameline bracket (`┌`): live capture progress (`request -> precapture -> exposure -> RAW handoff`).
   - Bottom-right frameline bracket (`┘`): live processing/saving progress (`DNG -> WebGPU band progress -> JPEG -> MediaStore`).
4. **Unobstructed Top Glass:** Keep the top edge of the live viewfinder 100% clear of HUD chrome so status bars, camera cutouts, and call pills never collide with controls. Place compact status and ratio badges symmetrically along the bottom seam flanking the drag handle.
5. **Contrast & State Hierarchy:**
   - Active / interactive values: Bone White (`#F2F2F0`).
   - Labels & secondary telemetry: Neutral Slate (`#8E95A2`).
   - Auto-managed / mode-locked controls: Muted Charcoal (`#4A505C`) for current readouts and Ghost (`#2D313A`) for neighboring drum values.
   - Single active accent (`#FF5A1F` International Orange default, or user-selected studio swatch) reserved for the shutter disc, active mode/lock dots, active settings options, and active progress sweeps.

---

## 2. Typography Discipline

1. **Geometric Neo-Grotesque Readouts:** Use clean geometric sans-serif (`Inter` Medium / SemiBold) with mandatory `fontFeatureSettings = "tnum"` (tabular numerals) for all numeric HUD values (`EV`, `SPEED`, `ISO`, `LENS`, `FOCUS`, ratio badges) and uppercase control labels.
2. **No Boxy / Slashed-Zero Monospace on Hero Controls:** Avoid coding monospace fonts with slashed zeros (`0`) on primary camera dials; tabular sans numerals prevent horizontal jitter while maintaining crisp optical legibility.
3. **Consistent Typographic Hierarchy:**
   - Micro-labels (`LENS`, `MODE`, `EV`, `SPEED`, `ISO`, `FOCUS`): `9–10sp`, uppercase, `+0.08em` tracking.
   - Primary readouts (`24MM`, `AUTO`, `0`, `125`, `3200`): `17–24sp`, tight optical tracking (`-0.02em`), `tnum`.
   - Superscript units (`MM`, `M`): crisp `9sp` superscript aligned to numeral cap height.

---

## 3. Strict Mode-Lock Discipline & Clear Guidance

1. **Never Silently Mutate Camera Mode:**
   - **`AUTO` (`P`):** `SPEED`, `ISO`, and `FOCUS` are locked (read-only live metering). `EV` is active.
   - **`S` (Shutter Priority):** `SPEED`, `EV`, and `FOCUS` are active. `ISO` is locked (auto-metered).
   - **`M` (Full Manual):** `SPEED`, `ISO`, and `FOCUS` are active. `EV` displays live metering only.
2. **Explicit Lock Feedback:** When a user taps or drags a locked tile (`SPEED`, `ISO`, or `FOCUS` in `AUTO`, or `ISO` in `S`), do **not** change the value or silently switch modes. Instead:
   - Pulse/highlight the `MODE` cell border and surface in the active accent color (`450 ms`).
   - Show a concise, auto-clearing hint (`"CHANGE MODE TO ADJUST"`).
   - Fire a distinct lock haptic (`REJECT` / `LONG_PRESS` fallback) so the user immediately learns to tap `MODE`.

---

## 4. Gesture Safety & System Navigation Exclusion

1. **Zero System-Back Conflicts:** Never bind horizontal swipe gestures across the viewfinder to aspect-ratio changes, because horizontal swipes fight Android's system edge back gesture.
2. **Orthogonal Aspect-Ratio Curtain:** Change capture aspect ratios via:
   - **Vertical drag** on the centered bottom viewfinder handle bar (`━━━`), stepping smoothly across `2:3`, `3:4`, `6:7`, `1:1` and revealing Settings when pulled up past `1:1`.
   - **Direct tap** on the bottom-right aspect-ratio badge (`2:3`, `3:4`, `6:7`, `1:1`, `9:16`, `1:2`).
   - **Hardware zoom keys** (`KEYCODE_ZOOM_IN` / `KEYCODE_ZOOM_OUT`).
3. **Zero Accidental Captures on Home / Recents Swipe:**
   - Never bind the primary shutter button to a bare `Modifier.clickable` touching the bottom screen edge.
   - Enforce a custom pointer guard on the shutter control that:
     - Ignores touches starting inside the bottom **`24dp`** system gesture strip.
     - Cancels immediately if pointer movement exceeds **`12dp`** (`touchSlop`) before release.
     - Cancels on multi-touch, pointer cancellation (`isConsumed`), release outside bounds, or press duration `> 750 ms`.
     - Fires **only** on a clean, deliberate, stationary single-finger press-and-release inside the shutter target.
   - Always reserve bottom navigation inset padding (`navigationBarsPadding()`) below the control deck.

---

## 5. Control Smoothness & Real-Time Camera Responsiveness

1. **Coalesced Camera2 Repeating Requests:** Rapid control scrubs (`EV`, `FOCUS`, `SPEED`, `ISO`) must coalesce onto a single pending repeating-request runnable on the camera `HandlerThread` so only the newest parameter snapshot is submitted to the HAL. Never enqueue back-to-back repeating requests per drag event.
2. **Continuous Visual Tracking (120 fps):**
   - `EV` scrubbing must move its vernier tick ruler smoothly 1:1 with finger drag in the draw phase (`Canvas`) and step cleanly across each hardware compensation step (`CONTROL_AE_COMPENSATION_STEP`), displaying smooth rounded EV values (`0`, `+0.3`, `+0.7`, `+1.0`).
   - `FOCUS` cells must use a single unified pointer recognizer (avoiding stacked double-tap delays) and perceptual diopter mapping (`diopters = maxDiopters * t^1.6`) for lag-free manual focus pulls.
   - `SPEED` and `ISO` drums must operate on standard photographic predefined ladders filtered to hardware capabilities.
3. **Deferred State Reads:** Read frame-rate animation values (`Animatable`, `animateFloatAsState`, drag offsets) inside `Canvas` / `drawBehind` / `layout` scopes to avoid recomposing the HUD tree during drags or captures.

---

## 6. Color Look Distinctiveness & Export Traceability

1. **Visually Unmistakable Built-In Looks:** Every built-in look (`NEUT`, `CHRM`, `MONO`) must exhibit a clear, intentional, calibrated color & tonal signature visible immediately on real camera captures—never imperceptible micro-offsets.
   - `NEUT`: Honest, natural color with crisp tonal balance and smooth neutral highlight rolloff.
   - `CHRM`: Distinct cool filmic / urban negative signature—airy lifted shadows with cool cyan-slate undertone, muted olive-teal foliage, protected warm skin and amber highlights.
   - `MONO`: Rich warm-weighted silver monochrome with deep blacks and high tonal separation.
2. **Configuration Traceability on Saved Media:** Every saved capture pair must embed its active look configuration directly into both:
   - Filename stem: `FRMLN_yyMMdd_HHmmss_SSS_<LOOK>.jpg` / `.dng` (e.g., `FRMLN_261229_160512_327_CHRM.jpg`).
   - EXIF metadata (`TAG_IMAGE_DESCRIPTION`: `FRMLN · <LOOK> · <RATIO>`, plus `TAG_COPYRIGHT`).

---

## 7. Tactile Audio & Haptic Precision

1. **Dry Synthesized Impulses:** All mechanical cues are 48 kHz mono 16-bit PCM impulses (`<= 24 ms`, zero reverb tail, preloaded via `SoundPool`) with stream deduplication and `25 ms` dial-tick throttling.
2. **Semantic Feedback Mapping:**
   - Shutter release -> metallic leaf-shutter click + `CONFIRM` haptic.
   - Aspect-ratio curtain detent -> pitch-stepped mechanical slide click (`frmln_ratio_*`) + `SEGMENT_TICK`.
   - Settings drawer open/close -> mechanical latch + `CLOCK_TICK`.
   - Predefined drum / EV / focus step -> crisp dry dial tick (`-9 dBFS`) + `SEGMENT_FREQUENT_TICK` (heavier `CONTEXT_CLICK` at hardware bounds).
   - Locked control tap -> silent/reject haptic + visual `MODE` pulse (no dial tick).
