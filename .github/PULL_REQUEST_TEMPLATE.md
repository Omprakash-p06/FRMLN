## What & Why
<!-- Link the issue/milestone/SRS section and explain the problem being solved. -->

- Milestone / Spec Reference:
- Summary:

## How / Architecture Notes
<!-- Highlight non-obvious decisions, threading/WebGPU memory trade-offs, Camera2 quirks, or C2PA details. -->

-

## Automated Verification Results (Required)
<!-- Paste exact commands and pass/fail summaries before requesting review. -->

| Gate | Command | Result |
|---|---|---|
| Formatting (`ktlint`) | `./gradlew ktlintCheck --no-daemon` | PASS / FAIL |
| Static Analysis (`detekt`) | `./gradlew detekt --no-daemon` | PASS / FAIL |
| Android Lint | `./gradlew lintDebug --no-daemon` | PASS / FAIL |
| Unit / Property / State Tests | `./gradlew testDebugUnitTest --no-daemon` | PASS / FAIL (N/N) |
| Debug Build | `./gradlew assembleDebug --no-daemon` | PASS / FAIL |
| Shader / Visual / Hardware Tests | *(N/A or exact command)* | PASS / N/A |

## Clean Working & UI Screenshots (Required)
<!-- Attach screenshots or recordings proving clean working behavior and UI rendering (Compose HUD, Paparazzi/Roborazzi snapshots, DNG/JPEG renders, or device screenshots). For strictly non-visual backend/docs PRs, state "N/A — no UI or rendering changes" and include clean CI/test output evidence. -->

-

## Risk & Rollback
<!-- Note device-specific edge cases, migration steps, fallback behavior, or rollback plan. -->

-

## PR Checklist
- [ ] PR title follows Conventional Commits (`<type>(<optional-scope>): <imperative subject>`, <= 72 chars, no trailing period)
- [ ] Commits were created via cyclic `change -> test -> commit -> repeat` workflow and are atomic
- [ ] PR is focused and reasonably sized (target < 400 changed lines, single responsibility)
- [ ] Self-review completed (no dead code, stray logs, secrets, or generated artifacts)
- [ ] `docs/VERIFICATION_LOG.md` updated if new test coverage, hardware findings, or pipeline validations were added
- [ ] Debug build succeeds with zero release signing credentials
