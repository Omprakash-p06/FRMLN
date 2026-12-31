# FRMLN — UI, Brand, Interaction & Audio Specification (`UI_SPEC.md`)

**Design Language:** Machined Modular Rangefinder Instrument Deck
**Framework:** 100% Native Jetpack Compose (`com.frmln.camera.ui.*`)
**Target Orientation:** Portrait locked (`MainActivity`) with sensor-rotated EXIF/DNG orientation metadata

---

## 1. Brand Mark & Launcher Icon Specification

### 1.1 Emblem: Diagonal Frameline + Capture Dot
FRMLN's emblem communicates the app's exact operation—**framing + capture**—in **three vector primitives** on a matte obsidian canvas (`#0D0E11`):
1. **Top-Left L-Bracket (`┌`):** Sharp 90-degree corner, square (`butt`) stroke caps, Bone White (`#F2F2F0`).
2. **Bottom-Right L-Bracket (`┘`):** Symmetrical opposite corner, Bone White (`#F2F2F0`).
3. **Center Capture Dot (`●`):** Solid circle in International Orange (`#FF5A1F`) centered dead-middle between the brackets with generous negative space.

### 1.2 Adaptive Icon & Lockup Geometry
- **Android Adaptive Icon (`108x108dp`):** Icon-only (zero text). The 3-primitive mark occupies a compact **`36x36dp` visual footprint** centered at `(54, 54)`—well inside Android's `66x66dp` safe zone so circle, squircle, rounded-square, and teardrop launcher masks preserve even dark padding.
- **Monochrome / Material You (`ic_launcher_monochrome.xml`):** Same 3 primitives rendered in flat `currentColor` tint; stays legible down to `24dp`.
  - *Resource note:* `res/mipmap-anydpi-v26/ic_launcher.xml` already points its `<monochrome>` slot at `@drawable/ic_launcher_foreground`; if a dedicated monochrome vector is split out later, keep the same `36×36dp` geometry, omit the orange fill, and use a single `currentColor` tint so themed icons render correctly.
- **Vertical Wordmark Lockup (`assets/logo/frmln-poster.svg`):** Emblem centered directly above squared, wide-set uppercase `FRMLN` (`IBM Plex Mono` Medium, `+0.18em` tracking), with the orange capture dot aligned vertically over the center of the `M`. Used on README, splash screen, and About sheet.

---

## 2. Design Tokens (`ui/theme/FrmlnTokens.kt`)

### 2.1 Color System
| Token | Hex | Role |
|---|---|---|
| `Chassis` | `#0D0E11` | Root background behind the continuous control grid |
| `DeepBlack` | `#07080A` | Continuous deck and image well |
| `GridLine` | `#2A2E37` | Single shared 1 dp separator |
| `ModuleSurface` | `#14161B` | Secondary readout surface, square corners |
| `ModuleSurfaceActive` | `#1E2129` | Active grid cell |
| `ModuleBevel` | `#262930` | Secondary outline for standalone status panels |
| `TextPrimary` | `#F2F2F0` | Active numeric values, primary icons, frameline brackets |
| `TextSecondary` | `#8E95A2` | Uppercase micro-labels (`LENS`, `MODE`, `EV`, `SS`, `ISO`, `MF`, `AP`) |
| `TextMuted` | `#4A505C` | Auto-managed or hardware-unavailable values |
| `AccentOrange` | `#FF5A1F` | Primary active accent: vernier center needle, manual lock dot, active focus reticle, logo dot, active utility-slot indicator, Focus Peaking edge tint |
| `AccentAmber` | `#FF9500` | Clipping warning, exposure/aperture bound warning, local C2PA badge (`StrongBox Local` / `KeyStore Local`), missing/corrupt User LUT diagnostic |
| `AccentSignal` | `#34C759` | `C2PA Verified` Trust List badge, AF-locked reticle |
| `ShutterRing` | `#E8E8E4` | Outer milled bezel of the concentric shutter control |
| `ShutterCore` | `#1D1F25` | Recessed inner shutter disc |
| `MatteOverlay` | `#A60D0E11` | ~65% alpha mask dimming sensor area outside active frameline crop |
| `ErrorRed` | `#E53935` | Driver error / RAW unsupported / thermal warning / User LUT import rejection |
| `PeakingOverlay` | `#FF5A1F` | Preview-only Focus Peaking tint (same hex as International Orange; SRS §10.6) |
| `ZebraStripe` | `#F2F2F0` | Preview-only Highlight Zebra diagonal-stripe tint (Bone White at 85% mix; SRS §10.6) |

### 2.2 Typography (`res/font/` + `FrmlnTypography.kt`)
- **Numeric Readouts (`MonoFamily`):** **`IBM Plex Mono`** (`Regular 400`, `Medium 500`, `SemiBold 600`) with `fontFeatureSettings = "tnum"` (tabular numerals) mandatory on every numeric text element so rapidly changing values (`1/4000`, `1/60`, `2"`, `ISO 3200`) never jitter horizontally.
- **Labels & Pills (`SansFamily`):** **`Inter`** (`Medium 500`, `SemiBold 600`), uppercase `10sp`, `+0.08em` letter spacing.
- **Type Scale:**
  - `HeroValue`: `20sp` SemiBold Mono (`MODE`, `EV` hero)
  - `TileValue`: `18sp` Medium Mono (`SS`, `ISO`, `LENS`, `MF`)
  - `PillLabel`: `11sp` SemiBold Sans (`NEUT`, `3:2`, `RAW+JPG`)
  - `MicroLabel`: `10sp` Medium Uppercase Sans (`+0.08em` tracking)
  - `Telemetry`: `9sp` Regular Mono (histogram labels, EXIF strip)

### 2.3 Motion & Spring Tokens
- **Frameline Bracket Transition:** `spring(dampingRatio = 0.82f, stiffness = 420f)` (~180 ms crisp mechanical settle).
- **Shutter Core Compression:** `animateFloatAsState(targetValue = if (pressed) 0.94f else 1.0f)` with `tween(65ms)`.
- **Focus Reticle:** Scale `1.25f -> 1.0f` over `140ms`, color transitions `AccentOrange` (hunting) -> `AccentSignal` (locked), fades to `0.35f` alpha after 1.2s.
- **Module State Change:** `animateColorAsState` `ModuleSurface -> ModuleSurfaceActive` over `90ms`; value text swaps without cross-fade so readouts stay crisp.
- **Viewfinder Ratio Detent:** each `48dp` horizontal drag detent commits the next frameline ratio atomically and animates the brackets with the same `spring(0.82f, 420f)` token; no rubber-band past the ladder (wraps).
- **Edge-Pull Sheet:** Quick Settings (right-edge pull) and Film Roll (left-edge pull) track the pointer 1:1, settle open/closed with `spring(dampingRatio = 0.85f, stiffness = 380f)`, and abort with a spring-back if released below threshold.
- **Sheet / Preset Apply:** `Look`/`Remap`/`Presets`/`Aperture` sheets enter with `fadeIn + slideInVertically` over `140ms`; preset chip highlight snaps with no cross-fade (`Custom` appears immediately on manual edit).
- **Overlay Toggles:** Focus Peaking and Highlight Zebras toggle on the next preview frame (`<= 1 frame`), with no animated fade over the viewfinder.

