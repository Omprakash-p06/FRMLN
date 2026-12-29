# FRMLN — UI/UX Design & Interaction Standards (`UI_UX_STANDARDS.md`)

**Status:** Normative (applies to all Compose UI, gesture, audio, and pipeline-feedback code under `com.frmln.camera.ui.*`)
**Design Ethos:** Machined Optical Instrument — zero ornament, zero ambiguity, zero accidental input.

---

## 1. Visual Grammar & Locked `5×4` Uniform Modular Matrix

The perfected FRMLN portrait camera layout is a **strict, flush, edge-to-edge `5×4` uniform modular matrix** anchored below the live viewfinder. **Do not break this geometry** when adding future features; place secondary or multi-frame tools inside the `TOOLS` sheet or Settings curtain rather than adding rows or columns to the primary deck.

1. **Unified Hairline Architecture:** All deck modules sit flush inside a single edge-to-edge matte obsidian surface (`#07080A`) partitioned strictly by `1dp` architectural hairlines (`#2A2E37`). Never nest detached floating rounded cards or inner bordered boxes inside grid cells.
2. **One Uniform Cell Unit (`5` Columns × `4` Rows):**
   - Total width is partitioned into **5 equal unit columns** (`unitWidth = maxWidth / 5`).
   - Every row in the 4-row deck shares **one identical unit height** (`deckUnitHeight`), computed directly from the remaining height beneath the native `2:3` full-bleed viewfinder:
     ```text
     deckUnitHeight = ((maxHeight - twoThreeHeight) / 4).coerceIn(unitWidth * 0.78, unitWidth * 1.05)
     ```
   - This guarantees **zero dead gap** between the bottom seam of the `2:3` live viewfinder and the top edge of the control deck on tall modern displays (`~20:9` / `1080×2392`), while keeping cells square-proportioned on compact displays.
   - Multi-cell controls occupy exact integer multiples of the unit block (`1×1`, `2×1`, `2×2`, `1×3`) — never bespoke arbitrary pixel widths or heights.
3. **Locked Column & Row Matrix Topology:**
   - **Row 0 — Top Utility Rail (`5 × 1` aligned to exact deck column boundaries):**
     - Col 0 (`1u`): **`ROLL`** (`GALLERY` / capture count)
     - Col 1 (`1u`): **`WB`** (White Balance, long-press remappable utility slot)
     - Col 2 (`1u`): **`GRID`** (Frameline grid toggle, long-press remappable utility slot)
     - Col 3 (`1u`): **`LOOK`** (Active color look: `NEUT` / `CHRM` / `MONO` / custom LUT)
     - Col 4 (`1u`): **`TOOLS`** (Active tools count / opens `TOOLS` sheet for Presets, LUTs, Histogram, Peaking, Zebras, **AEB Bracketing**, and **Intervalometer**)
   - **Rows 1–3 — Lower Instrument Matrix (`5 × 3`):**
     - **Col 0 (`1u × 3r`):** `LENS` (`1×1`, cycles verified rear RAW lenses e.g. `15MM` / `24MM` / `47MM`), `MODE` (`1×1`, `AUTO` / `S` / `M`), `FOCUS` (`1×1`, `AUTO` or continuous manual distance).
     - **Cols 1–2 (`2u × 3r`):** `EV` vernier ruler (`2×1` on Row 1) over the integrated **Hero Shutter** (`2×2` spanning Rows 2–3).
     - **Col 3 (`1u × 3r`):** Continuous sliding **`SPEED`** drum (previous / active / next shutter steps, framed by subtle inward `▸ ◂` mechanical detent notches).
     - **Col 4 (`1u × 3r`):** Continuous sliding **`ISO`** drum (previous / active / next ISO steps, framed by matching `▸ ◂` detent notches).
4. **Integrated Hero Shutter (`2×2` Cell):** The primary shutter control is structurally machined into its `2×2` cell—never pasted on top as a floating card. Render a bold solid accent circular disc flush within the cell margins with FRMLN's 3-primitive mark (`┌ ● ┘`) engraved cleanly in matte obsidian at its center.
5. **Dual-Line Functional Motion:** Animations carry real instrument telemetry, never decorative loops:
   - Top-left frameline bracket (`┌`): live capture progress (`request -> precapture -> exposure -> RAW handoff`).
   - Bottom-right frameline bracket (`┘`): live processing/saving progress (`DNG -> WebGPU band progress -> JPEG -> C2PA -> MediaStore`).
6. **Unobstructed Top Glass:** Keep the top edge of the live viewfinder 100% clear of HUD chrome so status bars, camera cutouts, and active call pills never collide with controls. Place compact status (`LOOK · DNG+JPG`) and ratio (`2:3`) badges symmetrically along the bottom viewfinder seam flanking the drag handle.
7. **Contrast & State Hierarchy:**
   - Active / interactive values: Bone White (`#F2F2F0`).
   - Labels & secondary telemetry: Neutral Slate (`#8E95A2`).
   - Auto-managed / mode-locked controls: Muted Charcoal (`#4A505C`) for current readouts and Ghost (`#2D313A`) for neighboring drum values.
   - Single active accent (`#FF5A1F` International Orange default, or user-selected studio swatch) reserved for the shutter disc, active mode/lock dots, active settings options, and active progress sweeps.

