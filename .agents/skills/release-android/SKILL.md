---
name: release-android
description: >-
  Standard operating procedure for releasing, verifying, or rolling back Aurelix for Android.
  Use when the user asks to release a new version ("发布新版本"), bump version.json, push the
  release branch, inspect GitHub Actions Android APK release builds, verify Cloudflare R2
  latest.json / APK artifacts, or roll back a release.
---

# Release Aurelix for Android

## Gate Before Mutating

Follow `AGENTS.md` Rule 0 and the `git-operations` skill (`.agents/skills/git-operations/SKILL.md`) before modifying `version.json` or pushing branches:
1. Read `version.json` and run `git status -sb`, `git fetch origin main release`, and `git log --oneline origin/release..main` to list unreleased commits.
2. Propose the target SemVer `version` (`X.Y.Z`) and incremented integer `build` (mapped to Android `versionCode`), then wait for explicit user approval.

## Standard Release SOP

### 1. Pre-release Verification on `main`

```bash
./gradlew testDebugUnitTest
./scripts/sync-contracts.sh --check
```

- When `scripts/publish-release-r2.mjs` is present, also run `node scripts/publish-release-r2.mjs --self-test`.
- **Contract check note**: `sync-contracts.sh --check` compares against the local sibling repo `/Users/danielssun/Projects/aurelix`. If drift is reported **only** in `contracts/manifest.json` and `contracts/README.md` (i.e. `schemas.json` and `client-schemas.json` are unchanged), it only means the sibling repo's `HEAD` moved and does **not** block an Android release.

### 2. Bump `version.json` & Push `main`

Update `version.json` (`version` = strict SemVer `X.Y.Z`, `build` = previous `build + 1`):

```bash
git add version.json
git commit -m "chore: bump version to <version> (build <build>)"
git push origin main
```

### 3. Promote `main` to `release` & Trigger CI

Follow the **Release Branch Policy** in `.agents/skills/git-operations/SKILL.md`. `.github/workflows/release.yml` runs automatically on push to `release` **only when `version.json.version` changes** (CI reads `version.json` for `versionName` and `versionCode`):

```bash
git push origin main:release
```

- Never commit directly to `release`, and never force-push to `release` without explicit authorization.
- If promotion fails due to branch divergence, stop and report the issue without automatically merging, rebasing, or overwriting `release`.

### 4. Verify Pipeline & Live Feed

```bash
gh run list --branch release --limit 3
```

After the workflow finishes:
- Confirm `curl -fsSL https://releases.aurelixes.com/android/latest.json` serves the new `version`, `build`, `arm64-v8a` / `universal` APK URLs, and `sha256` checksums.
- R2 retains the latest 10 SemVer versions (`android/v<version>/`), and GitHub Release `v<version>` is published in parallel.

## Secrets, Architecture & Rollback

For GitHub Repository Secrets (Release Keystore, passwords, Cloudflare R2 credentials), R2 object layout, and rollback steps, read [docs/release-runbook.md](../../../docs/release-runbook.md).