---

## 3. Single-Screen Layout Anatomy (Portrait)

```text
+----------------------------------------------------+
| [24mm]   [|||||| histo ||||||]   [3:2]   [C2PA o]  |  <- Top Telemetry Bar (36dp, translucent)
|                                                    |
|   ┌────────────────────────────────────────────┐   |
|   │                                            │   |  <- Full 4:3 Live Viewfinder Feed
|   │      Illuminated Frameline Brackets        │   |     (Live Preview Look + Outer Matte +
|   │            + Tap Focus Reticle             │   |      Tap-to-Focus/Meter)
|   │                                            │   |
|   └────────────────────────────────────────────┘   |
|                                                    |
|  ( Look: NEUT )  ( Ratio: 3:2 <> )  ( RAW+JPG )    |  <- Floating Seam Pill Strip (36dp)
|                                                    |     capture chip toggles RAW+JPG / RAW-ONLY
+----------------------------------------------------+
| +------------+ +-----------------+ +-------------+ |
| | LENS       | | EV   · · | · ·  | | FOCUS       | |  <- Row 1 (Height ~68dp)
| | 24mm       | | +0.0            | | AF-S / 1.4m | |     (Aperture chip if variable)
| +------------+ +-----------------+ +-------------+ |
| +------------+ +-----------------+ +-------------+ |
| | MODE       | | SS   · | · · ·  | | ISO  · | ·  | |  <- Row 2 (Height ~68dp)
| | M          | | 1/250           | | 400         | |
| +------------+ +-----------------+ +-------------+ |
| +------------+ +-----------------+ +-------------+ |
| | [thumb]    | |    (  (   )  )  | | [GRID] [WB] | |  <- Row 3 (Height ~78dp)
| | ROLL (14)  | |   dual-ring     | | AWB  5200K  | |
| +------------+ +-----------------+ +-------------+ |
+----------------------------------------------------+
```

- Run the grid edge to edge with square corners, 1 dp seams and no gutters. Put 8 dp padding inside labels. Minimum target is 48 x 48 dp.
- **Insets & system UI:** edge-to-edge; top telemetry bar respects `WindowInsets.statusBars` + `displayCutout`; bottom deck respects `WindowInsets.navigationBars`; hidden system bars during active viewfinder via `WindowInsetsControllerCompat` (swipe reveals transiently, auto-hide after 2.5 s).
- **Preview viewport:** the viewer container shows the full sensor feed; the active frameline crop is centered inside it with `MatteOverlay` dimming everything outside the crop. The viewfinder tap coordinate space matches the active crop rect (taps outside the crop still map by clamping to the nearest active-array edge; the reticle is drawn only inside the crop).
- **Telemetry bar contents (left -> right):** 35 mm equivalent focal length (`24mm`, falls back to raw focal length), live 256-bin histogram (drawn from preview luminance; bars log-scaled, `AccentOrange` at the two brightest occupied bins when clipping warning is active), active ratio label (`3:2`), C2PA status dot (color per §2.1 + tap opens provenance detail). When a capability degraded (`uncalibrated` matrices, missing lens shading, DNG-only GPU), show a small `AccentAmber` / `ErrorRed` diagnostic chip beside the ratio label.
- **Viewfinder interactive zones (SRS §10.2):** the preview viewport defines left and right `24dp` edge-pull zones plus a central drag/tap surface. Tap (`< 8dp` movement) = AF/AE point; horizontal drag (`|dx| >= 12dp`, `|dx| > 1.5·|dy|`, starting outside the edge zones) = ratio scrub; right-edge leftward pull (`>= 64dp` or `>= 600dp/s`) = Quick Settings drawer; left-edge rightward pull = Film Roll (Phase 2). Edge-zone drags never step ratios; horizontal drags never pan metering. Zones are viewport-local so system back/home gestures still work.
- **Tap targets on Row 3:** `ROLL` thumbnail opens the Film Roll; the center tile is the concentric shutter; the right tile holds two utility slots (`[GRID] [WB]` by default) that are remappable per §11 — each utility slot's face shows its module label + compact readout (e.g. `WB 5200K`, `GRID` lit when on, `PEAK` lit in MF, `ZEBRA` lit when on, `PRESET` active preset name, `AP AUTO f/2.4` when variable aperture exists, `HISTO` when histogram toggled). Tapping `WB` opens the light-source/CCT sheet (readout derived from the CCT solver, non-scrubbable); tapping `GRID` toggles the 3×3 preview grid overlay; tapping a muted slot (e.g. `AP` on fixed aperture, `PEAK` in `AF-S`) plays only a light tick.
- **Right-edge Quick Settings drawer:** continuous line-divided sheet listing `Capture Format` (`RAW+JPG` / `RAW-ONLY` switch, persisted, always enabled), `User LUTs` (import/list/intensity, §13), `AEB 3-Frame Bracket` toggle, `Intervalometer` config row, `Attach coarse location` (opt-in), and `About / Diagnostics`; open/close via right-edge pull or a telemetry affordance; swipe/close button dismisses.
- **Row 3 utility slot defaults & remap:** defaults are `WB` and `GRID`; long-press any modular deck card (`500ms`, no drag) opens the `Remap Card` sheet (§11). A utility slot renders one of 7 modules (`WB`, `GRID`, `PRESET`, `AP`, `HISTO`, `PEAK`, `ZEBRA`) and shows an `AccentOrange` active indicator when it is a toggle in the on state or a focused control.

---

## 4. Camera Mode State Machine & Tile Behavior

| Mode | `EV` Tile | `SS` (Shutter) Tile | `ISO` Tile | `FOCUS` Tile |
|---|---|---|---|---|
| **`P` (Auto)** | **Active** (`TextPrimary`, scrubbable `±3.0 EV` in 1/3 stops) | Auto-metered (`TextMuted`, live readout; scrubbing auto-switches to `S`) | Auto-metered (`TextMuted`, live readout; scrubbing auto-switches to `M`) | `AF-S` (tap-to-focus) or scrub to lock `MF` |
| **`S` (Shutter Priority)** | **Active** (`TextPrimary`, scrubbable) | **Locked Manual** (`TextPrimary` + `AccentOrange` dot, scrubbable) | Auto-metered (`TextMuted`, live readout; scrubbing auto-switches to `M`) | `AF-S` or `MF` |
| **`M` (Full Manual)** | Live meter deviation readout (`TextSecondary`, non-scrubbable) | **Locked Manual** (`TextPrimary` + `AccentOrange` dot) | **Locked Manual** (`TextPrimary` + `AccentOrange` dot) | `AF-S` or `MF` |

