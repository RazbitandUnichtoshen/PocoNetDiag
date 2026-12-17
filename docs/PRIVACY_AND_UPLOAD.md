# Privacy and GitHub upload design

## Current repository status
The GitHub repository PocoNetDiag was checked on 2026-12-17 and is currently public. Source code and documentation may be kept here, but real device diagnostic logs must not be uploaded to this repository. No diagnostic logs have been committed.

The future upload feature must refuse to send logs when the target repository is public. Prefer a separate private repository dedicated to diagnostic data. A manual override should not bypass the public-repository safety check for raw logs.

## Data allowed in diagnostic bundles
- App version and Android version/build family (device model only with user approval).
- Session start/end and test phase labels.
- VPN state as observed by Android; no VPN account details or credentials.
- Transport type, cellular generation and signal metrics when available.
- Timestamped probe outcomes, DNS timings, latency, jitter, packet loss estimates and bounded throughput results.
- Per-UID byte counters by transport. App labels/package names only if separately and explicitly enabled for export.

## Data excluded
- Passwords, access tokens, VPN configuration secrets, private keys.
- Message content, notifications, contacts, call logs, precise GPS/location history.
- URLs visited by the user or browser history.
- Packet payloads, TLS interception, full installed-app inventory.
- SSID/BSSID, subscriber identifiers, phone number and other unnecessary device identifiers.
- Any data not needed for the diagnostic question.

## Future upload flow
1. User taps Upload logs.
2. App checks the target repository's current visibility through GitHub API.
3. If the repository is public, raw-log upload is blocked and the user is told to choose a private repository.
4. App builds a redacted archive locally.
5. App displays the exact files and metadata to be uploaded.
6. User confirms.
7. App uploads over HTTPS and displays the resulting commit/file link.
8. App retains a local copy until the user deletes it.

## Credential handling
- Never embed a personal access token in the APK or repository.
- Prefer a narrowly scoped fine-grained GitHub token restricted to the intended private repository with Contents: Read and write only.
- Store the token using Android Keystore-backed encrypted preferences.
- Provide a clear disconnect/delete-credential control.
- Do not print the token in logs or crash reports.

## Local storage
- Raw JSONL logs stay in app-internal storage by default.
- Per-app labels are resolved only for the on-device display; JSONL stores UID and byte counts.
- No automatic background upload.


## Extended diagnostic records
The detailed run records TCP/DNS every 10 seconds, TLS/HTTPS every 30 seconds, network capability/signal estimates every 30 seconds, and a bounded 256 KiB HTTPS download every five minutes. This is approximately 3 MiB/hour of throughput-test downloads. It also records foreground UID transitions and the UID active during probes when Usage Access is granted. Package names and labels remain on-device and are not written to JSONL. The local summary groups by transport/VPN and foreground UID.

The foreground service runs up to 5h30 with an ongoing notification and sticky restart bounded by a saved deadline. WorkManager snapshots continue approximately every 15 minutes as a best-effort fallback. Neither mechanism can bypass force-stop or all HyperOS battery restrictions.


Transition-triggered throughput: after VPN or physical-network changes, collect up to seven 256 KiB HTTPS samples at 10-second intervals for 70 seconds. This is specifically intended to capture speed decay during the first 30 seconds; each burst may transfer up to about 1.75 MiB.

## User-controlled export
The app can build a ZIP containing up to seven daily JSONL logs and summary JSON files, show a confirmation prompt, and open the Android share sheet. UID values are included for app correlation; package names and labels are not stored. There is no automatic upload. The current GitHub repository is public, so raw device logs must not be committed here. A private-repository uploader is not implemented.
