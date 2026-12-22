# Aurelix for Android

Native Android proxy client (`link.aurelixes.android`) built with **Kotlin + Jetpack Compose** and powered by **sing-box (`libbox.aar`)** over Android's native `VpnService`.

## Project Governance

- Engineering rules & boundaries: [AGENTS.md](AGENTS.md)
- Architecture overview: [docs/architecture/overview.md](docs/architecture/overview.md)
- Release runbook: [docs/release-runbook.md](docs/release-runbook.md)
- Agent skills:
  - `.agents/skills/git-operations/SKILL.md`
  - `.agents/skills/release-android/SKILL.md`

## Contract Sync

Contracts are synced from `/Users/danielssun/Projects/aurelix/packages/contracts` (`@aurelix/contracts`):

```bash
./scripts/sync-contracts.sh
./scripts/sync-contracts.sh --check
```
