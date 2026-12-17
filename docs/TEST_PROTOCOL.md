# NetDoctor test protocol

## Purpose
Determine whether VPN degradation is associated with mobile-network conditions, VPN path/server behavior, Android power management, or activity from a selected app. This protocol is observational and does not assume malicious intent.

## Sampling plan
- Focused test: lightweight JSONL records once per second, with monotonic and wall-clock timestamps.
- Focused reachability probes: TCP connect to two fixed endpoints and DNS resolution every 10 seconds; TLS handshake and HTTPS GET/status every 30 seconds.
- Probe jobs run asynchronously so their delays do not block the one-second sample loop.
- Daily background mode: immediate WorkManager snapshot followed by best-effort snapshots approximately every 15 minutes. Android may delay jobs; brief transitions between snapshots can be missed.
- Daily snapshots include current transport/VPN state, a TCP connect result and day-to-date per-UID counters if Usage Access is granted.
- Optional per-UID app traffic query: once per minute over a rolling 15-minute range. Android's internal accounting buckets may be much coarser, so values are approximate and not exact minute deltas.
- Detailed mode downloads at most 256 KiB every five minutes, alternating between independent Cloudflare and httpbin HTTPS endpoints; daily snapshots do not run throughput tests.

## Session durations
One button starts a detailed foreground session capped at 5h30 plus a parallel best-effort daily WorkManager schedule. One stop action cancels both. Detailed mode has a bounded partial wake lock and ongoing notification.

## A/B/A VPN comparison
1. Keep location, mobile operator, device position and test targets constant.
2. VPN OFF baseline for 5 minutes.
3. VPN ON for 10 minutes.
4. VPN OFF for 5 minutes.
5. Repeat at least twice, preferably with a second VPN server/protocol if available.
6. Note signal level and cellular technology. Do not compare runs across a network handover without flagging it.

## App-impact experiment
For each user-selected app, perform (keep the same transport and VPN state throughout):
1. Baseline idle for at least 15 minutes with VPN ON.
2. Launch and use only that app for at least 15 minutes.
3. Leave it in background for at least 15 minutes.
4. Force-stop it only if the user chooses to do so; observe at least 15 more minutes.
5. Repeat the baseline and app phases in reverse order where practical.

Reason: the normal throughput probe runs every five minutes. Shorter phases may contain too few samples to compare app-active and baseline periods. The report requires at least three throughput samples tagged to a foreground UID and five same-network/VPN comparison samples before showing a weak app-correlation candidate.

Current implementation records foreground-app UID transitions and tags each probe with the foreground UID when Usage Access is granted. It also reports approximate per-UID bytes by Wi-Fi/mobile. This is timing correlation, not proof of which process caused a network effect.

## Interpretation
- A repeatable degradation during the same app phase, followed by recovery after the phase, is a correlation worth investigating.
- Repeat with a different endpoint and another VPN server.
- Rule out signal changes, cellular handover, congestion, server load, DNS and power management.
- Never label an app as malicious from one run. Report confidence and alternative explanations.

## Safety / data budget
- No high-volume speed tests; the bounded download is at most 256 KiB every five minutes.
- Set per-session and daily transfer caps.
- Stop probes when the user stops the session, loses connectivity, or reaches the cap.
- Never run tests covertly or upload without a direct user action.

## Separate transport sessions
- Treat Wi-Fi and cellular as independent test populations.
- When Android reports a default-network or underlying physical transport transition, close the previous session and create a new session ID.
- If VPN is the default route and Android exposes more than one possible physical network without identifying the underlying one, label the transport unknown rather than guessing.
- Daily mode detects transitions only between snapshots and must preserve that uncertainty.
- Do not aggregate latency, loss or throughput across Wi-Fi and cellular.
- If the transport changes during an app-impact A/B test, mark that test interrupted and restart the comparison on the new transport.
- In the daily report, compare Wi-Fi and mobile results side by side and include the chronological transition timeline.


## One-button full test
Tap НАЧАТЬ ПОЛНУЮ ДИАГНОСТИКУ once. Detailed foreground sampling runs up to 5h30; best-effort WorkManager snapshots continue about every 15 minutes until ОСТАНОВИТЬ ВСЁ. Notification Stop also stops both modes. Usage Access is optional but needed for per-app byte totals and foreground UID correlation.

On POCO/HyperOS set NetDoctor battery use to No restrictions in app settings; enable autostart if offered. This reduces OEM process killing but cannot guarantee uninterrupted execution.

