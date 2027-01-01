# AGENTS.md — Aurelix for Android

Engineering rules, architectural boundaries, and verification gates for `aurelix-android`.

## 0. Mandatory Execution Gate (No Unapproved Code Changes)

- **Never create, edit, or delete files or start implementing code without explicit user authorization.**
- When the user asks a question, reports a symptom/screenshot, discusses design/UI/architecture, or explores an option:
  1. Investigate read-only as needed, explain the root cause / options clearly, and propose a concrete plan.
  2. **Stop and wait** for the user's explicit go-ahead (e.g., "改", "确认", "实现", "开始") before modifying any file or writing code.

## 1. Project Identity & Hard Constraints

- **Product**: **Aurelix for Android** — lightweight native Android proxy client powered by the **sing-box (`libbox.aar`)** kernel running inside Android's native `VpnService`.
- **Application ID**: `link.aurelixes.android`
- **Distribution**: Primary distribution via **official signed APK** (`arm64-v8a` + `universal` fallback) hosted on Cloudflare R2 (`releases.aurelixes.com/android/`) with built-in SHA-256 verified auto-update (`latest.json`) and parallel GitHub Releases. Optional future `play` flavor for Google Play.
- **Platform & Stack**: **Android 8.0+ (`minSdk 26`, targetSdk latest stable)**, pure native **Kotlin + Jetpack Compose + Kotlin Coroutines / Flow**. No Flutter, React Native, Electron, or WebView shells.
- **v1 Scope Boundaries (Lightweight Mobile MVP — Do NOT bloat in v1)**:
  - Focus on core mobile flows: **Sign in → Fetch/refresh subscription config → Select node / routing mode → Connect via VpnService** + basic account/settings & in-app APK update.
  - No real-time Connections inspector, no live Logs streaming screen, no 1Hz traffic chart, no JS/YAML override engine, no rule editor, no multi-kernel switcher.

## 2. Core Technical Rules

1. **Kernel & VPN Engine (`libbox` + `VpnService`)**:
   - Run `sing-box` in-process via `libbox.aar` inside a dedicated foreground `VpnService` process (`:bg`) with a persistent notification.
   - Pass the TUN file descriptor (`VpnService.Builder.establish()?.detachFd()`) directly to `libbox` via `PlatformInterface.openTun`; always wire `ConnectivityManager.NetworkCallback` (Wi-Fi ↔ cellular handoff) and `VpnService.protect(fd)` (loop prevention).
   - Keep `libbox` configuration lightweight (prefer binary `.srs` rule-sets over heavy geo databases) and ensure clean `BoxService.close()` teardown on disconnect/revoke so the user is never left without connectivity.
2. **State Management & Lifecycle**:
   - Use unidirectional state (`StateFlow` / `ViewModel`) with lifecycle-aware collection (`collectAsStateWithLifecycle`).
   - Keep VPN service state synchronized cleanly across UI and `:bg` service (via `CommandClient` or bound IPC) without polling loops.
3. **Auth & Security**:
   - Store credentials/tokens encrypted via **Android Keystore** (`EncryptedSharedPreferences` / Tink AES-256-GCM; never plain `SharedPreferences`).
   - OAuth uses **Custom Tabs** (`aurelix://auth/callback`) with **PKCE (S256)** + random `state` + single-use `code`.
   - Stable device identifier (`HWID`): `SHA-256(persistedDeviceUUID + ":" + appSalt)` persisted in encrypted storage (plus `Settings.Secure.ANDROID_ID` fallback where appropriate) — used as a device-slot identifier, never as a standalone auth secret.
4. **Centralized i18n**:
   - **Never** hardcode user-facing Chinese/English copy or error messages in business logic or Composables.
   - Emit typed sealed errors/notices (`AppNotice`, `AurelixServiceError`, `VpnEngineError`) and resolve all copy via Android string resources (`values/strings.xml` + `values-zh-rCN/strings.xml`) or a centralized i18n catalog supporting in-app language switching (`zh-Hans` / `en`).
5. **In-App APK Update Safety**:
   - Always verify downloaded APK **SHA-256** against `latest.json` before invoking `FileProvider` + system package installer (`REQUEST_INSTALL_PACKAGES`).
   - Keep signing Keystore (`*.jks` / `*.keystore`) strictly out of Git; never rotate signing keys across releases.
