# Architecture Overview — Aurelix for Android

## 1. Product Positioning (Lightweight Mobile Client)

**Aurelix for Android** (`link.aurelixes.android`) is a native Kotlin + Jetpack Compose proxy client designed around a fast, focused mobile workflow:

1. **Sign In**: Email/password and OAuth PKCE (`aurelix://auth/callback`) with Android Keystore encrypted token storage and HWID device binding.
2. **Fetch Config**: Pull subscription profile & node catalog from Aurelix Control API (targeting `sing-box` JSON / mobile lightweight rules).
3. **Connect**: One-tap VPN toggle backed by **sing-box (`libbox.aar`)** inside Android's foreground `VpnService`, plus node selection, routing mode (`rule` / `global` / `direct`), latency check, and optional per-app bypass.

## 2. Planned Module Layout

- **`app/`**: Jetpack Compose UI (Vantage dark-first theme), navigation (3-screen lightweight layout: Connect, Nodes sheet/tab, Settings), foreground `VpnService` (`:bg` process), and in-app APK updater.
- **`core/shared/`**: Pure Kotlin models, typed `AppNotice` / error enums, region flag helpers, and formatting utilities.
- **`core/service/`**: `AurelixApi` interface, live HTTP client, offline fake/dev API, OAuth PKCE helpers, encrypted credential store, HWID provider, and subscription/profile manager.
- **`core/vpn/`**: `libbox.aar` bridge (`PlatformInterface`, `VpnService` controller, `CommandClient` wrapper for node selection & URL latency tests, `sing-box` config builder).
- **`contracts/` & `scripts/`**: Generated SSOT JSON Schemas synced from `@aurelix/contracts`, plus `libbox.aar` fetch/build and R2 release publishing scripts.

## 3. Kernel & VPN Lifecycle (`sing-box` `libbox.aar`)

```text
stopped ──▶ starting ──▶ connected ──▶ stopping ──▶ stopped
                │            │
                ▼            ▼
             failed ◀── reconnecting (network handoff)
```

- **In-Process Engine**: `libbox.aar` compiled via `gomobile bind` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) and loaded inside the `:bg` `VpnService` process.
- **TUN Integration**: `PlatformInterface.openTun` configures `VpnService.Builder` (IPv4/IPv6, MTU, routes, DNS, optional disallowed packages) and hands `establish().detachFd()` directly to `libbox`.
- **Network Stability**: `ConnectivityManager.NetworkCallback` tracks default interface transitions (Wi-Fi ↔ 5G) and `VpnService.protect(fd)` prevents routing loops.
- **Rule Sets**: Prefer lightweight binary `.srs` rule-sets over heavy geo databases to minimize startup latency and RAM footprint.

## 4. Distribution & Updates

- **Primary**: Official signed APK (`arm64-v8a` + `universal`) hosted on Cloudflare R2 (`https://releases.aurelixes.com/android/`), mirrored to GitHub Releases.
- **In-App Updater**: Reads `https://releases.aurelixes.com/android/latest.json`, verifies SHA-256 of the downloaded APK, and launches the system installer via `FileProvider`.
- **Optional Future Channel**: Dedicated `play` Gradle flavor (without in-app APK self-updater) if Google Play distribution is added later.
