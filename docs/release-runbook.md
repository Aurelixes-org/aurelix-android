# Release Runbook — Aurelix for Android

## 1. Version SSOT

`version.json` at the repository root is the single source of truth:
- `version`: strict SemVer (`X.Y.Z`), mapped to Android `versionName`.
- `build`: monotonically increasing integer, mapped to Android `versionCode`.

## 2. Branch & Trigger Policy

- `main` is the single source of truth for development.
- `release` is updated **only** by fast-forward promotion: `git push origin main:release`.
- `.github/workflows/release.yml` (to be added when CI is wired) triggers on pushes to `release` when `version.json`'s `version` changes.

## 3. Expected Release Artifacts & R2 Layout

Cloudflare R2 public base: `https://releases.aurelixes.com/android/`

```text
android/
├── latest.json
└── v<version>/
    ├── Aurelix-<version>-arm64-v8a.apk
    └── Aurelix-<version>-universal.apk
```

`latest.json` schema (consumed by the in-app updater):
```json
{
  "version": "0.1.0",
  "build": 1,
  "publishedAt": "2026-12-23T00:00:00Z",
  "notes": "",
  "artifacts": {
    "arm64-v8a": {
      "url": "https://releases.aurelixes.com/android/v0.1.0/Aurelix-0.1.0-arm64-v8a.apk",
      "sha256": "<hex>",
      "size": 0
    },
    "universal": {
      "url": "https://releases.aurelixes.com/android/v0.1.0/Aurelix-0.1.0-universal.apk",
      "sha256": "<hex>",
      "size": 0
    }
  }
}
```

## 4. Required GitHub Repository Secrets (for CI)

- `ANDROID_KEYSTORE_BASE64`: Base64-encoded release `.jks`/`.keystore` file (**never rotate after first public release**).
- `ANDROID_KEYSTORE_PASSWORD`: Keystore password.
- `ANDROID_KEY_ALIAS`: Signing key alias.
- `ANDROID_KEY_PASSWORD`: Signing key password.
- `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`: Cloudflare R2 publishing credentials.

## 5. Rollback

To roll back a bad release immediately without waiting for a rebuild:
1. Point `android/latest.json` on R2 back to the previous known-good `v<prev>` metadata and SHA-256.
2. Delete or mark the faulty GitHub Release as pre-release/draft.
3. Ship a forward fix on `main` with an incremented `version` and `build`, then promote via `git push origin main:release`.