---

## 2. Typography Discipline

1. **Geometric Neo-Grotesque Readouts:** Use clean geometric sans-serif (`Inter` Medium / SemiBold) with mandatory `fontFeatureSettings = "tnum"` (tabular numerals) for all numeric HUD values (`EV`, `SPEED`, `ISO`, `LENS`, `FOCUS`, ratio badges, progress percentages) and uppercase control labels.
2. **No Boxy / Slashed-Zero Monospace on Hero Controls:** Avoid coding monospace fonts with slashed zeros (`0`) on primary camera dials; tabular sans numerals prevent horizontal jitter while maintaining crisp optical legibility.
3. **Consistent Typographic Hierarchy:**
   - Micro-labels (`LENS`, `MODE`, `EV`, `SPEED`, `ISO`, `FOCUS`, `ROLL`, `WB`, `GRID`, `LOOK`, `TOOLS`): `9–10sp`, uppercase, `+0.08em` tracking.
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
   - Show a concise, auto-clearing hint (`"SWITCH MODE FROM AUTO TO ADJUST <CONTROL>"`).
   - Keep locked taps silent on routine vibration; reserve subtle feedback for deliberate actions.

---

## 4. Gesture Safety, Native RAW Ratios & Curtain Handle

1. **Native RAW-Capable Default Aspect Ratios:** Default ratios are restricted to the 4 optically grounded RAW-supported ratios (`1:1`, `6:7`, `3:4`, `2:3`), removing tall `9:16` / `1:2` crops that waste sensor area and collide with deck height.
2. **Zero System-Back Conflicts:** Never bind horizontal swipe gestures across the viewfinder to aspect-ratio changes, because horizontal swipes fight Android's system edge back gesture.
3. **Generous Seam-Straddling Curtain Drag Handle:**
   - Anchor a centered pill bar (`56dp × 3.5dp`) flush along the bottom edge of the active viewfinder frame (including at full-bleed `2:3`, never stuck mid-screen).
   - Surround it with a generous **`88dp`-tall unclipped touch hitbox** straddling the viewfinder seam so grabbing and pulling up/down feels effortless on the first touch.
   - Dragging steps smoothly across `2:3 ↔ 3:4 ↔ 6:7 ↔ 1:1`, and pulling up past `1:1` opens the `SettingsCurtainSheet`.
   - Direct tap on the bottom-right ratio badge (`2:3`, `3:4`, `6:7`, `1:1`) or hardware zoom keys (`KEYCODE_ZOOM_IN` / `KEYCODE_ZOOM_OUT`) also step ratios cleanly.
4. **Zero Accidental Captures on Home / Recents Swipe:**
   - Never bind the primary shutter button to a bare `Modifier.clickable` touching the bottom screen edge.
   - Enforce a custom pointer guard on the shutter control that:
     - Ignores touches starting inside the bottom **`24dp`** system gesture strip.
     - Cancels immediately if pointer movement exceeds **`12dp`** (`touchSlop`) before release.
     - Cancels on multi-touch, pointer cancellation (`isConsumed`), release outside bounds, or press duration `> 750 ms`.
     - Fires **only** on a clean, deliberate, stationary single-finger press-and-release inside the shutter target.
   - Always reserve bottom navigation inset padding (`navigationBarsPadding()`) below the control deck.

---

## 5. Control Smoothness, Sliding Drums & Full-Res Live Preview

1. **Full-Resolution Optical Preview & Normalized OIS:**
   - Select the highest crisp `4:3` `SurfaceTexture` preview size matching the active sensor aspect ratio (`>= 2048×1536` on 12 MP+ sensors) rather than capping preview width to `1080px`.
   - Enable `LENS_OPTICAL_STABILIZATION_MODE_ON` (when supported) with `CONTROL_VIDEO_STABILIZATION_MODE_OFF` so both viewfinder framing and still RAW/JPEG captures benefit from optical stabilization without electronic crop jitter.
2. **Coalesced Camera2 Repeating Requests:** Rapid control scrubs (`EV`, `FOCUS`, `SPEED`, `ISO`) must coalesce onto a single pending repeating-request runnable on the camera `HandlerThread` so only the newest parameter snapshot is submitted to the HAL.
3. **Continuous Spring-Animated `SPEED` & `ISO` Drums:**
   - Both `SPEED` and `ISO` drums animate vertical sliding transitions smoothly (`spring(stiffness = StiffnessMediumLow, dampingRatio = DampingRatioNoBouncy)`) whenever stepping manually **or** tracking live AUTO metering.
   - In `AUTO` mode, damp live exposure readouts with a **`400 ms` quantization throttle** so numbers slide gracefully instead of jittering erratically every frame.
   - Render `EV` vernier ticks 1:1 with finger drag in the draw phase (`Canvas`) and map `FOCUS` with a perceptual curve (`diopters = maxDiopters * t^1.6`).
