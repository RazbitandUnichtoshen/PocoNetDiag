# NetDoctor — POCO / Android network diagnostics

Android project for diagnosing mobile-network and VPN instability (initial target: POCO X6 Pro / HyperOS).

## Goals
- Record latency, jitter, packet loss and reachability over time.
- Run repeatable VPN-on / VPN-off comparisons without requiring root.
- Track app traffic consumption separately for Wi-Fi and mobile data when Android exposes it.
- Keep diagnostic data local by default.

## Important limits
Android does not let an ordinary app inspect another VPN app's encrypted tunnel internals. NetDoctor measures end-to-end reachability and latency from the device. Per-app network attribution is restricted by Android; optional Usage Access integration is explicit and user-controlled. No packet payload capture, TLS interception, root access, or covert monitoring.

A correlation between an app being active and VPN degradation is not proof that the app intentionally interferes with VPN. The test protocol uses repeated A/B/A runs and controls for signal strength, server, time and background load.

## Test modes
1. **Focused test:** 10 / 30 / 60 minutes; lightweight records every second; TCP/DNS probes every 10 seconds; TLS handshake and HTTPS status probe every 30 seconds.
2. **Daily observation:** one immediate snapshot followed by best-effort WorkManager snapshots approximately every 15 minutes. Android may delay or skip jobs; this is not continuous monitoring and may miss brief network switches.
3. **App traffic:** optional per-UID byte totals split by Wi-Fi/mobile network types, when supported by Android and the device firmware.
4. **VPN comparison:** manual VPN on/off phases on the same physical network.

## Privacy and repository safety
- No passwords, VPN credentials, message contents, browsing history, full installed-app inventory, or packet payloads.
- App-traffic accounting requires the user to grant Android Usage Access in system settings.
- Diagnostic records contain UID and byte totals only; app labels are resolved locally on the phone and are not written to JSONL.
- Android's network accounting uses time buckets that may be much coarser than a minute. Per-app totals are approximate and must not be interpreted as exact per-minute deltas.
- GitHub upload is not implemented. Do not upload real device logs to this repository while it is public.
- Before any future upload feature is enabled, it must verify repository visibility, show the exact export preview, redact sensitive fields, and require explicit confirmation. Prefer a separate private repository for real logs.
- GitHub credentials must never be embedded in the APK or committed to source.

## Current implementation status
- Implemented: network session events that separate Wi-Fi, cellular and other transports; VPN connect/disconnect events; private app-storage JSONL logging; 10 / 30 / 60 minute user-started foreground test sessions.
- Implemented probes: TCP connect to Cloudflare HTTPS and Google DNS TCP/53 plus system DNS resolution every 10 seconds; TLS handshake to Cloudflare and HTTPS GET/status to Google's 204 endpoint every 30 seconds. Probe jobs run separately so they do not block the once-per-second sample loop.
- Implemented (experimental): optional per-UID byte accounting through NetworkStatsManager after Usage Access is granted. Wi-Fi and mobile network types are queried separately.
- Implemented: local top-consumer view resolving app labels on-device from observed UIDs. Package names and labels are not included in JSONL records.
- Implemented: best-effort daily snapshots through WorkManager, including VPN/transport state, a TCP probe, and day-to-date per-UID traffic totals when Usage Access is available. Transport changes are detected only between snapshots.
- When Android cannot identify the physical route under VPN, the session is labelled unknown rather than guessed.
- Not implemented yet: daily charts/report, throughput tests, GitHub upload, signal-strength history, and controlled app-impact experiment UI.
- Build status: APK compilation has not yet been verified. Do not treat this repository state as a tested APK.

## Android runtime constraints
- Focused tests use a visible foreground service and are limited to 60 minutes in the current UI.
- Android 15 limits dataSync foreground services to six aggregate hours per 24 hours for apps targeting API 35. NetDoctor logs the timeout and stops cleanly.
- Daily WorkManager snapshots are approximate and may be delayed by Doze, battery restrictions or HyperOS power management.


## Unified full diagnostics (current implementation)
Tap **НАЧАТЬ ПОЛНУЮ ДИАГНОСТИКУ** once. It starts a user-visible foreground session for up to 5h30 and also schedules an immediate WorkManager snapshot plus best-effort 15-minute daily snapshots. The ongoing notification includes a Stop action. **ОСТАНОВИТЬ ВСЁ** cancels both modes.

The foreground service uses START_STICKY and a saved wall-clock deadline, so ordinary process recreation can resume the remaining time. It cannot defeat Android force-stop, user force-stop, reboot, or aggressive OEM battery management. On POCO/HyperOS, set NetDoctor battery use to No restrictions in app settings and enable autostart if offered.

Detailed probes:
- Network/VPN state every second; Wi-Fi, cellular, unknown and multiple-underlying VPN routes stay separate.
- TCP to multiple IP endpoints and system DNS every 10 seconds.
- TLS handshake and HTTPS response/status every 30 seconds.
- Network validation, captive portal, estimated first-hop bandwidth and reported signal strength every 30 seconds.
- Bounded 256 KiB HTTPS download every five minutes (about 3 MiB/hour).
- Optional per-UID byte totals and foreground-app transitions with Usage Access.
- Probe records include transport, VPN state and foreground UID where available.

A local report groups results by transport and VPN state, calculates failures, median/p95 and throughput, and records hypotheses for DNS/TCP/TLS/HTTPS/VPN-path issues. Foreground UID metrics are grouped separately. These are correlations, not proof of intentional interference.

APK compilation and actual POCO/HyperOS background behavior are not yet verified. The manual-only workflow remains disabled for automatic push builds.