- **Mode cycling:** tapping `MODE` cycles `P -> S -> M -> P` (with `frmln_module_click` sound + haptic). Switching `P -> S` seeds `SS` from the current auto-metered exposure time; switching to `M` seeds `ISO` from current auto sensitivity and keeps `SS`; returning to `P` clears manual locks.
- **EV range:** computed from `CONTROL_AE_COMPENSATION_RANGE` and `CONTROL_AE_COMPENSATION_STEP` (intersect device limits with ±3 EV and map 1/3 EV detents to supported compensation indices). In `M` mode, `EV` tile shows meter deviation: `measured EV - target EV` in 1/3 stops (`-2.0 ... +2.0` consumed from live `SENSOR_SENSITIVITY` / `SENSOR_EXPOSURE_TIME` and scene luminance estimate); positive deviation flashes `AccentAmber` at `> +0.7`.
- **Shutter display formatting:** `< 1s` as `1/4000`, `1/250`, `1/4`; `>= 1s` as `2"`, `1.3"`; step values snapped to `SENSOR_INFO_EXPOSURE_TIME_RANGE` (nanoseconds) then formatted. Scrubbing past hardware min/max clamps at bound.
- **ISO display:** integer (`50`, `400`, `3200`), snapped to nearest achievable step inside `SENSOR_INFO_SENSITIVITY_RANGE`; label `ISO` plus small `AUTO` tag when auto.
- **Double-Tap Reset:** Double-tapping `EV` resets to `0.0`; double-tapping `SS` releases shutter back to Auto (switches to `P` if ISO also auto, else `S` behavior per table); double-tapping `ISO` releases ISO back to Auto; double-tapping `FOCUS` releases manual focus back to `AF-S` (centered AF); double-tapping an already-auto tile is a no-op with a light tick.
- **FOCUS tile:** `AF-S` (tap-to-focus, centered default) / `MF · 1.4m` / `∞` when manual. Scrubbing the `FOCUS` tile when in `AF-S` enters `MF` at the current focus position; double-tap returns to `AF-S`. Manual focus rows show distance `1/diopters` rounded to 2 significant digits in meters, `∞` below `0.1` diopters. Tap-to-focus reticle states: orange hunting -> green locked (`AF_STATE_FOCUSED`), fades after 1.2 s; if AF fails (`NOT_FOCUSED`/`FAILED`) reticle returns orange and pulses once, no crash.
- **Focus/metering mapping test contract:** tapping a point `(u, v)` in the viewfinder crop maps through `MeteringCoordinateMapper` (sensor orientation, zoom crop, aspect ratio) to sensor active-array coordinates; metering rectangle min size `min(W, H) / 20`; AF and AE regions both update. If `CONTROL_MAX_REGIONS_AF == 0`, the tap still updates AE region when AE regions supported; otherwise tap is ignored with a light haptic.
- **Smart Variable-Aperture Assist (Phase 2, SRS §9.8/§10.4):** Active only when `LENS_INFO_AVAILABLE_APERTURES` exposes `m > 1` stops; fixed-aperture devices never show `AP` and never send `LENS_APERTURE`.
  - **`S` mode (`AUTO`):** the `AP` chip reads `AP AUTO · f/2.4` and follows the assist law: stop down to the smallest stop `>= N_req` when a slow shutter would overexpose at base ISO, open to the widest stop when `N_req <= N_1` (low light / fast action), clamp at the smallest stop with an `AccentAmber` warning on the `AP` and `EV` tiles when still overexposed, and compute auto ISO `S_req` snapped to 1/3 EV (`ISO` tile shows the derived value with `AUTO` tag).
  - When the current stop would require ISO above 400, show the widest feasible stop that respects the ISO floor. Always display the applied stop and ISO. Convert additive EV detents to hardware indices and report achieved offsets on limited brackets.
  - **Override:** tapping `AP` opens a compact stop sheet listing `AUTO` plus the raw hardware stops; choosing a stop shows `AP · f/4.0` with an `AccentOrange` manual dot (`AUTO` restores assist). Returning from `M` to `S` starts in `AUTO`. `P` keeps aperture automatic (no `LENS_APERTURE` sent); `M` uses the manual stop only.
  - **Warnings:** exposure-bound states are always icon + text on `AP`/`EV`, never color alone; values are clamped before any request is built.
- **Shooting Presets (Phase 2):** accessible from the `PRESET` utility slot and Quick Settings (`Presets`). The sheet lists the built-in presets of §12; one tap applies the entire bundle atomically, the active preset name shows on the `PRESET` slot and Look/`MODE` context, and any manual edit to a bundled field switches the highlight to `Custom` (no preset active). Preset application plays `frmln_module_click` + tick haptic.

---

## 5. 6-Step Frameline Ratio Ladder & Crop Math

Every `.dng` preserves the full native **4:3** sensor frame ($W_s \times H_s$). The active frameline masks the viewfinder and crops the developed `.jpg` symmetrically around the sensor center:

| Step | Label | Portrait Aspect ($W/H$) | Landscape Aspect ($W/H$) | Center Crop Formula (Landscape $W_s > H_s$) |
|---|---|---|---|---|
| 1 | `4:3` | `3:4` (`0.750`) | `4:3` (`1.333`) | Full frame ($W_c = W_s,\ H_c = H_s$) |
| 2 | `7:6` | `6:7` (`0.857`) | `7:6` (`1.167`) | $H_c = H_s,\ W_c = \lfloor H_s \cdot 7 / 6 \rfloor$ |
| 3 | `1:1` | `1:1` (`1.000`) | `1:1` (`1.000`) | $H_c = H_s,\ W_c = H_s$ |
| 4 | `3:2` | `2:3` (`0.667`) | `3:2` (`1.500`) | $W_c = W_s,\ H_c = \lfloor W_s \cdot 2 / 3 \rfloor$ |
| 5 | `16:9` | `9:16` (`0.5625`) | `16:9` (`1.778`) | $W_c = W_s,\ H_c = \lfloor W_s \cdot 9 / 16 \rfloor$ |
| 6 | `2:1` | `1:2` (`0.500`) | `2:1` (`2.000`) | $W_c = W_s,\ H_c = \lfloor W_s / 2 \rfloor$ |

