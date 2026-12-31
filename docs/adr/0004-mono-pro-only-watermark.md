# ADR 0004 — Remove the dotted watermark style

- Status: Accepted
- Date: 2026-12-31
- Scope: `BrandingRenderer`, `Studio`, `EditRecipe`, frame studio UI

## Context

Frame Studio offered two watermark typography styles: `MONO_PRO` and the dot-matrix
`DOT_TECH` renderer. The dotted watermark is not wanted on exports, and keeping a
second renderer adds UI and rendering paths to maintain.

## Decision

1. Remove `WatermarkFontStyle.DOT_TECH` and the dot-matrix rasterizer (`masks`,
   `dots()`, `tech` branches) from `BrandingRenderer`.
2. Keep only `MONO_PRO` as the watermark typography. The frame studio style row
   becomes `Mono pro`, `Accent dot`, `Signature`, `EmptyCell`.
3. Preserve backward compatibility for saved recipes: `EditRecipe.parse` reads
   unknown or legacy `"type"` values such as `"DOT_TECH"` as `MONO_PRO` instead of
   throwing.
4. Update `docs/UI_SPEC.md` so brand surfaces only describe Mono Pro.

## Consequences

- Existing recipes load without failure and render the Mono Pro watermark.
- New recipes always serialize `MONO_PRO`.
- Any future watermark style needs its own ADR and UI-spec change.

## Verification

- `RecipeTest.legacyDotTechWatermarkParsesAsMonoPro` checks legacy recipe parsing.
- On-device Frame Studio inspection confirms no Dot tech cell is shown.
