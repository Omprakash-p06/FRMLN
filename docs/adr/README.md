# Architecture Decision Records

This folder records FRMLN engineering decisions that shape image quality, capture
latency, editor behaviour, UI contracts, and release practice. Read the relevant
record before changing the affected area; add a new numbered record when a decision
changes existing records.

| ADR | Decision | Status |
| --- | --- | --- |
| [0001](0001-quality-first-policy.md) | Quality-first priority and JPEG 98 deliverables | Accepted |
| [0002](0002-deferred-raw-develop-queue.md) | Deferred RAW develop queue and honest save status | Accepted |
| [0003](0003-editor-zoom-and-control-order.md) | Editor pinch zoom, 1:1 full-resolution check, sliders above options | Accepted |
| [0004](0004-mono-pro-only-watermark.md) | Remove the dotted watermark style | Accepted |
| [0005](0005-cpu-fallback-responsiveness.md) | Full-resolution CPU fallback without UI stalls | Accepted |
| [0006](0006-versioning-and-release.md) | Per-change version bump and release verification | Accepted |

## Record format

Each record states context, decision, consequences, and verification evidence.
Records are immutable once accepted; supersede them with a new record.
