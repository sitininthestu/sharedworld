# Direct Google Drive safety diagnostic

This is an opt-in provider diagnostic, not a playable Minecraft release. It
does not require or start the old SharedWorld backend. It checks the actual
Google API's conditional-write behavior before that API can protect a world.
Java 17 or newer is required; the Minecraft 26.2 Java 25 runtime is suitable.

## One-time Google application registration

The fork cannot reuse the upstream project's Google OAuth registration. Create
its own Desktop application registration in a Google Cloud project:

1. Open the [Google Cloud Console](https://console.cloud.google.com/). Use the
   project selector at the top to create a dedicated project named **SharedWorld**.
2. Go to **APIs & Services → Library**, find **Google Drive API**, and click
   **Enable**. Stay on the no-charge Standard Tier; the diagnostic does not need
   a VM, paid subscription or Scaled Tier enrollment.
3. Open **Google Auth Platform → Branding** and complete the app name, support
   email and developer contact using your own account. Under **Audience**, choose
   **External** and keep the app in **Testing**. Add your own Google email under
   **Test users**. Add your friend's email before testing their sign-in later.
4. Under **Data Access**, add the scope below. Do not request account-wide Drive
   access. Under **Clients**, create an OAuth client of type **Desktop app**,
   name it **SharedWorld Desktop**, and download its JSON file. The Desktop
   application type handles the temporary loopback callback without a hosted URL.
5. Keep that JSON file on your computer, outside the repository. You do not need
   to paste its contents into chat. It identifies this fork's Google application;
   it is not your Google password and does not contain a signed-in user's tokens.

The requested scope is `https://www.googleapis.com/auth/drive.file`: files
   created/opened through this app, rather than the account's entire Drive.
   The old `drive.appdata` folder cannot be shared across players and is not used.

Do not send passwords, refresh tokens or access tokens in chat. No cloud VM,
separate web app, publicly hosted callback or service-account key is required.
The diagnostic listens on a random loopback port only while browser sign-in is
active. PKCE and a random state bind the callback to this sign-in attempt.

## Run the diagnostic

Extract the diagnostic ZIP from its successful GitHub Actions run, then run:

```powershell
& 'C:\path\to\java.exe' -jar .\sharedworld-cloud-probe.jar 'C:\path\to\desktop-client.json'
```

Sign in through the browser window. The diagnostic creates a uniquely named
**SharedWorld disposable safety test** folder and an empty control file in your
Drive. It tests that an old ETag fails without changing data, then races two
updates of the same revision and requires exactly one winner. It removes only
the temporary files it created. If cleanup is interrupted, delete that disposable
folder yourself. It never uploads, opens or modifies a Minecraft save.

The access token stays in memory for this run. This diagnostic does not implement
the final persistent in-game sign-in/credential-vault flow. The Desktop client's
registration data, access tokens and response bodies are not printed in errors.

## What a pass means

A pass is live evidence for single-account metadata CAS on the tested Google
endpoint. It does not prove all future provider guarantees, multi-account access,
credential revocation, retained backups, crash safety or actual Minecraft/e4mc
integration. Those are separate acceptance gates. Runtime gameplay remains
disabled for this experimental adapter until those gates are met.

The shared Java authority core already tests simultaneous first entry, exact
compatibility, atomically publishing the snapshot pointer and release, stale
epochs, clock margin, expired authority, access failure and lost write replies.
It never repeats an uncertain cloud mutation blindly. Cloud write permissions
are enforced by the provider; mod policy is not an access-control boundary
against a member who manually edits the shared files.

Snapshot publication also requires a world-bound content-verification proof:
truncated, oversized or hash-mismatched objects cannot become the committed
snapshot pointer. The provider must still scope the supplied object stream to
the world's folder, and the runtime must verify the full manifest/artifacts.

## API references

- [Google Desktop OAuth and PKCE](https://developers.google.com/identity/protocols/oauth2/native-app)
- [Drive app-data sharing restrictions](https://developers.google.com/workspace/drive/api/guides/appdata)
- [Drive v2 metadata and ETag](https://developers.google.com/workspace/drive/api/reference/rest/v2/files)
- [Drive partial metadata updates](https://developers.google.com/workspace/drive/api/guides/performance)
- [Drive Standard Tier and quotas](https://developers.google.com/workspace/drive/api/guides/quotas)

The public Drive documentation does not by itself provide a sufficiently clear
final-commit guarantee for this design. The adapter is deliberately experimental;
the scratch probe is not a substitute for a documented provider contract.
