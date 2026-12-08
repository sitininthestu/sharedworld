# Solo ownership and host negotiation design

Status: protocol 2 now implements private solo ownership and an explicit choice
to share from the current player's computer. See [solo ownership](solo-ownership.md)
for the implemented routes, limits and checks. Exact compatibility remains a
prerequisite. Performance measurement, automatic host ranking and controlled
migration below are the next design contract, not implemented features.

Every active invited member may open the latest saved world first, even while
the creator is offline. Creator/administrator status grants no hosting priority.
The coordinator grants one exclusive epoch; a later arrival waits or connects.

## State and authority

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> SoloStarting: grant exclusive epoch
    SoloStarting --> Solo: open integrated world
    Solo --> Negotiating: compatible join request
    Negotiating --> Live: current owner selected
    Negotiating --> Saving: another host selected
    Live --> Saving: agreed migration or departure
    Saving --> Transferring: final snapshot verified
    Transferring --> Live: successor acknowledged
    Solo --> Saving: owner leaves
    Saving --> Idle: no successor
```

The cloud writer and network host are separate roles. Solo still owns the cloud
lease and runs Minecraft's integrated server, autosaves and backups. It does not
call LAN publication or create an e4mc tunnel. A second player merely appearing
online does not trigger networking; an authenticated, compatible join request
does. The joiner waits until the server grants a usable connection target.

The coordinator remains the only source of epoch/token authority. Solo ownership
requires an explicit protocol capability on world creation, entry and heartbeat.
The implemented protocol represents a ready private world as `host-live` with a
null join target; it does not add a new wire phase. The conceptual states above
also include future selection and migration behavior.
Clients that cannot understand solo/negotiation must receive an upgrade error;
they cannot be allowed to interpret an unknown phase as idle or claim a second
writer. Legacy and compatibility-v1-only worlds keep their existing protocol.

## Eligibility and selection

Before ranking, the backend requires current membership, the world's exact
compatibility profile, explicit host consent and fresh candidate evidence. A
payload cannot choose its own player identity or grant itself authority. Bind
candidate reports to the authenticated player, world, current epoch and a
server-issued negotiation id. Use server receipt times for expiry, bound input
sizes and rate, and reject nonfinite or impossible measurements.

The evidence should distinguish:

- Actual integrated-server tick headroom when a world is running.
- Available JVM memory and the world/modpack's observed memory demand.
- A controlled CPU sample for a menu-only candidate, with its weaker confidence.
- Connection latency, jitter and upload capacity, measured through the relevant
  backend/relay path where possible. Backend RTT alone is not peer latency.

Do not call core count or an unverified self-reported score a reliable measure
of which computer will run Minecraft better. Unknown evidence remains unknown.
Use a deterministic ranking, stable tie-breaks and a documented confidence
threshold; with insufficient evidence, ask eligible players to choose. The
owner role is not a performance bonus. Host consent can be declined or revoked.

When the second player joins, compare the existing solo owner with eligible
joiners. If the current owner is selected, publish only after that choice and
host consent are acknowledged. If another player is selected, finish the
snapshot/authority transfer before either publishes. Subsequent performance
migrations require a clear prompt, a material improvement and a cooldown to
avoid repeated disruptive moves. Thresholds need playtest evidence.

## Snapshot barrier and failures

1. Freeze changes at an agreed boundary and drain any in-flight autosave.
2. Capture the final snapshot, upload its artifacts and verify finalization.
3. Record its snapshot id against the current negotiation and old epoch.
4. Retire the old writer's authority, then atomically grant the successor a new
   epoch scoped to that verified snapshot. Every late old-epoch write fails.
5. Have the successor download/verify, open, acknowledge readiness and publish.
6. Return a connection target to waiting members and reconnect the old host.

Use the existing release/snapshot machinery where its contracts fit. Never
introduce a second local "host lock" that bypasses the coordinator. A transfer
timeout must either keep/restore a still-authorized original host or leave the
world unavailable with a recovery path; it must not invent a second authority.

If the owner disconnects before a final snapshot exists, retire its epoch before
selecting a successor and surface the existing unclean-shutdown warning. The
successor can recover only a verified retained snapshot. Preserve the old local
working copy for recovery; do not silently overwrite it with an older backup.
Loss of cloud authority stops authoritative world mutation/publication while
preserving local recovery data. A local export is a separate world, not a second
online continuation of the same shared world.

## Acceptance checks

| Scenario | Required result |
| --- | --- |
| One player joins | One lease, autosaves active, no LAN publication or tunnel |
| Two simultaneous first joins | One epoch owner; the other becomes a waiter |
| Online friend has not requested entry | Solo remains unpublished |
| Incompatible or revoked member requests entry | No candidate registration or network publication |
| Candidate declines host consent | Candidate is not ranked or assigned |
| Stale/forged/nonfinite candidate report | Rejected; no authority change |
| Current owner wins negotiation | Publish once after acknowledged selection |
| Another candidate wins | Final verified snapshot and fenced epoch precede publication |
| Old host sends a delayed upload | Rejected under its retired epoch |
| Snapshot upload or successor startup fails | No second writer; recoverable waiting/error state |
| Running host leaves cleanly | Best eligible consenting successor, or a verified idle world |
| Running host crashes or network partitions | Lease expiry, explicit recovery warning, no concurrent writers |
| Older protocol client joins a solo world | Upgrade error before any assignment or connection |

Exercise these in coordinator tests and two real authenticated clients on the
chosen Minecraft/modpack target before presenting this flow as playable.
