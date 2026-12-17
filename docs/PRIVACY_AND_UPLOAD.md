# Privacy and GitHub upload design

## Data allowed in diagnostic bundles
- App version, Android version/build family, device model (user may redact).
- Session start/end and test phase labels.
- VPN state as observed by Android; do not collect VPN account details or credentials.
- Transport type, cellular generation, signal metrics when available.
- Timestamped probe outcomes, DNS timings, latency, jitter, packet loss estimates and bounded throughput results.
- User-selected app label/package and phase timestamps, only when app-impact testing is enabled.

## Data excluded
- Passwords, access tokens, VPN configuration secrets, private keys.
- Message content, notifications, contacts, call logs, precise GPS/location history.
- URLs visited by the user or browser history.
- Packet payloads, TLS interception, full installed-app inventory.
- Any data not needed for the diagnostic question.

## Upload flow
1. User taps **Upload logs**.
2. App builds a redacted archive locally.
3. App displays the exact files and metadata to be uploaded.
4. User confirms.
5. App uploads to the configured private repository over HTTPS.
6. App displays the resulting commit/file link and retains a local copy until user deletes it.

## Credential handling
- Never embed a personal access token in the APK or repository.
- Prefer a narrowly scoped fine-grained GitHub token restricted to this repository with Contents: Read and write only.
- Store the token using Android Keystore-backed encrypted preferences.
- Provide a clear disconnect/delete-credential control.
- Do not print the token in logs or crash reports.

## Repository access
The repository is private. Access is still controlled by GitHub account permissions and any configured token. Private does not mean that secrets should be stored in diagnostic files.