## Extended automatic sampling
- Network/VPN state every second.
- TCP and system DNS every 10 seconds.
- TLS handshake and HTTPS response/status every 30 seconds.
- Bounded 256 KiB throughput download every five minutes.
- Optional per-UID bytes and foreground-app UID tagging with Usage Access.
- Local report groups results by physical transport and VPN state and displays candidate failure layers.

## Controlled VPN comparison
NetDoctor cannot safely toggle a third-party VPN. Start the test, then manually perform VPN OFF for at least 5 minutes, VPN ON for at least 10 minutes, then OFF for at least 5 minutes. Repeat at least twice and repeat separately on Wi-Fi and cellular. Keep phone position, VPN server/protocol and test endpoints constant within each sequence.

Patterns: IP TCP success with DNS failures suggests DNS; TCP success with TLS failures suggests TLS/protocol; TLS success with HTTP failures suggests HTTP/endpoint; cellular-only failures suggest mobile bearer/radio; VPN-only degradation on the same transport suggests the VPN path/server/protocol. App foreground activity and UID byte growth are correlations only, not proof of intent.


Transition-triggered throughput: after VPN or physical-network changes, collect up to seven 256 KiB HTTPS samples at 10-second intervals for 70 seconds. This is specifically intended to capture speed decay during the first 30 seconds; each burst may transfer up to about 1.75 MiB.

## User-controlled export
The app can build a ZIP containing up to seven daily JSONL logs and summary JSON files, show a confirmation prompt, and open the Android share sheet. UID values are included for app correlation; package names and labels are not stored. There is no automatic upload. The current GitHub repository is public, so raw device logs must not be committed here. A private-repository uploader is not implemented.


## MTS / Sota Connect and 16 KiB transfer-stall check
- Record the installed Sota Connect version, selected server/country and whether the issue occurs on Wi-Fi, MTS mobile data, or both. Never include the access key in diagnostics.
- Update Sota Connect to the latest official release before the controlled test. The vendor's current release page lists v1.9.8 (8 Dec 2026); release notes include Android connection fixes. Keep the current server noted before changing it.
- Run a baseline with the current Sota server, then repeat with "Best server" or a different country. After moving between Wi-Fi and cellular, manually disconnect and reconnect Sota as its official guide recommends.
- On HyperOS remove background restrictions for Sota Connect and NetDoctor; do not enable battery saver during the test.
- The throughput probe alternates independent Cloudflare and httpbin endpoints and records endpoint, HTTP status, content length, bytes received, timeout/early EOF. It flags an exact 16,384-byte read-timeout plateau separately for each endpoint. Two or more repeats on the same endpoint and transport/VPN group raise a candidate finding; matching failures across both providers are stronger evidence of a path-level issue, not proof of DPI or operator intent.
- Compare the same physical network with VPN OFF and ON, then repeat on Wi-Fi. A strong result is a repeated plateau only on MTS, with normal transfer on Wi-Fi or another mobile network. Compare alternating Cloudflare and httpbin results within the same transport/VPN group: failure on one provider may be endpoint-specific; repeated failure on both points more strongly to a shared path issue.
- To compare locations inside a building, keep the phone in the same orientation and run the same 5–10 minute sequence at each location. Note the time and location label manually (e.g. "work floor" / "lunch area"); do not record GPS.


## Commute / route observation (no GPS)
- Start the full diagnostic session 5–10 minutes before leaving and keep it running through the entire trip. Confirm the persistent NetDoctor notification remains visible.
- Do not toggle airplane mode, mobile data, VPN, or change the Sota server during the observation. Keep Sota on the same server/protocol so the route is the main changing condition.
- NetDoctor records one-second network/VPN samples, network-session transitions, TCP/DNS probes every 10 seconds, TLS/HTTPS probes every 30 seconds, and bounded throughput checks. This is enough to align failures with approximate clock times and detected network handovers.
- The app deliberately does not collect GPS or cell-tower identifiers. For route analysis, note departure time and approximate times/landmarks where data stops working and where it returns. Use broad labels such as "station", "bridge", or "near home"; do not add exact home address.
- Keep the screen on only if HyperOS otherwise kills the service; disable battery restrictions for NetDoctor and Sota Connect before the run. A persistent notification is not proof that every scheduled probe completed, so check the export for skipped probes and sampling gaps.
- On a later trip, repeat the same route with the same VPN server. Compare timestamps, cellular session changes, signal reports, DNS/TCP/TLS/HTTPS failures and throughput. A recurring time/route pattern is a candidate location-dependent issue, not proof of operator filtering.
- Do not perform speed tests manually while driving. Start/stop the app only when safely stationary; let background diagnostics run unattended.
