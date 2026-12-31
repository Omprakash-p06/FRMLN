# ADR 0006 — Per-change version bumps and release verification

- Status: Accepted
- Date: 2026-12-31
- Scope: `app/build.gradle.kts`, `modules/editor/build.gradle.kts`, release process

## Context

The camera (`com.frmln.camera`) and standalone editor (`com.frmln.editor`) ship from
the same repository and APK set. During rc hardening, every fix and feature
addition must be traceable to a version, and the final `1.0.0` release must be built,
verified, and installed before tagging.

## Decision

1. Every user-visible fix or feature commit bumps both modules' `versionCode` by one
   and advances `versionName` together (`1.0.0-rc.N` during hardening, then
   `1.0.0` for the final release). Docs-only commits do not need a version bump.
2. Use Conventional Commits, one logical change per commit, cyclic
   `change -> test -> commit`, and include the required Freebuff attribution footer.
3. Before any release build or tag:
   - run `./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon`;
   - build signed release APK(s) (and AAB when needed) with `keystore.properties` or
     `FRMLN_KEYSTORE_*` variables;
   - run `scripts/verify-release.sh` with `ANDROID_HOME` set and record the result;
   - install on the test device via adb, exercise camera capture, raw-only, editor
     zoom/1:1/upscale, frame studio watermark, and record logs/screenshots in
     `docs/VERIFICATION_LOG.md`.
4. Final version is `versionCode` bumped once more with `versionName = "1.0.0"`,
   README badge updated, temporary `.tmp/` artifacts removed from the tree, and a
   tag `v1.0.0` created only after verification passes.
5. `main` remains PR-only; release commits stay on the feature branch until a PR is
   opened and approved.

## Consequences

- Version numbers map clearly to commits and release artifacts.
- Release signing failures (for example missing `ANDROID_HOME`) must be reported as
  blockers rather than skipped silently.
- No secrets, keystores, or temporary screenshots are committed.

## Verification

- Gate command output, release verification script output, installed version names,
  device logs, and screenshot paths are recorded in `docs/VERIFICATION_LOG.md`.
