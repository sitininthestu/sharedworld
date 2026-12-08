# Strict modpack compatibility v1

New worlds created by this fork pin a profile during the world creation database
transaction, before the first host assignment. The profile records the exact
Minecraft version, loader id/version, required mod ids/versions, and SHA-256
fingerprints of config files. The baseline is immutable, including at snapshot
upload. Hash equality is a compatibility claim, not proof of an unmodified client.

## Entry and upload boundaries

| Operation | Fork route | Authority check |
| --- | --- | --- |
| Create | `POST /worlds/compatible` | Validate and store the baseline before assignment |
| Enter | `POST /worlds/{id}/session/enter-compatible` | Membership, then exact profile match, then coordinator |
| Observe/promote | `POST /worlds/{id}/session/waiting/observe-compatible` | Recheck profile before refreshing or promoting a waiter |
| Finalize snapshot | `POST /worlds/{id}/uploads/finalize-compatible-snapshot` | Epoch/token authority, then profile and snapshot version |

Each request carries `compatibility` alongside the existing operation fields.
Create, enter and observe bodies are capped at 1 MiB before JSON deserialization;
snapshot finalization retains the existing larger manifest budget.
The Java client recaptures its profile for these operations. Separate routes
mean an older backend cannot silently ignore the new field. There is no fallback.
The legacy entry/observe/finalize routes reject protected worlds with
`compatibility_profile_required`; legacy worlds retain their upstream behavior
for legacy clients. Fork clients refuse worlds with no pinned baseline instead
of adopting whatever the first joining member has installed. An existing save
can be imported as a new protected world through the normal creation flow.

Mismatch errors identify missing, extra or different mods/config files, with at
most 12 reasons per response. Config values and fingerprints are not included in
these messages. Backend membership checks run before disclosing a baseline's
differences. Host consent and performance selection are separate later gates.

## Loader adapters and config policy

Fabric includes nested and top-level mods that can run on a server, and excludes
only built-ins and mods explicitly marked client-only in loader metadata. Forge
and NeoForge include every reported mod except the game and loader because their
metadata does not supply the same reliable client-only distinction. Unknown mods
are required; adding a mod or changing a required version fails compatibility.

v1 conservatively hashes every regular file under the loader's config directory,
excluding only these exact root files containing SharedWorld machine state:
`sharedworld-client.json`, `sharedworld-sessions.json`, `sharedworld-worlds.json`,
`sharedworld-recovery.json`, `sharedworld-host-recovery.json`, and
`sharedworld-release.json` (including case aliases and their `.tmp` atomic-write
siblings). Nested similarly-named files still count. This policy
can reject differences in UI-only configs; explicit owner-approved exclusions
need a future versioned policy. World-local `serverconfig` is already part of the
shared snapshot rather than this machine-config inventory.

Config contents stay on the machine; only relative names and hashes are sent.
Links and special files fail closed. Reads are bounded and detect file size,
identity or modification-time changes during hashing. Config directory paths
must be ordinary, application-controlled directories. A hostile local process
racing filesystem operations is outside this boundary.

Limits: 4,096 mods and 4,096 config files, 256 KiB combined field bytes, 128-byte
ASCII version fields, 512-byte ASCII config names, 16 MiB per config file and
64 MiB total config bytes. Empty inventories are explicit; missing inventories
or unknown profile formats are rejected. Version ranges, cross-loader joining,
jar attestation and automatic mod/config replacement are not implemented.

## Validation and rollout

Local JDK-only checks compile the production profile and config reader for Java
17 and exercise exact matching, invalid input, inventory limits, real config
changes and exclusion of local session tokens. SQLite checks exercise migration
0036 and immutability. Rust contract/service tests cover matching entry, legacy
route rejection, membership ordering, waiter checks and snapshot rejection.

`Fork checks` runs headless checks on Linux (including link fixtures), Rust
contract/database/authority tests, HTTP compilation and Java tests/compilation
for Fabric, Forge and NeoForge. Those checks must pass before release. Full
gameplay and migration/partition tests remain necessary.

Apply migration 0036 to a separate development backend before testing this client.
The new client intentionally cannot use an upstream backend without these routes.
No backend was deployed and no real game installation or save was modified.