- **Stepping:** Tap the `Ratio` pill to step forward (wraps `2:1 -> 4:3`); swipe left/right on the `Ratio` pill, horizontally drag across the viewfinder, or pinch/spread on the frameline boundary to step through steps 1–6. Hardware `KEYCODE_ZOOM_IN` / `KEYCODE_ZOOM_OUT` step the ladder. Every ratio commit (any source) plays the matching `frmln_ratio_*.wav` cue + tick haptic and animates the frameline brackets with the spring token.
- **Even-Pixel Alignment:** Crop origin $(x_0, y_0)$ and dimensions $(W_c, H_c)$ are rounded down to even integers (`x0 = ((Ws - Wc)/2) and -2`, widths/heights `and -2`, minimum 2 px) to stay aligned with 2x2 Bayer and 4:2:0 JPEG MCU blocks. Center stays within 1 px of the sensor center.
- **Orientation:** Portrait-locked UI displays the crop rotated by `SENSOR_ORIENTATION`; crop math runs in sensor-landscape coordinates and EXIF/DNG orientation tags carry the rotation. The `.dng` retains all active pixels and records the selected ratio as `DefaultCropOrigin/DefaultCropSize` only (non-destructive default hint).
- **Persisted state:** active ratio, active look, and last mode (plus capture format, deck layout, preset state, overlay toggles, User LUT selection/intensity, and AEB/Intervalometer defaults where applicable) persist across app restarts; an interrupted capture resets to the persisted ratio.

### 5.1 Direct Viewfinder Gestures (`ViewfinderGestureReducer.kt`, SRS §10.2)

| Gesture | Start zone | Trigger | Result |
|---|---|---|---|
| **Tap-to-focus/meter** | Anywhere inside viewfinder, outside active edge pull | Movement `< 8dp` on release | AF/AE point mapped to the active crop (`MeteringCoordinateMapper`); reticle animation |
| **Horizontal ratio scrub** | Anywhere inside viewfinder **except** `24dp` edge zones | `|dx| >= 12dp` and `|dx| > 1.5·|dy|`; accumulates `48dp` detents | Left drag advances `4:3 -> 7:6 -> 1:1 -> 3:2 -> 16:9 -> 2:1` (wraps); right drag reverses (wraps); each detent commits atomically with ratio cue + tick haptic; suppresses tap for that pointer |
| **Right-edge pull -> Quick Settings** | Pointer down within `24dp` inside the viewfinder viewport's **right** edge | Leftward drag `>= 64dp` or velocity `>= 600dp/s` | Quick Settings drawer tracks and settles open; below threshold springs closed with no change |
| **Left-edge pull -> Film Roll** | Pointer down within `24dp` inside the viewfinder viewport's **left** edge | Rightward drag `>= 64dp` or velocity `>= 600dp/s` | Film Roll screen opens (enabled with the Phase 2 gallery); below threshold springs closed |

- **Disambiguation:** edge-zone drags never step the ratio ladder; horizontal drags never pan the metering point; pointer cancel (`ACTION_CANCEL`) aborts any in-progress gesture without changing ratio or opening a sheet; no ratio change is committed if no detent was crossed before release. Edge zones are viewport-local (not the physical screen edge) so Android back/home edge gestures are never intercepted. Feedback latency for a detent cue target `< 20 ms`.

---

## 6. Vernier Scrubbing Gesture Physics (`VernierScrubTile.kt`)

- **Detent Spacing:** `18dp` of horizontal drag equals 1 discrete step (1/3 EV for `EV`/`SS`/`ISO`, or 1/24th of calibrated diopter range for `MF`). Implementation accumulates raw drag dx (`detentAccumulator += dx / 18dp.dpToPx()`) and emits a step whenever the accumulator crosses `±1`, carrying the remainder so slow drags never get stuck.
- **Visual Vernier Scale:** While `isDragging == true`, a hairline tick ruler illuminates along the top `10dp` of the active tile with major ticks every full stop (3 detents), minor ticks every 1/3 stop, and a fixed `AccentOrange` center needle. Drag direction moves values horizontally (`drag left -> lower` for EV/SS/ISO; `drag right -> closer focus` for MF).
- **Boundary Clamping:** Reaching hardware min/max clamps cleanly and triggers a slightly heavier boundary haptic without wrapping around.
- **Sound:** Each emitted detent plays `frmln_dial_tick.wav` at reduced volume (`0.45f`), throttled to one tick per 25 ms; boundary clamps play the same tick at full volume with boundary haptic.
- **Cancel:** Lifting before accumulator crosses `±1` snaps the needle back; releasing while dragging commits the last emitted discrete value to `CameraViewModel` (platform request is rebuilt with the snapped hardware value from `CameraCapabilityProbe`).

---

## 7. Hardware Keys & Capture Interaction

- **Intercepted keys (`MainActivity.onKeyDown` / `dispatchKeyEvent`):**
  - `KEYCODE_VOLUME_DOWN (25)` and `KEYCODE_VOLUME_UP (24)`: shutter release on key down (`repeatCount == 0` only); consume both key down and key up so system media volume never changes.
  - `KEYCODE_CAMERA (27)`: shutter release when present.
  - `KEYCODE_ZOOM_IN (168)` / `KEYCODE_ZOOM_OUT (169)`: step ratio ladder up/down (with `frmln_ratio_*.wav`).
  - All other keys pass through unchanged to Compose/system.
- **Key guard:** a `HashSet<Int>` tracks pressed key codes; repeated `onKeyDown` events for the same key (`repeatCount > 0` or already in set) are consumed without firing. Clearing happens in `onKeyUp`.
- **Capture feedback:** on shutter trigger the button core compresses `1.0 -> 0.94` (`tween 65ms`), `frmln_shutter.wav` plays, haptic `VIRTUAL_KEY`/`CONFIRM` fires, and a single `MatteOverlay` flash (`120ms`, alpha 0.55 -> 0) plays over the viewfinder; the button is `isCapturing` disabled until the single-flight lock releases (target `< 150 ms`) or the capture fails.
- **Capture failure:** `ErrorRed` banner at bottom of viewfinder (`"Capture failed — try again"`) with haptic `REJECT`/heavy; GPU failure shows `"GPU unavailable — RAW only"` `AccentAmber` chip and keeps the shutter enabled for DNG-only capture in either format. The seam-pill capture chip always toggles `RAW+JPG` / `RAW-ONLY` (persisted; applies to subsequent captures only, never cancels in-flight/queued work); in `RAW-ONLY` the roll receives `.dng`-only items marked with the `DNG` pill.
- **Backgrounding:** `onPause` closes the camera session and stops preview; `onResume` reopens and restores mode/ratio/look; in-flight develop continues on background worker, and a finished save raises a subtle `Snackbar`/status chip on return. Never hold camera open while permission dialog or another app is active.
- **First-run permission flow:** cold start without `CAMERA` shows a full-screen obsidian panel with the 3-primitive mark, one-line rationale ("FRMLN needs camera access to capture RAW stills"), a single primary button `Grant camera access`, and a secondary `Not now` (exits cleanly / shows rationale state). After "Don't ask again", the primary button becomes `Open app settings` (`Settings.ACTION_APPLICATION_DETAILS_SETTINGS`) and denial state persists. Location is never requested at first run; it is requested lazily only when the user enables "Attach coarse location" in the About/Diagnostics sheet.
- **Accessibility:** every interactive module carries a `contentDescription` with label + current formatted value + state (e.g., `"Shutter speed, 1 over 250 second, manual"`); `stateDescription` updates on change; touch targets ≥ `48dp`; the errors never rely on color alone (icon + text); overlay/utility toggles expose `stateDescription` "on"/"off"; haptics/sounds respect system-enabled toggles for those channels.

