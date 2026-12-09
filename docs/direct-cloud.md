# Self-contained mod with direct cloud storage

Status: the shared Java CAS/lease core, canonical control codec, compatibility
fingerprint, experimental Drive metadata adapter, native PKCE sign-in and an
opt-in live-provider diagnostic are implemented. Runtime integration, persistent
credentials and multi-account acceptance are pending. Gameplay has not been
switched to this adapter. This supersedes the separate always-running backend
design. See [the provider diagnostic](direct-cloud-provider-test.md).

## User experience

- Each member installs the mod and connects an authorised cloud-storage account
  or supported per-world capability through Minecraft. No separate backend app,
  cloud VM, coordinator deployment or always-on player computer is required.
- Any active invited member can enter first with the creator's computer off.
  The latest verified snapshot and shared coordination state live in the cloud.
- The first player acquires exclusive authority, downloads/verifies the snapshot
  and opens it privately. A second player requests entry; publishing through
  e4mc still requires host consent and exact compatibility.
- A host change can pause play: save, upload, verify, release, acquire, download,
  reopen and reconnect. Seamless migration is optional. If nobody is playing,
  only cloud storage remains; the game world does not keep simulating.

## Authority and snapshots

Provider adapters must offer a proven atomic conditional update for one world
control record. Reading a file and later uploading a replacement is insufficient.
The record needs a unique revision, fenced epoch, holder identity, lease facts,
compatibility-profile identity and the committed snapshot pointer. A random
revision nonce prevents content/ETag reuse from accepting an old transition.

Acquire and renew by comparing the exact prior revision. Publish the new snapshot
pointer in that same authority record under the expected revision and epoch;
checking a separate lock before an unconditional pointer write is unsafe. Store
snapshot data under immutable unique/content-addressed keys, verify the complete
manifest and all required uploads before committing its pointer, and retain
previous snapshots. Failed or ambiguous writes require an authoritative reread;
never assume a timeout means an update failed or retry an unconditional write.

Use provider-validated time/expiry semantics and conservative local elapsed-time
limits. Define the clock-skew and suspended-client rules before enabling lease
takeover. Loss of authority stops shared-world publication/writes and preserves
the local working copy. Crash recovery uses a verified committed snapshot and
warns about possible unsaved changes. Never silently merge divergent Minecraft
saves or declare two independent copies the same live world.

## Authentication and provider gates

Cloud storage is acceptable; a generic synced folder is not automatically a
safe coordinator. Provider choice must be based on verified API behavior, not
on a provider's support for file uploads alone. Google Drive and S3-style storage
are candidates; neither has been approved for this protocol yet.

Before enabling an adapter, prove conditional-update conflicts, read consistency,
expiry/time behavior, per-member authentication, narrowly scoped world access,
revocation and safe local credential storage. Never distribute the creator's
personal refresh token, bucket administration key or account-wide credentials.
Invite text alone must not grant broader storage access than intended.

Client protocol validation and storage-enforced permissions are different trust
boundaries. A member with raw write access may be able to bypass the mod, replace
coordination objects or delete snapshots. Document and test that threat model;
do not claim that signatures or a lock JSON file enforce server-side roles.
Reject providers/configurations that cannot meet the chosen security contract.
Backups and retention protections must survive ordinary member mistakes.

## Development order and acceptance

1. Validate a provider's authority and access model with an isolated test store.
2. Implement a provider-neutral authority client and test simultaneous first
   entry, lost responses, stale epochs, expiry, clock skew, suspension, takeover,
   revoked members and crash during final upload.
3. Connect existing compatibility checks, safe downloads and snapshot verification
   to the direct-cloud path. No fallback to the backend's authority or legacy
   routes may grant permission in a direct-cloud world.
4. Add Minecraft account/storage onboarding, invitations, private-first hosting
   and e4mc joining. Performance-based selection follows basic reliable hosting.
5. Playtest two real clients, including invited-member-first entry while the
   creator's PC is off, a clean save/reopen transfer and interrupted uploads.

The earlier backend prototype remains available for reference. Its test ZIPs
are not self-contained releases and should not be presented as this redesign.
