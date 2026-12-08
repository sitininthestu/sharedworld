# Solo ownership protocol 2

This draft implements exclusive private play followed by manual consent to share
from the current player's computer. It has not been deployed or tested with two
real Minecraft clients. Performance-based selection, migration and friends UI
are later milestones described in [the negotiation design](solo-host-negotiation.md).

## First access and authority

Any active invited member with the exact compatibility profile can open the
latest saved world first. The creator need not be online. Creator/administrator
status does not grant hosting priority or permit taking over an active session.
There is one cloud writer, authorized by its member identity, token and epoch.
The next member waits while private play continues, then connects after sharing
is confirmed. When no writer exists, the existing coordinator grants one owner;
ties between eligible waiters use UUID order, with no creator-role bonus. This
tie-break is not a performance ranking.

Minecraft's integrated server still runs during solo play. The client bypasses
LAN publication and e4mc while opening its managed world. Only after that world
is ready does it send `worldReady: true`. The backend then records `host-live`
with a null join target. This enables the existing autosave and recovery lifecycle
without making the world connectable. A starting heartbeat cannot claim readiness
on behalf of a different token or epoch.

## Routes and persistence

| Route | Contract |
| --- | --- |
| `POST /worlds/solo` | Exact profile and `hostingProtocol: 2`; creates an immutable protocol-2 world |
| `POST /worlds/{id}/session/enter-solo` | Active membership, exact profile and protocol 2 before entry or assignment |
| `POST /worlds/{id}/session/waiting/observe-solo` | Same gates before refreshing a waiter or receiving an assignment |
| `POST /worlds/{id}/heartbeat-solo` | Current member, token and epoch; readiness plus heartbeat and pending join requests |
| `POST /worlds/{id}/publication/consent` | Current live host, exact profile, epoch, token and current negotiation ticket |

Migration `0037_solo_ownership.sql` adds `worlds.hosting_protocol` with an immutable
update guard. Existing worlds remain protocol 1. Version-1 entry, observation and
heartbeat routes reject protocol-2 worlds, and protocol-2 entry rejects older
worlds. There is no fallback or first-join upgrade. Use the matching older client
for an older world or import a copy as a new world. Snapshot finalization retains
the exact-profile and current-authority checks from the compatibility milestone.

## Publication consent

An authenticated compatible waiter creates a pending join request. The current
host receives a prompt to share from this computer or keep playing solo. Accepting
requests a short-lived backend permit; it does not grant another host authority.
Publication still requires e4mc or a valid configured join address.

Negotiation tickets are random and bound to the current epoch and active waiter
sessions. Cancelling and retrying a request changes the ticket. The backend
rechecks active memberships, limits the returned list to 64 members, and excludes
stale waiters using the coordinator's existing freshness window. A publication
permit expires after 10 seconds and requires that same current ticket and at
least one pending member when a new target is advertised. The client uses an
8-second local permit and ignores callbacks from previous hosting attempts.
An unchanged, already-authorized target can continue to renew its lease.

The coordinator persists solo mode so restart/alarm recovery cannot restore the
legacy creator-priority tie-break. Unpublished permits are deliberately ephemeral;
a backend restart discards them.
The client polls private ownership every two seconds even with a realtime socket.
After ten seconds without a successful heartbeat it enters the existing forced
exit/recovery flow and preserves its local working copy. Publication rejection
also preserves that copy and stops the hosting attempt. Local recovery data does
not grant permission to continue writing the shared world after authority loss.

## Verification

Authority regressions cover invited-member-first access to a finalized snapshot,
the creator joining later without takeover, private readiness and no automatic
publication, authorized manual sharing, legacy route rejection, forged/cancelled
negotiation tickets, permit expiry and cancellation after consent. Shared Java
tests cover protocol-2 requests and readiness, null-target live confirmation into
the autosave/recovery lifecycle, and the legacy requirement for a published target.

Before a playable release, exercise two authenticated clients against a separate
development backend: initial upload and clean exit; invited-member-first startup;
autosave while private; accept/decline and cancel/retry; slow relay startup; lease
loss and backend restart; verified final save and later reopening. Do not deploy
or install test jars into existing saves as part of routine development.