### 7.1 Live Manual Assist Overlays (`PreviewOverlayPass.kt`, SRS §10.6)

Preview-only, GPU-composited after the live look grade + exact sRGB OETF (+ active User LUT) and before display swapchain; they never touch `.dng`, `.jpg`, thumbnails, shared files, or histogram statistics. Target cost `< 2 ms` per 1080p preview frame.

- **Focus Peaking (`PEAK` utility slot):** drawn only when the `PEAK` slot is on **and** focus mode is `MF` **and** the GPU preview path is active. Compute display-encoded luminance `L = 0.2126·R_enc + 0.7152·G_enc + 0.0722·B_enc`; apply the 3×3 Sobel kernels (`gx = [[-1,0,1],[-2,0,2],[-1,0,1]]·L`, `gy = [[-1,-2,-1],[0,0,0],[1,2,1]]·L`, top row first); edge magnitude `m = sqrt(gx² + gy²) / 4`; coverage `α = clamp((m - 0.10) / 0.20, 0, 1) · 0.85`; where `α > 0`, blend the encoded pixel toward `PeakingOverlay` `#FF5A1F` (`out = mix(pixel, #FF5A1F, α)`). In `AF-S` the `PEAK` slot is muted and no peaking draws. The `PEAK` slot shows an `AccentOrange` active indicator when enabled.
- **Highlight Zebras (`ZEBRA` utility slot):** drawn whenever the `ZEBRA` slot is on, in any focus/mode state, on the display-encoded graded preview. Mask pixel where `max(R_enc, G_enc, B_enc) >= 0.98` (fixed threshold, inclusive, evaluated pre-overlay); within masked pixels draw 45° diagonal stripes anchored to preview pixel coordinates where `((x + y) mod 8) < 3` (8-px period, 3-px wide), blended 85% toward `ZebraStripe` `#F2F2F0`; all unmasked pixels and non-stripe masked pixels are unchanged.
- **Stacking:** peaking is applied first, then zebra; the zebra mask is always evaluated on the pre-overlay encoded pixel so clip stripes stay legible regardless of peaking. Both toggles persist and show an `AccentOrange` indicator on their utility slots.

---

## 8. Original Mechanical Audio & Haptic Spec (`res/raw/` + `SoundPool`)

All audio assets are **originally synthesized** 48 kHz, 16-bit mono PCM `.wav` impulses with zero reverb tail and peak normalized to `-3 dBFS`:

| Event | Asset | Acoustic Synthesis Envelope | Haptic Primitive |
|---|---|---|---|
| **Shutter Release** | `frmln_shutter.wav` | 22ms damped dual-transient metallic leaf-shutter click (2.8 kHz + 900 Hz body thump) | `PRIMITIVE_CLICK` / `EFFECT_CLICK` |
| **Module / Mode Switch** | `frmln_module_click.wav` | 10ms crisp machined detent impulse (3.4 kHz bandpass transient) | `EFFECT_TICK` |
| **Vernier 1/3 EV Tick** | `frmln_dial_tick.wav` | 6ms ultra-dry micro-ratchet click (4.2 kHz, -9 dBFS) | `PRIMITIVE_LOW_TICK` |
| **Ratio Step 1–6** | `frmln_ratio_4_3.wav` .. `frmln_ratio_2_1.wav` | Six subtle pitch-stepped mechanical mask-slide clicks (fundamental descending cleanly from 1.6 kHz at `4:3` down to 850 Hz at `2:1`) so the user hears the exact ratio step | `PRIMITIVE_TICK` |
| **Discard / Delete** | `frmln_discard.wav` | 18ms low damped mechanical latch release (420 Hz) | `EFFECT_HEAVY_CLICK` |

- **Audio engine contract (`MechanicalAudioEngine.kt`):** `SoundPool.Builder().setMaxStreams(6).setAudioAttributes(USAGE_ASSISTANCE_SONIFICATION / CONTENT_TYPE_SONIFICATION)`. Load all assets in `onResume`/init and track `OnLoadCompleteListener`; play only after load completes (skip silently if still loading, never crash). Stop the previous instance per sound ID before replay (`stop(streamId)` then `play`), volume `1.0f` for shutter/module/ratio, `0.45f` for vernier ticks, release pool in `onDestroy`. All calls are non-blocking on the main thread after preload; target start latency `< 20 ms`.
- **Haptics (`HapticFeedbackController.kt`):** use view `performHapticFeedback(flags)` with API-aware constants (`VIRTUAL_KEY`/`CONFIRM` on API 30+, `KEYBOARD_TAP`/`CONTEXT_CLICK` fallback), no heavyweight `Vibrator` patterns; boundary clamp uses `LONG_PRESS`/`CONTEXT_CLICK` (heavier). Respect disabled haptic feedback setting.
- **Mapping table:** shutter button + hardware shutter key -> `frmln_shutter.wav`; mode cycle, look cycle, ratio pill tap, capture-format toggle, deck remap selection, preset apply, Quick Settings/utility sheet open, AEB/Intervalometer start and completion -> `frmln_module_click.wav` (ratio additionally plays the ratio cue); vernier detent -> `frmln_dial_tick.wav`; ratio transitions from pill, swipe, hardware zoom keys, or viewfinder horizontal-drag detents -> `frmln_ratio_*.wav` + tick haptic; overlay toggle (`PEAK`/`ZEBRA`) and edge-pull sheet open -> `frmln_module_click.wav` (no new assets required); delete in detail sheet, User LUT delete, and cancelling AEB/Intervalometer -> `frmln_discard.wav`.

---

## 9. Error, Empty & Status Surfaces

