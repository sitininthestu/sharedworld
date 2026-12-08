# SharedWorld fork development

## Milestones in progress

The download-boundary security milestone is in the first draft PR. Strict
modpack compatibility now has client adapters, immutable database baselines,
server entry/promotion/upload guards and regression checks in a subsequent draft.
See [the compatibility contract](compatibility.md) for routes, policy limits and
rollout requirements. Solo ownership and host selection remain subsequent work.

## Safe download boundaries

The first implementation hardens the existing shared sync code, which is compiled
by Fabric, Forge and NeoForge. Hosting behavior and the backend protocol have not
changed yet.

- Validate world-relative names before downloading or applying a plan, including
  retained files, loose downloads, non-region packs and region bundles.
- Reject traversal, absolute/drive/UNC paths, backslash aliases, alternate data
  streams, reserved Windows names, invalid Unicode and ambiguous destinations.
- Check existing root/child components for filesystem links and special files;
  recheck destinations when applying downloaded files.
- Parse pack headers with bounded counts, individual string lengths and total
  metadata; require valid UTF-8 and nonnegative, disjoint body ranges outside the
  metadata and inside the actual file.
- Validate the complete pack before extraction writes. Extract into private
  staging directories using create-new output files.
- Keep the existing v1 wire representation and returned content hashes. The
  caller continues to verify downloaded artifact and entry hashes against the
  authenticated plan before updating its world.

Limits: 100,000 entries, 16 MiB total metadata, 64 KiB encoded path fields,
4 KiB content types and 1 KiB hash fields. Paths must also fit a 32,767-character
portable relative name. Existing well-formed v1 packs within these limits remain
readable; ambiguous cross-platform names intentionally fail closed.

This boundary assumes an application-owned staging/world directory. Component
checks do not defend against a hostile local process racing filesystem changes.
This change is not a full security audit, transactional multi-file apply, or a
claim that the backend is trustworthy merely because hashes match.

## Required behavior

| Area | Requirement |
| --- | --- |
| Security | Authenticated identities, explicit membership and host consent, least-privilege cloud access, short-lived scoped credentials, safe filesystem handling |
| World integrity | One cloud write authority with monotonically fenced epochs; verified final snapshots, backups, safe crash recovery and partition handling |
| Solo play | First member runs the integrated singleplayer world and holds the cloud lock without publishing multiplayer or starting a tunnel |
| Second member | Negotiate exact compatibility and consent, compare fresh performance/network evidence, then select a host |
| Better host | Explain the expected improvement and ask players before a disruptive migration |
| Host departure | Freeze/save, verify upload, retire old authority, grant successor authority, reconnect; no simultaneous writers |
| Social flow | Friends list, direct invitations, revocation and clear join status |
| Compatibility | Compare Minecraft version, loader, gameplay-mod versions and relevant config; explain mismatches before world access |
| Maintenance | Shared policy/core with narrow loader/version adapters; explicit supported bucket matrix and automated checks |

Minecraft singleplayer already uses an integrated server internally. "Solo"
therefore means no published multiplayer listener or relay, rather than removing
the integrated server that runs the world.

## Implementation sequence

1. **Download boundary security** — this change, with malicious pack/plan fixtures.
2. **Strict compatibility and identity contracts** — record mod versions and
   config fingerprints, classify required vs client-only mods through explicit
   rules, validate at the authority before issuing a host assignment. Current
   mod-id/name lists and version warnings are insufficient for this requirement.
3. **Solo ownership protocol** — add a negotiated protocol capability and a solo
   phase that keeps lease/backup protection without a join target. Gate the new
   flow so old clients cannot bypass the transition.
4. **Join negotiation and host election** — measure server tick headroom,
   available memory and network quality; collect only necessary telemetry.
   Reject incompatible, stale, unauthorized or nonconsenting candidates before
   ranking. Treat client-reported scores as advisory, never as authority.
5. **Controlled handoff and recovery** — verified snapshot barrier, fenced lease
   transfer, successor acknowledgment, reconnect and rollback/recovery drills.
   Add hysteresis and cooldowns to performance migration prompts.
6. **Friends and direct invites** — authenticated social identity, membership
   grants, invite expiry/revocation, rate limits and the in-game UI.
7. **Loader/version validation and packaging** — build the supported matrix,
   exercise two real authenticated clients, crash/restart/partition cases, then
   package a separately identified test release.

## Verification and development environment

The dependency-free security runner and the normal JUnit entry point share the
same fixtures. The runner compiles production sources with `--release 17`, checks
valid v1 round trips, malicious pack metadata and paths, plan preflight, existing
file preservation and symlink handling where the OS permits symlink creation.

Initial local result: **222 checks passed; 1 symbolic-link fixture group skipped**
because Windows denied link creation. The same regression harness fails against
the original pack reader. Full Gradle/JUnit and loader builds have not run in
this environment.

```powershell
.\scripts\test-world-sync-security.ps1 -JdkPath 'C:\path\to\jdk'
```

Full Gradle builds and two-client playtests are required before calling this a
playable release. In the initial development environment the shell could not
resolve GitHub, and Gradle/Minecraft dependencies were not cached. Source was
retrieved through the connected repository API for a focused local snapshot.
Use a normal clone of the feature branch for full builds once network access is
available; the remote commit is based on the original repository history.

No cloud provider account, production backend or running Minecraft installation
is configured by these checks. Hosting changes will need a separately configured
development backend before end-to-end validation.