4. **Deferred State Reads:** Read frame-rate animation values (`Animatable`, `animateFloatAsState`, drag offsets) inside `Canvas` / `drawBehind` / `graphicsLayer` scopes to avoid recomposing the HUD tree during drags or captures.

---

## 6. Film Roll Gallery & Verified `JPG + RAW` Merge View

1. **Full-Screen Professional Overlay:** Render `FilmRoll` as a full-screen edge-to-edge Compose overlay with `statusBarsPadding().displayCutoutPadding().navigationBarsPadding()` (never inside a narrow platform `Dialog` that clips bottom actions).
2. **Rangefinder Vector Navigation:**
   - Grid header uses a sharp right-pointing chevron (`>`) to return straight to the live viewfinder.
   - Detail viewer header uses a crisp back arrow (`←`) to return to the film roll grid.
3. **Razor-Sharp Rendering & Full-Res Zoom:**
   - Decode grid thumbnails (`540px`, `thumbv4_` cache) and detail views (`2560px`, switching seamlessly to native full resolution above `1.45×` pinch/double-tap zoom) directly through `ImageDecoder` (`SkRawCodec` for 16-bit DNG, native decoder for JPEG). Never use low-res `MediaStore` micro-thumbnails.
4. **3-Mode Inspector (`JPG` | `RAW` | `MERGE`) & Progress Feedback:**
   - For paired captures (`hasBoth`), expose a 3-segment top pill switcher: **`JPG`** (graded JPEG), **`RAW`** (16-bit DNG), and **`MERGE`** (Lightroom-style combined master).
   - Selecting **`MERGE`** verifies matching C2PA signatures on the pair, fuses high-frequency uncompressed 16-bit DNG luminance micro-detail and highlight latitude into the graded JPEG look without shifting color, C2PA-signs the combined master (`frmln.combined: true`), and displays a live animated progress bar (`0%..100%`) with stage telemetry (`VERIFYING C2PA SIGNATURES` -> `DECODING 16-BIT RAW & JPG` -> `FUSING MICRO-DETAIL & TONE` -> `WRITING & SIGNING MASTER`) over the dimmed underlying frame (never wiping existing content).
5. **Always-Visible Action Bar & High-Quality Sharing:**
   - Pin EXIF telemetry + source badge (`GRADED JPG` / `16-BIT DNG` / `COMBINED JPG+RAW`) and the split `SHARE | DELETE` action bar above the bottom navigation bar.
   - `SHARE` provides full-resolution **`Combine JPG + RAW (Enhanced)`** (with inline progress bar), `Full-resolution JPEG`, `Original 16-bit RAW (DNG)`, `JPEG + RAW pair`, and `Uncompressed ZIP archive` via `FileProvider`.

---

## 7. Color Look Distinctiveness & Export Traceability

1. **Visually Unmistakable Built-In Looks:** Every built-in look (`NEUT`, `CHRM`, `MONO`) exhibits a clear, calibrated signature visible immediately in both live preview and developed JPEG:
   - `NEUT`: Honest, natural color with crisp tonal balance and smooth neutral highlight rolloff.
   - `CHRM`: Distinct cool filmic / urban negative signature—airy lifted shadows with cool cyan-slate undertone, muted olive-teal foliage, protected warm skin and amber highlights.
   - `MONO`: Rich warm-weighted silver monochrome with deep blacks and high tonal separation.
2. **Configuration Traceability on Saved Media:** Every saved capture pair embeds its active look configuration directly into both:
   - Filename stem: `FRMLN_yyMMdd_HHmmss_SSS_<LOOK>[_AEB{-1|0|+1}].jpg` / `.dng`.
   - EXIF `ImageDescription` (`FRMLN | <LOOK> | <RATIO>`) and C2PA `c2pa.actions.v2` parameters (`frmln.look`, `frmln.ratio`, `frmln.lut`, `frmln.lutMix`, `frmln.aeb`, `frmln.combined`).

---

## 8. Tactile Audio & Restrained Haptic Precision

1. **Dry Synthesized Impulses:** All mechanical cues are 48 kHz mono 16-bit PCM impulses (`<= 24 ms`, zero reverb tail, preloaded via `SoundPool`) with stream deduplication and `25 ms` dial-tick throttling.
2. **Restrained, Non-Buzzing Haptics:** Never buzz on every routine button press, sheet open, or locked tap. Reserve crisp, subtle haptics strictly for physical optical events:
   - Shutter release -> metallic leaf-shutter click + single `CLOCK_TICK` haptic.
   - Aspect-ratio curtain detent -> pitch-stepped mechanical slide click (`frmln_ratio_*`) + `CLOCK_TICK`.
   - Active manual dial scrub (`EV` / `SPEED` / `ISO` / `FOCUS`) -> dry dial tick + throttled (`>= 45 ms`) `CLOCK_TICK`.
   - Routine toggles, settings switches, and locked taps -> **zero vibration** (visual/audio feedback only).