- **Capability banner (startup):** if rear RAW unsupported, full-width `ErrorRed` banner under telemetry: `"RAW capture is not supported on this device"`; shutter disabled; capability list accessible via About.
- **Diagnostics chips:** `AccentAmber` chip when lens shading / color matrices / focus calibration fell back or the active User LUT is missing/corrupt (stage disabled for session, captures still succeed); `ErrorRed` chip when GPU self-test fails or camera disconnects (tap chip opens the diagnostics sheet with the last error message + "Retry" that re-probes hardware).
- **C2PA status dot colors:** `AccentSignal` = `C2PA Verified` (Tier 2 attested only), `AccentAmber` = `StrongBox Local` / `KeyStore Local` (Tier 1), `TextMuted` = `Unsigned`; the dot is always paired with text or accessible state.
- **RAW-Only status:** the seam pill capture chip reads `RAW-ONLY` and shows an `AccentOrange` active indicator; GPU-unavailable diagnostics remain informational (`"GPU unavailable — RAW only"`) and never block the shutter.
- **User LUT import errors:** `ErrorRed` inline message in the LUT sheet naming the failed rule (bad size/1D LUT/truncated/non-finite/domain/`> 16 MiB`/8-LUT quota/storage failure); active LUT and intensity remain untouched; temp files cleaned.
- **Aperture / exposure bounds:** `AccentAmber` icon + text warning on the `AP` and `EV` tiles when the selected shutter + base ISO would overexpose at the smallest stop or ISO clamps; never sends out-of-range values.
- **Histogram clipping:** when more than 0.5% of preview pixels sit at the top bin, the rightmost histogram edge and exposure values tint `AccentAmber`; does not override manual values. Zebra/peaking overlays never affect histogram statistics.
- **Capture queue indicator:** while a JPEG develop job is pending, the `ROLL` thumb tile shows a subtle orange progress hairline; at most 1 pending job, further shutter presses wait for the single-flight lock or queue per `PipelineCoordinator` rules. When a capture is queued, report `RAW saved · JPG queued`, then `JPG saved` when development actually publishes the companion JPEG.
- **Multi-frame status:** during an AEB burst a `CANCEL` chip appears above the deck and the roll shows an `AEB` pill on completed frames; during an Intervalometer run a status chip reads `INT 5s · 03/10` with a countdown ring around the shutter and a `Stop` action; completed captures are retained if either sequence is cancelled/interrupted, with a notice on return from background.
- **Corrupt deck/preset storage:** deck silently resets to documented defaults / presets to built-in list with an `AccentAmber` diagnostic chip on next open; user LUTs and C2PA state are preserved.
- **Empty states:** Film Roll with no captures shows the 3-primitive emblem, `"No captures yet"`, and `"Tap the shutter to begin"`; detail sheet loading shows the geometric C2PA spinner (thin rotating `AccentOrange` arc).

---

## 10. Film-Roll Gallery & Provenance Inspector (`ui/gallery/`)

- **Grid:** 3-column dark obsidian grid backed by `MediaStore` (`Pictures/FRMLN`, `IS_PENDING = 0`) with SHA-256-keyed persistent thumbnail cache (`cacheDir/thumbs/thumbv3_<sha256>` of content URI + size bucket), LRU-evicted on `TRIM_MEMORY`/low-memory.
- **Pairing:** `.jpg` and `.dng` sharing the same `FRMLN_yyMMdd_HHmmss` stem display as one item with `RAW+JPG` pill; `.dng`-only captures (`RAW-ONLY` or GPU unavailable) show the `DNG` pill; AEB frames pair by base stem + `_AEB-1` / `_AEB0` / `_AEB+1` suffix and each tile carries an `AEB` marker (e.g., `-1 EV`, `0 EV`, `+1 EV` in the detail strip); sorting newest first by `date_added DESC, _display_name DESC`; cursor keyset pagination (no offset); pull-to-refresh queries again; the Film Roll opens via the left-edge viewfinder pull and the `ROLL` thumb.
- **Badges:** Each tile shows `RAW+JPG` or `DNG` pill (plus `AEB` and a compact `LUT` tag when the JPEG manifest carries `frmln.lut` with `frmln.lutMix > 0`) and a corner C2PA status dot (`AccentSignal` = `C2PA Verified`, `AccentAmber` = `StrongBox Local` / `KeyStore Local`, `TextMuted` = `Unsigned`). The tile's corner badge never shows `C2PA Verified` unless the manifest carries an attested certificate chain verified against the C2PA Trust List.
- **Detail Sheet:** Full-screen zoomable preview (pinch zoom, double-tap toggle 1×/2×, horizontal pager through items), tabular monospace EXIF strip (`24mm · f/1.8 · 1/250s · ISO 400 · 3:2 · NEUT`; appends `· LUT <title> <mix>%` when `frmln.lut`/`frmln.lutMix` are present and `· AEB <±n> EV` for bracketed captures; items omitted when unavailable), C2PA manifest summary drawer (claim generator `FRMLN/<versionName>`, actions `c2pa.created` / `c2pa.adjustedColor`, parameters `frmln.look`, `frmln.ratio`, `frmln.lut`, `frmln.lutMix`, `frmln.aeb`, signer type + key alias tier, certificate expiry, verification state; "Verify again" re-parses local manifest), and **Direct Share** via `FileProvider` preserving untouched file bytes (`RAW+JPG` share offers JPEG, DNG, or both; sharing copies to `cacheDir/share/` only when required and never re-encodes or strips segments).
- **Delete:** trash action in detail sheet and long-press grid selection remove both paired MediaStore rows after a single confirmation dialog; deletion plays `frmln_discard.wav` + heavy haptic and removes cached thumbnails for deleted stems.
- **Rotation & orientation:** thumbnails honor EXIF/DNG orientation (`Orientation` 1/3/6/8); the detail preview applies the same orientation before zoom transforms so pinch pan stays in display coordinates.

---

## 11. Modular Deck Remap & Utility Slots (`DeckLayoutStore.kt`, SRS §10.3)

- **Remap trigger:** long-press any modular deck card for `500ms` without dragging opens the `Remap Card` sheet (`fadeIn + slideInVertically` 140ms) listing the card's native function (if it has one) plus the 7 utility slots below. Choosing an assignment updates the card face immediately with `frmln_module_click` + tick haptic.
- **Uniqueness:** a module/slot may appear at most once across the deck; selecting one already assigned to another card swaps the two cards. A `Reset deck` action restores defaults: all native cards in place, Row 3 utility slots set to `WB` and `GRID`. Layout persists in app-scoped storage; corrupt storage silently resets to defaults with an `AccentAmber` diagnostic chip.
- **Utility slot semantics:**

