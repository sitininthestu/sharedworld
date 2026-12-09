# SharedWorld fork

This fork is being developed for Coop. Preserve upstream MIT attribution.

## Product requirements

- Security and world integrity have priority over convenience.
- The user-facing product must be self-contained in the Minecraft mod. No
  separately managed backend process, hosted coordinator or always-on player PC.
- A one-time connection to shared cloud storage is acceptable. Coordinate and
  sync directly through supported provider APIs. Prove atomic lock/pointer
  updates and scoped per-user access before enabling a provider.
- Host changes may require save, upload, release, download and reopen. Safe
  persistence takes priority over seamless migration.
- Friends list and direct invitations similar to Essential.
- Any active invited member can open the latest saved world first, with the
  creator offline. Creator/administrator status gives no hosting priority.
- Start in singleplayer, holding exclusive cloud ownership. Do not publish a LAN
  server or open a tunnel just because the first player enters.
- When another member joins, choose the best eligible, consenting host using
  performance and network evidence. Consent and exact modpack compatibility are
  eligibility gates, not score bonuses.
- Suggest a migration when another eligible host would perform materially better.
  Never interrupt a running session silently.
- On host departure, select an eligible successor and transfer only after a
  verified final snapshot and exclusive authority change.
- Keep versioned backups and recover safely from crashes and network partitions.
- Require compatible Minecraft, loader, gameplay mods and relevant configuration;
  report missing/mismatched requirements before opening a world.
- Keep policy in shared code with narrow Fabric/Forge/NeoForge and Minecraft
  version adapters. Use the existing bucket matrix as the support source of truth.

## Implementation rules

- Treat remote manifests, packs, paths, URLs and host telemetry as untrusted.
- Cloud authority must be authenticated, scoped to a member/world, time-limited
  and fenced by an epoch. A local policy decision does not grant host authority.
- Do not log or commit access tokens, cloud credentials, real runtime state or saves.
- Do not weaken authentication or compatibility checks to make a playtest pass.
- The existing Rust backend and playtest package are prototypes, not the target
  architecture. Do not add an always-running service to satisfy the new flow.
- Do not deploy backend changes or install experimental jars into real game saves
  as part of routine development.
- Keep changes reviewable in feature branches; preserve unrelated user edits.

## Verification

The JDK-only sync security checks compile real shared production classes at Java
17 compatibility, without Minecraft, Gradle, JUnit or network downloads:

```powershell
.\scripts\test-world-sync-security.ps1 -JdkPath 'C:\path\to\jdk'
```

`WorldSyncSecurityTest` also runs these fixtures under the normal Gradle JUnit
suite. Run the relevant Gradle tests/builds and loader matrix when dependencies
are available. Report any blocked checks explicitly; JDK-only tests do not prove
that a complete mod jar builds or that multiplayer works.

See `docs/fork-development.md` for milestones, decisions and remaining work.

Strict compatibility uses separate `/compatible` creation and compatible session,
observe and finalize routes. Do not add a fallback to legacy routes. A protected
world's profile is immutable; adopting an unprofiled world requires an explicit
migration design, not first-join trust. Run `scripts/test-compatibility.ps1` for
the dependency-free profile/config checks. CI runs Rust authority tests and loader
compilation; do not describe pending checks as passing.
