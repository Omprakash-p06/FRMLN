# Contributing to FRMLN

Every change to **FRMLN (`com.frmln.camera`)** follows strict engineering, testing, and Pull Request governance documented in [`docs/TESTING_AND_PR_STANDARDS.md`](docs/TESTING_AND_PR_STANDARDS.md).

---

## Global Rules (Non-Negotiable)

1. **Pull Requests Only:** Every change reaching `main` MUST go through a Pull Request with green CI checks, explicit test results, and screenshots/visual evidence of clean working behavior and UI. Direct pushes to `main` are prohibited.
2. **Cyclic Atomic Workflow:** Work in tight verified loops on a feature branch:
   ```text
   change -> test -> commit -> next change -> repeat
   ```
3. **Conventional Commits:** Use `<type>(<optional-scope>): <imperative subject>` (`<= 72` chars, lowercase, no trailing period). Keep each commit atomic, compiling, and green on its own.
4. **PR Size & Clarity:** Target `< 200–400` changed lines per PR, one responsibility per PR, and complete every section of `.github/PULL_REQUEST_TEMPLATE.md`.
5. **Verification Log:** Update [`docs/VERIFICATION_LOG.md`](docs/VERIFICATION_LOG.md) whenever new test suites, hardware validations, or pipeline findings are completed.
6. **Zero Secrets:** Never commit keystores (`*.jks`), `keystore.properties`, `local.properties`, or tokens. Debug builds must always compile without release credentials.

---

## Local Setup

1. Enable the tracked Git hooks once after cloning:
   ```bash
   git config core.hooksPath scripts/git-hooks
   ```
2. Run the full local verification suite before every commit / PR update:
   ```bash
   ./gradlew ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug --no-daemon
   ```
3. Open a PR against `main` using the PR template, attach automated test results and UI/rendering screenshots, and self-review your diff before requesting review.