| Slot | Face readout | Tap action | Active indicator | Muted when |
|---|---|---|---|---|
| `WB` | `AWB <CCT>K` (non-scrubbable) | Opens light-source / white-balance sheet (AWB CCT, neutral point) | While sheet open | Never |
| `GRID` | `GRID` | Toggles 3×3 rule-of-thirds preview grid overlay | `AccentOrange` when grid on | Never |
| `PRESET` | Active preset short label (`NEUT`, `Mono`, `Custom`, …) | Opens Shooting Presets sheet (§12) | `AccentOrange` while a preset is active (not `Custom`) | Never |
| `AP` | `AP AUTO f/2.4` / `AP f/4.0` | Opens aperture-assist sheet (`AUTO` + hardware stops) | `AccentOrange` manual dot on override | Fixed/empty aperture list |
| `HISTO` | `HISTO` | Toggles telemetry histogram | `AccentOrange` when histogram on | Never |
| `PEAK` | `PEAK` | Toggles Focus Peaking overlay (§7.1) | `AccentOrange` when enabled | `AF-S` focus mode |
| `ZEBRA` | `ZEBRA` | Toggles Highlight Zebras overlay (§7.1) | `AccentOrange` when enabled | Never |

- Toggle slots (`GRID`, `HISTO`, `PEAK`, `ZEBRA`) persist their on/off state across restarts; toggling never enqueues a develop job and never alters captured bytes. A muted tap plays only a light tick with no state change.

---

## 12. Shooting Presets (`PresetStore.kt`, SRS §10.3)

Presets are opened from the `PRESET` utility slot or the `Presets` row in Quick Settings. Each preset is a coordinated bundle `(mode, ev, shutter, iso, look, ratio, aperturePolicy, overlayToggles)` applied **atomically in one tap** — the reducer commits all fields in a single transition, clamps shutter/ISO/EV to `CameraCapabilityProbe` bounds while keeping the rest of the bundle, seeds auto-managed values for the target mode, and rebuilds the next request. Built-in presets:

| Preset | Mode | Shutter | ISO | EV | Look | Ratio | Aperture | Intent |
|---|---|---|---|---|---|---|---|---|
| **Slow Shutter — Water** | `S` | `1/4s` | Auto (base) | `0` | `NEUT` | `3:2` | `AUTO` | Silky moving water |
| **Slow Shutter — Light Trails** | `S` | `1s` | `100` | `0` | `CHRM` | `16:9` | `AUTO` | Long light trails |
| **Action Freeze** | `S` | `1/1000s` | Auto | `0` | `NEUT` | `3:2` | `AUTO` | Freeze motion |
| **Street Mono** | `P` | Auto | Auto | `0` | `MONO` | `1:1` | Auto | Square mono street |
| **Neutral Document** | `P` | Auto | Auto | `0` | `NEUT` | `4:3` | Auto | Flat document copy |

- **Apply feedback:** confirms with `frmln_module_click` + tick haptic; sheet closes and the active preset short label replaces the previous one.
- **Custom invalidation:** manually changing any bundled field (`MODE`, `EV`, `SS`, `ISO`, Look, Ratio, or aperture policy) clears the active preset and shows `Custom` (no preset highlighted). Double-tap resets and manual aperture overrides count as manual edits.
- **Persistence:** active preset selection and lookup may persist, but a restart with a custom or hardware-unsupported bundle re-clamps on the next apply and never sends out-of-range values.

---

## 13. User `.cube` LUT Sheet & Intensity (`LookSheet.kt`, `CubeLutStore.kt`, SRS §10.5)

**Built-in rendering (SRS §9.7)**

| Pill | Sheet title | Expected preview |
|---|---|---|
| NEUT | Neutral Honest | Natural skin and foliage, restrained color and a smooth transition to white. |
| CHRM | Cool Filmic / Urban Negative | Cooler shadows and midtones, muted olive-teal greens, protected warm skin and airy highlights. |
| MONO | Silver Monochrome | Warm-weighted monochrome with darker toe and strong tonal separation. |

Keep the selected base visible when a user grade is active. The intensity vernier controls only the imported table. At 0% the base remains intact. An imported table can tint MONO. Preview uses the same recipe on the available live feed. Show `Look preview unavailable` for look bypass and retain framing and shutter access. RAW-Only saves no rendered companion. Peaking and zebras sample the final preview before any overlay and never enter the histogram or saved files.


- **Import:** `Import .cube` button in the Look sheet and Quick Settings `User LUTs` row launches the system `ACTION_OPEN_DOCUMENT` picker (MIME `*/*`, no broad storage permission). Parsing runs on `Dispatchers.IO` with a `16 MiB` cap; on success show sanitized title, lattice size (`17³`, `33³`, or `65³`), and `Use`; on failure show an inline `ErrorRed` message naming the failed validation rule and leave the active LUT/intensity unchanged. Accepted files are stored atomically under app-scoped `filesDir/luts/`; max 8 stored LUTs; SAF URIs are never persisted.
- **Look list:** radio selection grouping built-in looks (`NEUT`, `CHRM`, `MONO`) and imported User LUTs (max 8 rows; delete affordance per imported LUT). Selecting a User LUT activates it as the final grade stage; selecting a built-in look bypasses the User LUT stage. Deleting the active LUT falls back to the base look (or no User LUT) with a confirmation dialog and `frmln_discard` + heavy haptic; deleting a non-active LUT just removes its row.
- **Look Intensity:** vernier `0%–100%` in `1%` steps, default `100%`, value rendered in tabular mono (`100%`); maps to `μ = value/100` in `grade.wgsl` / preview (`0%` is an exact no-op; `100%` applies the LUT fully). Selection and intensity persist across restarts.
- **Indicators & provenance:** the seam pill Look pill shows `<base> + LUT` when a User LUT is active with `μ > 0`; the film roll shows a `LUT` tag when the JPEG manifest carries `frmln.lut` with `frmln.lutMix > 0`. Preview and developed JPEG use the same lattice, domain, tetrahedral branch, and mix; `.dng` is never modified. If the active LUT is missing or corrupt at load, the User LUT stage is disabled for the session with an `AccentAmber` diagnostic (base look remains, captures still succeed).

---

## 14. Quick Settings Drawer, AEB & Intervalometer (`QuickSettingsDrawer.kt`, SRS §10.1/§10.7)

