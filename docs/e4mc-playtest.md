# SharedWorld e4mc playtest

**Historical backend-based prototype.** The user has chosen a self-contained
mod with direct cloud storage instead. These downloads still require the backend
described below and do not implement [the revised architecture](direct-cloud.md).

Target: **Minecraft 26.2, Fabric Loader 0.20.1, Java 25**. Both players use the
same client download, which contains SharedWorld `0.5.5-coop-playtest.1`,
Fabric API `0.156.0+26.2` and the repository's pinned e4mc `6.2.3-modern` jar.
This is an experimental fork build. Use separate launcher instances and a fresh
world. Automatic fastest-host selection and performance migrations are pending.

## Prepare the backend computer

1. Download and extract `sharedworld-playtest-backend-windows-x64` from the
   successful **e4mc playtest package** workflow run linked in PR 4. Windows x64
   is required. Rust, Docker and a Google account are not required.
2. Double-click **Start-Online-Test.cmd**. Keep its window open. It starts the
   authenticated backend locally and a temporary HTTPS Cloudflare Quick Tunnel.
3. Copy the address from **BACKEND-ADDRESS.txt** and give that address to your
   friend. This address is for SharedWorld settings; it is not a Minecraft server
   address. e4mc supplies the Minecraft address after you approve sharing.

The backend computer must stay on and online throughout the test, including when
only your friend is playing. The Minecraft creator can be offline while another
member hosts, provided this separate backend is reachable. The launcher generates
a new tunnel address on each start; update both clients when that happens.

Saves and versioned snapshots are in **backend-data** next to the executable.
Keep this folder together and back it up while the backend is stopped. Neither
client needs cloud-storage credentials. Minecraft account/certificate auth stays
enabled; developer auth, test routes and insecure e4mc bypasses remain disabled.

Cloudflare Quick Tunnels are temporary development connections, with a changing
hostname and no uptime guarantee. Source: [Cloudflare documentation](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/).
The package includes checksum-pinned cloudflared `2026.12.0` and its license.
Close the backend window to finish testing; confirm swcore and cloudflared have
exited before deleting or moving the test folder.

## Prepare both Minecraft clients

1. Create separate launcher instances with **Minecraft 26.2 / Fabric 0.20.1**.
   Sign in with two different paid Minecraft accounts. Select Java 25 if your
   launcher does not manage Java automatically.
2. Both download and extract **sharedworld-playtest-fabric-26.2** from the same
   successful workflow run.
3. Double-click **Set-Backend-Address.cmd** in the extracted client package and
   paste the HTTPS address from the backend. This creates the package's config
   file; it does not edit an installed Minecraft instance.
4. Copy the package's **mods** and **config** folders into each separate test
   instance's game folder. Use only the supplied three mods for the first test.
   Leave **Custom join address** blank in SharedWorld settings so e4mc is used.
5. Launch both instances. If the tunnel address changes later, close Minecraft,
   rerun the address helper and copy the updated config into both test instances.

## First test

1. Create a fresh singleplayer world, place a recognisable block, save and exit.
2. Open **Multiplayer → SharedWorld**, create a shared world from that fresh save
   and let the initial upload finish. This backend uses its own disk storage;
   an external Google Drive or S3 account is not needed.
3. Create an invite code and have your friend redeem it. Keep codes private.
4. Enter alone. Verify the world is playable without an e4mc address being
   announced. Wait for an autosave.
5. Have your friend request entry. Approve **Share from this computer**. Wait
   for e4mc to allocate an address; your friend should connect through SharedWorld.
6. Place different blocks together. Leave cleanly and wait for saving/upload to
   complete. Keep the backend open.
7. With the creator's Minecraft closed, have the invited friend enter first.
   Verify both players' changes survived. Join afterward from the creator's
   account and approve sharing on the friend's computer when prompted.

Also test declining a request, cancelling and retrying, and reopening after a
clean exit. These are manual acceptance checks; packaged automated checks do not
prove that real e4mc multiplayer works. If anything fails, keep the backend data
and both instances' `logs/latest.log` for diagnosis. Do not send session files,
signing keys or unredacted access tokens.

## Packaging and verification

The workflow runs the full 26.2 Java unit suite and builds the real client jar.
The Windows lane builds swcore with the static MSVC runtime, then starts the
actual packaged launcher and checks migrations, health, authentication challenge,
unauthenticated denial and disabled developer auth. Normal fork CI covers the
Rust authority suites and Fabric/Forge/NeoForge regressions. Every download
contains its source commit and file hashes; generated secrets, databases and
test saves are excluded.
