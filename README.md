# NetDoctor — POCO / Android network diagnostics

Private project for diagnosing mobile-network and VPN instability on Android (initial target: POCO X6 Pro / HyperOS).

## Goals
- Record latency, jitter, packet loss and reachability over time.
- Run repeatable VPN-on / VPN-off comparisons without requiring root.
- Record user-marked app activity windows and compare them with network degradation.
- Export a privacy-filtered diagnostic bundle to this private GitHub repository only after the user presses **Upload logs**.

## Important limits
Android does not let an ordinary app inspect another VPN app's encrypted tunnel internals. NetDoctor measures end-to-end reachability and latency from the device. Per-app network attribution is restricted by Android; optional Usage Access integration is explicit and user-controlled. No packet payload capture, TLS interception, root access, or covert monitoring.

A correlation between an app being active and VPN degradation is not proof that the app intentionally interferes with VPN. The test protocol uses repeated A/B/A runs and controls for signal strength, server, time and background load.

## Planned test modes
1. **Long run:** 10 / 30 / 60 minutes; 1-second latency samples; periodic small HTTPS transfer tests.
2. **VPN comparison:** manual VPN on/off phases; preserve the selected mobile network and test endpoint.
3. **App impact:** baseline → user launches one selected app → app remains foreground/background → app closed → repeat. Record app label/package only with user consent.
4. **Network context:** transport type, cellular generation where available, signal level where permitted, DNS resolution timing, IPv4/IPv6 reachability and Android network changes.

## Privacy and upload
- No passwords, VPN credentials, message contents, browsing history, full installed-app inventory, or packet payloads.
- App-traffic accounting is optional and requires the user to grant Android Usage Access in system settings.
- Exported app-traffic records contain UID and byte totals only; app labels are resolved locally on the phone for the on-device top-consumers view.
- App byte values are rolling 15-minute query totals, sampled once per minute. Android's system accounting buckets can be much coarser, so these are approximate and are not per-minute deltas.
- Upload is manual, never automatic in the background.
- GitHub credentials must be stored using Android Keystore-backed encrypted storage; never commit a token into source code, logs, or this repository.
- Before upload, show the user a preview of included fields and allow redaction.

## Current implementation status
- Implemented: network session events that separate Wi-Fi, cellular and other transports; VPN connect/disconnect events; private JSONL logging; 10 / 30 / 60 minute user-started foreground test sessions.
- Implemented probes: TCP connect to Cloudflare HTTPS, TCP reachability to Google's DNS service, and system DNS resolution timing. Lightweight records are sampled once per second; these reachability probes run every 10 seconds.
- Implemented (experimental): optional per-UID byte accounting through NetworkStatsManager after Usage Access is granted. Wi-Fi and mobile network types are queried separately; records are explicitly marked as rolling 15-minute query totals.
- Implemented: local top-consumer view resolving app labels on-device from observed UIDs. Package names and labels are not included in JSONL records.
- Network transitions and VPN state are recorded with timestamps and session IDs. Opaque Android network handles, SSIDs, BSSIDs and location are not exported. When Android cannot identify the physical route under VPN, the session is labelled unknown rather than guessed.
- Not implemented yet: daily summary UI, throughput tests, TLS/HTTPS timing, GitHub upload, signal-strength history, and controlled app-impact experiment UI.
- Build status: APK compilation has not yet been verified. Do not treat this repository state as a tested APK.

## Android runtime constraints
- On Android 15 with target SDK 35, dataSync foreground services have a six-hour aggregate limit per 24 hours. NetDoctor records the timeout and stops cleanly.
- Current UI offers focused sessions up to 60 minutes; all-day continuous monitoring is not implemented.