- **Drawer rows (top to bottom):** `Capture Format` (`RAW+JPG` / `RAW-ONLY` switch, persisted, always enabled even when GPU unavailable, applies to subsequent captures only); `User LUTs` (opens §13; active LUT name + intensity readout); `AEB 3-Frame Bracket` toggle; `Intervalometer` config row (`Interval` seconds, `Shots`, `Start`/`Stop`); `Attach coarse location` toggle (lazily requests `ACCESS_COARSE_LOCATION`); `About / Diagnostics`.
- **AEB:** arming shows `AEB` in the shutter-row status and persists until disarmed. One shutter press runs a single-flight 3-frame RAW burst at `-1 / 0 / +1 EV` through the current still pipeline (three `.dng` + `.jpg` sets in `RAW+JPG`, three `.dng` in `RAW-ONLY`). During the burst a `CANCEL` chip appears above the deck; cancelling, turning AEB off mid-burst, or an error stops remaining frames and keeps completed ones (`_AEB-1`, `_AEB0`, `_AEB+1` suffixes; roll shows `AEB` pill). C2PA JPEG manifests add `frmln.aeb`.
- **Intervalometer:** `Interval` integer `1–3600 s` (default `5`), `Shots` integer `1–999` (default `10`); `Start` arms and runs, `Stop` cancels. While running show status chip `INT 5s · 03/10` plus a countdown ring around the shutter button and keep the screen awake (`FLAG_KEEP_SCREEN_ON`). Each shot runs the full current still pipeline; a busy pipeline shifts the remaining schedule rather than overlapping or dropping shots. `Stop`, app background/`onPause`, screen-off, or camera disconnect cancels immediately, retains completed captures, clears armed state, and shows a notice; no background foreground service runs.
- **Mutual exclusion:** arming `AEB` disarms `Intervalometer` and vice versa (light tick + no error); both share the single-flight capture lock.

## Instrument grid contract

This section governs every camera, gallery, editor, frame, settings and future utility surface. It takes precedence over older visual examples. The camera EV cell is the interaction standard. Build from the shared Compose controls in `modules/core-imaging/src/main/java/com/frmln/camera/ui/theme/`. Extend that module when a new control is needed.

| Element | Required behavior |
| --- | --- |
| Plane | Fill the available width. Every adjacent pair of rectangular cells shares a single 1 dp GridLine. No exterior rounding, gaps between cells, shadows, blurred backgrounds or control gradients. Use `instrumentCell` or the camera hairline primitives. Keep photography, exported artwork, circular shutter rings and optical guides independent from control chrome. |
| Action | Use `DeckKey` or an existing camera control. Reserve at least 48 dp for interaction. A selected cell combines an accent label, active surface and indicator. Never use color alone to indicate state. |
| Readout | Use Inter micro-labels, tabular numerals and the shared telemetry face for metadata. Align label, tick ruler and value across a row. Put spacing inside cells. |
| Accent | Pass the selected camera accent to the gallery and into the companion intent. The editor validates the palette, persists the last choice, and cycles it when the title is pressed. The exported logo keeps its own ink. |
| Continuous adjustment | Use `VernierCell` and the camera's `VernierScale`. A 12 dp horizontal drag crosses one detent. Move the ticks under a fixed needle, vibrate on a changed step and stop at the bounds. Double-tap resets only this value. Expose range and set-progress semantics. A gesture adds at most one undo entry. Vertical motion scrolls the control area. |
| Space and motion | Keep the photograph in view. Drag its lower seam vertically to change the editor deck height. Snap with the shared spring. Long-press a tool, drag over another grid cell and release to swap. Persist a permutation, reject corrupt orders, and leave the layout untouched on cancellation. |
| Navigation | Keep roll and settings on opposite sides of the viewfinder. Swipe left on the roll grid to return. Preserve pager gestures in detail. Replace the action row in place for save choices. Back unwinds that choice before leaving the editor. |

### Spreadsheet rules (mandatory, enforced by tests)

1. **One table.** Every control on every screen is a cell of one spreadsheet-like grid. Nothing floats between rows, and no cell spans a partial column.
2. **Four columns.** Every control row has exactly four equal cells (`DECK_COLUMNS`). Use `GridRow`, which throws when a row has any other count. Cell widths differ by at most 1 px so seams line up in every row.
3. **One height.** Every control row is `CellHeight` (60 dp). Rows never shrink or grow with their content. Text that does not fit is shortened, never wrapped into a taller cell.
4. **Fixed slots.** A command (Reset, Undo, Save, Cancel) keeps one slot per row family. A disabled command stays in its slot and is dimmed, it never disappears or moves. Fill spare slots with disabled cells, not gaps.
5. **No hand-sized controls.** Do not use `weight`, `width`, `size` or `height` on a cell inside `GridRow`. Do not use `Row` for controls. Use `GridRow`.
6. **Space is allocated, not left over.** Control rows take their fixed height first. The photograph takes all remaining height. No screen may leave an unused band below the grid. Tall panels scroll within a capped area, never below an empty area.
7. **Same primitives everywhere.** Gallery detail, frame studio and editor use `DeckKey`, `VernierCell`, `GridRow` and `instrumentCell`. Text entry is a grid cell. Dialogs are full-bleed grid screens, never floating cards.
8. **Same rows for the same job.** Save choices are always `Cancel | format | Override | Save copy`. Gallery detail is always `Back | n / total | view mode | signature` above `Edit | Frame | Share | Delete`.

### UI change acceptance

Every UI change must pass `GridRowTest` (four equal contiguous cells at every width, fixed `CellHeight`) and the `verifyInstrumentDeck` source rules (no stock text fields, buttons, switches or `Row`-based controls beside the grid). Add a case for each new row type. Compare screenshots of the camera, roll detail, frame studio and editor: seams must align and no row may have a different cell count or height.


Run `./gradlew verifyInstrumentDeck ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug`. The deck check rejects stock sliders, rounded controls and decorative effects in UI source. Verify seams, readable values, different accents, tap, drag, cancel, reset, orientation, font scaling and Back on a running target. Record the views and any untested cases in the verification log. Source checks alone cannot establish visual or gesture behavior.

## Film roll and editor deck

Use the shared instrument grid below. The roll adapts its column count to available width. Keep format and look in a separate footer beneath each photograph. Detail has four equal actions for Edit, Frame, Share and Delete. Queued thumbnails support promotion and failed jobs support retry.

The editor keeps the photograph above two rows of four tools. Source, Light, Color and Detail occupy the first row. Crop, Look, Upscale and Frame occupy the second. Orange indicates selection, with tabular values in the control modules. Within each tab, adjustment sliders sit in the row above the option keys. Hold to compare, pinch or drag to inspect the full-resolution render, and use 1:1 for exact source-pixel mapping (the overlay reports the rendered dimensions so upscale output is verifiable). Interactive previews are capped at 16 MP to stay below the hardware Canvas draw limit; upscaled interactive inspection uses the 1920 px preview source and labels itself `UPSCALE`/`PREVIEW`, while Save/Export always renders full resolution and reports the exported `W×H`, where the overlay reports the rendered dimensions so upscale output is verifiable. Save offers a new copy and conditionally offers Override for eligible exports.

Spec Light, Spec Dark, Film Sheet and Minimal Overlay all use the Mono Pro typography style; legacy Dot Tech recipes migrate to Mono Pro. Optional location uses embedded coordinates. Hide unavailable fields. The camera maps focus taps through the viewfinder crop, then resumes continuous autofocus after three seconds unless capture or manual focus takes priority.