6. **Configuration SSOT, Shared Primitives & File Organization**:
   - **Endpoints & External URLs**: All external domains/URLs (API base URL, Portal/register/pricing URLs, update manifest URL, OAuth deep link / redirect URI, VPN direct-domain bypass suffixes, and release script defaults) must be centralized in root `endpoints.json` (exposed via generated `AurelixEndpoints` in `:core:shared` / manifest placeholders) — **never** scatter hardcoded domains or URLs across Kotlin code, manifests, or scripts.
   - **Discoverable File Organization**: Grouping tightly related small models in one file is fine (e.g., `ProxyModels.kt`), but **never** place unrelated domain types (such as app preference enums `AppLanguage`, `AppThemeMode`) into an unrelated aggregate file. Give distinct public types domain-appropriate filenames so they are directly discoverable by name.
   - **No Copy-Paste Boilerplate**: Reuse shared stateless primitives (e.g., `Json` serializers, default `OkHttpClient`) and protocol/routing tag constants (`PROXY`, `DIRECT`, `AUTO`, `BLOCK`) instead of re-instantiating or repeating magic strings across files. Centralize shared Gradle build parameters (`compileSdk`, `minSdk`, `buildToolsVersion`, `jvmTarget`) instead of duplicating them in every subproject.
   - **Unified User Notices**: All transient, status, and error user notices must flow through `AurelixViewModel.showNotice` and render via the single root-level `AurelixNoticeHost` (with centralized auto-dismiss and manual dismiss) — **never** scatter per-screen notice banners, raw `Toast`, or duplicate `Snackbar` hosts inside individual screens.

## 3. UI & Design System (Vantage)

- Align Compose UI with Aurelix's dark-first **Vantage** design system (Light Mode adaptive), centralized in a single `Theme` package (`AurelixTheme` / `AurelixColors` / `AurelixTypography`) — **never** scatter raw hex colors across Composables.
- Use restrained typography, `1dp` hairline borders, pill primary CTAs, tabular figures (`fontFeatureSettings = "tnum"`) for latency/traffic/timestamps, and mobile-friendly touch targets (`>= 48dp`).
- For token reference, consult `/Users/danielssun/Projects/aurelix/apps/web/src/styles/portal/tokens.css` or `/Users/danielssun/Projects/aurelix-apple/App/UI/Theme/AurelixTheme.swift`.

## 4. Contract SSOT & Release Guardrails

- **Contracts**: Canonical source is `/Users/danielssun/Projects/aurelix/packages/contracts` (`@aurelix/contracts`). **Never** hand-edit `contracts/`; sync with `./scripts/sync-contracts.sh` and check with `./scripts/sync-contracts.sh --check`. Keep `AurelixApi` interface decoupled from raw wire DTOs so a local/fake implementation stays testable offline.
- **Git & GitHub**: Follow the `git-operations` skill (`.agents/skills/git-operations/SKILL.md`) for branch policy (`main` as SSOT, promote via `git push origin main:release`, no direct commits or unapproved force-pushes to `release`) and GitHub operations.
- **Releases**: `version.json` (`version` + `build`) is the version SSOT; production releases trigger exclusively on the `release` branch when `version.json.version` changes. **Never** commit Android `.jks`/`.keystore` files, keystore passwords, `.env`, or R2 credentials. Follow the `release-android` skill (`.agents/skills/release-android/SKILL.md`) and `docs/release-runbook.md`.

## 5. Repository Layout (Target)

- `app/` — Android Jetpack Compose app & foreground `VpnService` (`link.aurelixes.android`).
- `core/` — Pure Kotlin / Android library modules (`core-shared`, `core-service`, `core-vpn`) decoupled from UI.
- `contracts/` & `scripts/` — Generated contract schemas, contract sync, `libbox.aar` fetch/build, and R2 release scripts.
- `docs/` — Specs (`architecture/overview.md`, `release-runbook.md`).

## 6. Verification Before Finishing Any Task

- Run `./gradlew testDebugUnitTest` when Kotlin/Android code changes.
- Run `./scripts/sync-contracts.sh --check` when contract files or sync scripts change.
- Run `node scripts/publish-release-r2.mjs --self-test` when release publishing scripts exist and change.
- Never leave `VpnService` teardown or network error paths unhandled.
