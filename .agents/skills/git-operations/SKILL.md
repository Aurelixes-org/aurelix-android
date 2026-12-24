---
name: git-operations
description: >-
  Git and GitHub operation rules for aurelix-android, including the Release Branch Policy, promoting
  main to release via `git push origin main:release`, commit/push guardrails, secret hygiene, and
  inspecting GitHub Actions runs or GitHub Releases. Use for any git commit, push, branch
  promotion, PR, or GitHub CLI (`gh`) operation.
---

# Git & GitHub Operations

## Gate Before Mutating

Follow `AGENTS.md` Rule 0 before creating commits, pushing branches, or mutating remote refs:
1. Run `git status -sb` (and `git diff` / `git log` as needed) to verify the exact changes.
2. Confirm explicit user authorization before committing or pushing.

## Release Branch Policy

- The `main` branch is the single source of truth for all releases.
- Never commit code directly to the `release` branch.
- All code changes must be integrated into `main` before release.
- The `release` branch must only be updated by promoting commits from `main`.
- Always use `git push origin main main:release` to promote code for release.
- Never force-push to `release` without explicit authorization.
- If the promotion fails due to branch divergence, stop and report the issue. Do not automatically merge, rebase, or overwrite the `release` branch.

## Standard Git Commands

### Inspect Unreleased Commits

```bash
git status -sb
git fetch origin main release
git log --oneline origin/release..main
```

### Commit & Push on `main`

```bash
git add <files>
git commit -m "<conventional commit message>"
git push origin main
```

### Promote `main` to `release`

```bash
git push origin main:release
```

Do not checkout `release`, commit on `release`, or run `git merge` / `git rebase` onto `release`. If `git push origin main:release` is rejected (e.g., non-fast-forward / branch divergence), stop immediately and report the divergence to the user.

## GitHub Actions & Releases

- `.github/workflows/release.yml` triggers automatically on push to `release` **only when `version.json`'s `version` field changes**.
- Inspect release workflow runs via GitHub CLI:
  ```bash
  gh run list --branch release --limit 3
  ```
- Manual fallback: GitHub Actions → **Release Android (APK)** → **Run workflow** (`workflow_dispatch`).
- GitHub Release `v<version>` is created by CI pointing to the promoted `release` commit.
- Repository Secrets & Variables are configured under **GitHub Repo → Settings → Secrets and variables → Actions → Repository secrets** (see [docs/release-runbook.md](../../../docs/release-runbook.md) for the full list).

## Security & Secret Hygiene

- **Never** commit `.env`, `local.properties`, Android `.jks`/`.keystore` files, keystore passwords, `google-services.json`, or Cloudflare R2 credentials into Git.
- **Never** commit large compiled `.aar` binaries (`libbox.aar`) or built `.apk`/`.aab` files into Git history; fetch/build them via scripts.
- **Never** force-push to `main` or `release` without explicit authorization.
