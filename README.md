# NetDoctor — POCO / Android network diagnostics

Android diagnostic app targeting POCO X6 Pro / HyperOS. Goal: locate the layer where VPN connectivity degrades and distinguish mobile-bearer, VPN-path, DNS/TLS/HTTP, bandwidth and app-activity effects.

## Start and stop
Tap **НАЧАТЬ ПОЛНУЮ ДИАГНОСТИКУ** once. It starts:
- Detailed foreground sampling for up to 5 hours 30 minutes.
- An immediate WorkManager snapshot and best-effort snapshots approximately every 15 minutes.
- A persistent notification with a Stop action.
- A bounded partial wake lock during the detailed session so the CPU is less likely to sleep between samples.

Tap **ОСТАНОВИТЬ ВСЁ** (or the notification Stop action) to stop both modes. After detailed sampling naturally reaches its deadline, daily snapshots continue until stopped.

The service uses START_STICKY and a saved wall-clock deadline, so ordinary process recreation can resume the remaining time. It cannot defeat Android force-stop, user force-stop, reboot, or aggressive OEM battery management. On POCO/HyperOS, set NetDoctor battery use to No restrictions in app settings and enable autostart if offered. Detailed sampling keeps the CPU awake and consumes battery.

## Detailed sampling
- Network and VPN state every second.
- TCP connect checks to multiple independent IP endpoints and system DNS timings every 10 seconds.
- TLS TCP-connect/handshake and HTTPS response/status checks every 30 seconds.
- Network validation, captive portal, estimated first-hop bandwidth and reported signal strength every 30 seconds, when Android exposes them.
- Bounded 256 KiB HTTPS download every five minutes (about 3 MiB/hour), alternating between independent Cloudflare and httpbin endpoints. This keeps transfer volume unchanged while showing whether a stall follows one provider or both. A 70-second burst at 10-second intervals after VPN or physical-network transitions can add up to about 1.75 MiB.
- Per-UID Wi-Fi/mobile byte totals every minute when Usage Access is granted.
- Foreground app UID transitions and the UID active during each probe, when Usage Access is granted.
- Separate network sessions for Wi-Fi and cellular. If Android reports multiple underlying VPN transports, they are labelled multiple instead of blended into one physical network.

## Automatic analysis

- The throughput probe records HTTP status, content length, partial bytes, read timeout and early EOF. It flags repeated stalls at exactly 16,384 bytes as a diagnostic signature, not proof of DPI.
- System DNS timings use Android's resolver and may benefit from OS caching; they are not guaranteed uncached wire-level DNS measurements.
- Transfer tests alternate between independent Cloudflare and httpbin download endpoints; the report tracks 16 KiB stalls separately per endpoint. Compare VPN ON/OFF and Wi-Fi/mobile before attributing a repeated pattern to the operator or filtering.
A local JSON summary groups probes by transport and VPN state, calculates success/failure rates, median and p95 timings, and throughput medians. It also groups measurements by foreground app UID. With at least three throughput samples tagged to one foreground UID and five comparison samples for the same transport/VPN state, it can flag a weak app-activity correlation. This is not proof that the app caused the slowdown. Heuristics also flag possible DNS, TCP, TLS, HTTPS and VPN-path failure layers.

These are hypotheses, not proof of censorship or deliberate app interference. Strong conclusions require repeated VPN OFF → ON → OFF comparisons on the same transport, then separate repeats on Wi-Fi and cellular.

## App traffic and privacy
- Usage Access is optional. It enables Android's approximate per-UID byte totals and foreground-app timing.
- Package names and labels are resolved on the phone only. Diagnostic JSONL records contain UIDs and counters, not package names.
- No packet payload capture, TLS interception, root, Accessibility, notification reading, GPS, SSID/BSSID, subscriber IDs, browser history or VPN credentials.
- Logs and reports stay in app-private storage.
- This GitHub repository is public. Do not upload real device logs here. GitHub upload is not implemented.

## Android runtime limits
- Android 15 limits dataSync foreground services to six aggregate hours per 24 hours. NetDoctor's detailed session is capped at 5h30 and stops cleanly.
- WorkManager snapshots are best effort and may be delayed or skipped by Doze, battery restrictions or HyperOS. They are not continuous sampling and may miss brief network switches.
- A partial wake lock helps keep sampling active while the screen is off, but cannot bypass all power-management or network restrictions.

## Build status
A debug APK was successfully compiled by GitHub Actions on 2026-12-17 from commit `d4496fa881121cc7d09585307bc85ee5302343f4`. The APK is available as the `NetDoctor-debug` artifact from that workflow run. Compilation is verified; installation and real POCO X6 Pro/HyperOS behavior are not yet device-verified. The Android debug workflow is manual-only to avoid consuming build quota on routine commits.

## User-controlled export
The app can build a ZIP containing up to seven daily JSONL logs and summary JSON files, show a confirmation prompt, and open the Android share sheet. UID values are included for app correlation; package names and labels are not stored. There is no automatic upload. The current GitHub repository is public, so raw device logs must not be committed here. A private-repository uploader is not implemented.


## Commute / route capture
For a homeward commute, start the full diagnostic session before departure and leave it running until arrival. Existing one-second network/VPN sampling, session-change events, 10-second TCP/DNS probes, 30-second TLS/HTTPS probes and bounded throughput checks provide a timestamped record of interruptions. NetDoctor does not collect GPS or cell-tower identifiers; add approximate landmark/time notes separately after stopping safely. Keep the same VPN server and do not toggle network settings during the run. Never interact with the phone while driving. See [the commute protocol](docs/TEST_PROTOCOL.md#commute--route-observation-no-gps).
