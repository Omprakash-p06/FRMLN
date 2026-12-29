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
- **Vertical Wordmark Lockup (`assets/logo/frmln-poster.svg`):** Emblem centered directly above squared, wide-set uppercase `FRMLN` (`IBM Plex Mono` Medium, `+0.18em` tracking), with the orange capture dot aligned vertically over the center of the `M`. Used on README, splash screen, and About sheet.

---

## 2. Design Tokens (`ui/theme/FrmlnTokens.kt`)

### 2.1 Color System
| Token | Hex | Role |
|---|---|---|
| `Chassis` | `#0D0E11` | Root background, `5dp` recessed gutters between cards |
| `ModuleSurface` | `#181A1F` | Resting machined card surface (`8dp` corner radius) |
| `ModuleSurfaceActive` | `#22252C` | Pressed or actively scrubbed module card |
| `ModuleBevel` | `#262930` | `1dp` top/perimeter hairline highlight simulating anodized chamfer |
| `TextPrimary` | `#F2F2F0` | Active numeric values, primary icons, frameline brackets |
| `TextSecondary` | `#8E95A2` | Uppercase micro-labels (`LENS`, `MODE`, `EV`, `SS`, `ISO`, `MF`, `AP`) |
| `TextMuted` | `#4E5460` | Auto-managed or hardware-unavailable values |
| `AccentOrange` | `#FF5A1F` | Primary active accent: vernier center needle, manual lock dot, active focus reticle, logo dot |
| `AccentAmber` | `#FF9500` | Clipping warning, exposure bound hit, local C2PA badge (`StrongBox Local` / `KeyStore Local`) |
| `AccentSignal` | `#34C759` | `C2PA Verified` Trust List badge, AF-locked reticle |
| `ShutterRing` | `#E8E8E4` | Outer milled bezel of the concentric shutter control |
| `ShutterCore` | `#1D1F25` | Recessed inner shutter disc |
| `MatteOverlay` | `#A60D0E11` | ~65% alpha mask dimming sensor area outside active frameline crop |
| `ErrorRed` | `#E53935` | Driver error / RAW unsupported / thermal warning |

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

- Horizontal screen padding: `8dp`; module card radius: `8dp`; recessed gutter: `5dp`; minimum touch target: `48dp x 48dp`.

---

## 4. Camera Mode State Machine & Tile Behavior

| Mode | `EV` Tile | `SS` (Shutter) Tile | `ISO` Tile | `FOCUS` Tile |
|---|---|---|---|---|
| **`P` (Auto)** | **Active** (`TextPrimary`, scrubbable `±3.0 EV` in 1/3 stops) | Auto-metered (`TextMuted`, live readout; scrubbing auto-switches to `S`) | Auto-metered (`TextMuted`, live readout; scrubbing auto-switches to `M`) | `AF-S` (tap-to-focus) or scrub to lock `MF` |
| **`S` (Shutter Priority)** | **Active** (`TextPrimary`, scrubbable) | **Locked Manual** (`TextPrimary` + `AccentOrange` dot, scrubbable) | Auto-metered (`TextMuted`, live readout; scrubbing auto-switches to `M`) | `AF-S` or `MF` |
| **`M` (Full Manual)** | Live meter deviation readout (`TextSecondary`, non-scrubbable) | **Locked Manual** (`TextPrimary` + `AccentOrange` dot) | **Locked Manual** (`TextPrimary` + `AccentOrange` dot) | `AF-S` or `MF` |

- **Double-Tap Reset:** Double-tapping `EV` resets to `0.0`; double-tapping `SS`, `ISO`, or `FOCUS` releases that parameter back to Auto.
- **Variable Aperture:** On devices reporting $> 1$ value in `LENS_INFO_AVAILABLE_APERTURES`, a compact `AP` chip (`f/1.5`, `f/2.4`) appears inside the `LENS` tile; tapping cycles physical stops.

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

- **Stepping:** Tap the `Ratio` pill to step forward; swipe left/right on the `Ratio` pill (or pinch/spread on the frameline boundary) to step up/down cleanly through steps 1–6.
- **Even-Pixel Alignment:** Crop origin $(x_0, y_0)$ and dimensions $(W_c, H_c)$ are rounded to even integers to stay aligned with 2x2 Bayer and 4:2:0 JPEG MCU blocks.

---

## 6. Vernier Scrubbing Gesture Physics (`VernierScrubTile.kt`)

- **Detent Spacing:** `18dp` of horizontal drag equals 1 discrete step (1/3 EV for `EV`/`SS`/`ISO`, or 1/24th of calibrated diopter range for `MF`).
- **Visual Vernier Scale:** While `isDragging == true`, a hairline tick ruler illuminates along the top `10dp` of the active tile with major ticks every full stop (3 detents), minor ticks every 1/3 stop, and a fixed `AccentOrange` center needle.
- **Boundary Clamping:** Reaching hardware min/max clamps cleanly and triggers a slightly heavier boundary haptic without wrapping around.

---

## 7. Original Mechanical Audio & Haptic Spec (`res/raw/` + `SoundPool`)

All audio assets are **originally synthesized** 48 kHz, 16-bit mono PCM `.wav` impulses with zero reverb tail and peak normalized to `-3 dBFS`:

| Event | Asset | Acoustic Synthesis Envelope | Haptic Primitive |
|---|---|---|---|
| **Shutter Release** | `frmln_shutter.wav` | 22ms damped dual-transient metallic leaf-shutter click (2.8 kHz + 900 Hz body thump) | `PRIMITIVE_CLICK` / `EFFECT_CLICK` |
| **Module / Mode Switch** | `frmln_module_click.wav` | 10ms crisp machined detent impulse (3.4 kHz bandpass transient) | `EFFECT_TICK` |
| **Vernier 1/3 EV Tick** | `frmln_dial_tick.wav` | 6ms ultra-dry micro-ratchet click (4.2 kHz, -9 dBFS) | `PRIMITIVE_LOW_TICK` |
| **Ratio Step 1–6** | `frmln_ratio_4_3.wav` .. `2_1.wav` | Six subtle pitch-stepped mechanical mask-slide clicks (fundamental descending cleanly from 1.6 kHz at `4:3` down to 850 Hz at `2:1`) so the user hears the exact ratio step | `PRIMITIVE_TICK` |
| **Discard / Delete** | `frmln_discard.wav` | 18ms low damped mechanical latch release (420 Hz) | `EFFECT_HEAVY_CLICK` |

---

## 8. Film-Roll Gallery & Provenance Inspector (`ui/gallery/`)

- **Grid:** 3-column dark obsidian grid backed by `MediaStore` (`Pictures/FRMLN`) with SHA-256-keyed persistent thumbnail cache (`thumbv3_`).
- **Badges:** Each tile shows `RAW+JPG` or `DNG` pill and a corner C2PA status dot (`AccentSignal` = `C2PA Verified`, `AccentAmber` = `StrongBox Local` / `KeyStore Local`, `TextMuted` = `Unsigned`).
- **Detail Sheet:** Full-screen zoomable preview, tabular monospace EXIF strip (`24mm · f/1.8 · 1/250s · ISO 400 · 3:2 · NEUT`), C2PA manifest summary drawer, and **Direct Share** via `FileProvider` preserving untouched file bytes.