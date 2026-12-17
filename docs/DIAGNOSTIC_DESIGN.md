# NetDoctor diagnostic design

## Objective
Identify where the user's mobile VPN connection degrades and whether any app activity or traffic consumption is associated with it. The app must distinguish evidence from speculation.

## Data collection layers

### A. Network identity and transitions
Every sample belongs to a distinct network session. Never merge Wi-Fi and cellular observations into one continuous performance series.
- Active transports: Wi-Fi, cellular, Ethernet, VPN, and combinations where Android exposes them.
- VPN transport presence and transitions.
- Session ID, start/end timestamps, network type and transition reason.
- Cellular generation (2G/3G/4G/5G where Android exposes it).
- Wi-Fi link speed, RSSI/signal level and frequency band where available.
- Cellular signal strength / ASU / dBm where available and permitted.
- Network handover, loss and restoration events.
- Battery saver / device idle state.
- Optional carrier label only with user approval; no IMSI, ICCID, phone number, BSSID, SSID or precise location in uploaded logs by default.

### B. Session segmentation rules
- A transition from cellular to Wi-Fi closes the cellular session and opens a new Wi-Fi session immediately in the focused foreground test.
- A transition from Wi-Fi to cellular closes the Wi-Fi session and opens a new cellular session immediately in the focused foreground test.
- A VPN connecting/disconnecting is recorded as a separate path-change event inside the active transport session.
- When VPN is the default route and Android exposes multiple possible physical networks without identifying the VPN's underlying route, label the transport vpn_underlying_unknown. Do not guess based on Wi-Fi preference or validation score.
- Daily WorkManager snapshots compare the last observed transport/VPN state and record a transition when it differs. The transition time is only bounded by the previous and current snapshot; brief switches between snapshots can be missed.
- Preserve the previous session's final counters and summary. Never calculate a single speed/latency average across different transports.
- The current report shows separate metric groups by transport and VPN state, plus foreground-UID groups and candidate hypotheses. Charts and a full chronological transition timeline are not implemented yet.
- App traffic counters are attributed to the transport type Android reports. If Android cannot reliably split per-app bytes by transport, label them unavailable instead of guessing.

### C. Reachability pipeline
Focused test:
- Lightweight JSONL records once per second.
- TCP connect to two fixed endpoints and DNS resolution every 10 seconds.
- TLS handshake to a named TLS endpoint and HTTPS GET/status to a 204 endpoint every 30 seconds.
- TLS and HTTPS probes run asynchronously and write separate result records, so slow handshakes do not block the one-second sampling loop.
- A bounded 256 KiB HTTPS download runs every five minutes during detailed mode.

Daily observation:
- WorkManager performs a short best-effort snapshot approximately every 15 minutes.
- Each snapshot records current transport/VPN state, one TCP connect result, and day-to-date per-UID traffic totals when Usage Access is granted.
- WorkManager timing is inexact. Do not infer that no network transition occurred just because adjacent snapshots match.

### D. VPN-path comparison
- Detect whether Android reports a VPN transport.
- Record user-entered VPN label, protocol and server region optionally; never request credentials or import VPN profiles.
- Compare VPN ON/OFF using explicit user-controlled phases.
- Compare multiple VPN endpoints only when the user manually changes them.
- Record DNS/TCP/TLS/HTTP outcomes separately to locate the failure stage.
- Record whether the VPN path changes when switching Wi-Fi/mobile data, when Android exposes enough information.

### E. App traffic consumption
- Offer optional Android Usage Access permission with a clear explanation.
- Use Android NetworkStatsManager querySummary separately for Wi-Fi and mobile network types, with a null subscriber ID to avoid restricted subscriber identifiers.
- Record per-UID RX/TX byte totals without package names by default. UID-to-app labels are resolved locally for the top-consumer screen and are not written to logs.
- Focused tests query a rolling 15-minute range once per minute. Daily snapshots query from local midnight to the current time. Android network statistics use time buckets that may be much coarser, so values are approximate totals, not precise per-minute deltas.
- Mark unsupported, permission-denied and missing data explicitly. Do not fabricate per-app attribution from total mobile byte counters.
- UsageStats foreground events are timing context only, not byte counters; current foreground UID is attached to each probe when permission is granted.
- If the OEM/API blocks reliable per-UID data, show Android's own Data usage screen as the authoritative fallback.

### F. Resource pressure
- Record foreground app UID transitions through UsageStats when permitted.
- Device memory pressure, battery saver and thermal history are not yet implemented.
- Do not use Accessibility, notification access, root, packet sniffing, TLS interception or hidden background surveillance.

## Test modes

### Focused foreground test
- One-button detailed session capped at 5h30 with ongoing notification and bounded partial wake lock.
- One-second state records, 10-second TCP/DNS probes, 30-second TLS/HTTPS/network-environment probes and five-minute bounded throughput probes.
- If Android kills the process, mark the gap; do not fabricate continuity.

### Daily background observation
- User starts and stops a unique WorkManager periodic job.
- An immediate snapshot is queued, followed by best-effort periodic snapshots with a 15-minute interval.
- Record transport/VPN state, a bounded TCP probe and day-to-date per-UID counters.
- Detect only changes between snapshots; exact transition time and brief network switches are not known.
- WorkManager can be delayed by Doze, battery saver, OEM restrictions or system load. It is not a continuous recorder.

### App consumption survey
Observe per-UID byte totals and compare the rolling system-reported window on Wi-Fi and mobile. The API's time buckets may be coarse; this is a consumption survey, not a second-by-second attribution timeline. Include system UIDs where Android reports them.

### Controlled app impact
A/B/A/B phases within one network session:
- A1: idle baseline, at least 15 minutes.
- B1: user opens one selected app and uses it, at least 15 minutes.
- A2: app closed/background, at least 15 minutes.
- B2: repeat selected app activity, at least 15 minutes.
- Optional A3: idle recovery, at least 15 minutes.

The report's weak foreground-app correlation heuristic requires at least three throughput samples tagged to the UID and five comparison samples for the same transport/VPN state. Since the regular throughput probe runs every five minutes, shorter phases may not supply enough observations.
If the transport changes during the experiment, stop the comparison and mark it interrupted; resume as a new experiment on the new transport.

### VPN comparison
VPN OFF → ON → OFF, 5–10 minutes per phase. Keep phone position and network type constant. Repeat separately on Wi-Fi and mobile data. Never compare a Wi-Fi VPN phase directly with a cellular VPN phase as if only VPN state changed.

## Analysis outputs
- Separate timeline charts for Wi-Fi and mobile sessions.
- A transition timeline showing cellular ↔ Wi-Fi, VPN connect/disconnect and network handovers.
- Latency, DNS, TCP, TLS, HTTPS and throughput per session.
- Timeout percentage and rolling median/p95 per session.
- Per-app RX/TX byte totals by transport, with API bucket-granularity and uncertainty flags.
- Overlay app foreground/background phases on the matching network session only when phase markers are available.
- Cellular signal and Wi-Fi RSSI markers.
- Confidence label: weak / suggestive / repeatable.
- Candidate explanation: mobile congestion, Wi-Fi quality/router, radio handover, VPN endpoint, DNS, TLS/protocol filtering, app data saturation, Android power management, or unknown.

## Correlation rules
An app is only a candidate influence if:
- VPN degradation repeatedly starts during that app's phase on the same transport;
- the app's network bytes or resource activity rise at the same time;
- performance recovers after the phase;
- the result repeats with control phases and preferably another endpoint.

Even then, report "correlated with app activity", not "app deliberately blocks VPN". Selective VPN interference needs a repeatable signature beyond ordinary bandwidth consumption; ordinary Android APIs cannot prove intent.

## Data export
- Local JSONL samples plus compact summary JSON. CSV export is not implemented.
- Include one record per network session and a separate transition event stream.
- Manual upload only, after preview and confirmation.
- Refuse raw-log upload to public repositories.
- Strip precise location, phone identifiers, subscriber identifiers, SSID/BSSID, URLs, credentials and content.
- App package names are excluded by default; user may explicitly include selected names for analysis.


## Unified full-test implementation
One button starts a user-visible foreground diagnostic service for up to 5h30 and schedules an immediate WorkManager snapshot plus a 15-minute periodic daily observation. The notification has a Stop action that cancels both modes. START_STICKY and a persisted wall-clock deadline allow ordinary process recreation to resume the remaining time. They cannot bypass force-stop, reboot or OEM restrictions. After detailed sampling ends, coarse daily snapshots continue until the user stops all monitoring.

## Extended probes and app correlation
- TCP checks to multiple IP endpoints and system DNS every 10 seconds.
- TLS TCP-connect/handshake and HTTPS status/response checks every 30 seconds.
- A bounded 256 KiB HTTPS download every five minutes.
- Network validation, captive portal, estimated first-hop bandwidth and reported signal strength where available.
- Optional foreground app UID transitions and UID tagging on each probe, requiring Usage Access. Package names are not stored in logs.
- Local report calculates failure rates, median/p95 and throughput grouped by transport and VPN state, plus foreground UID groups.
- Report heuristics identify DNS, TCP, TLS, HTTPS and VPN-path candidates; they never claim proof of deliberate interference.

## Android VPN transport detail
Android NetworkCapabilities may report VPN and its physical bearer transport(s) together. Use a single exposed Wi-Fi/cellular transport when available; mark multiple transports as vpn_underlying_multiple and missing information as vpn_underlying_unknown. Do not guess.


Transition-triggered throughput: after VPN or physical-network changes, collect up to seven 256 KiB HTTPS samples at 10-second intervals for 70 seconds. This is specifically intended to capture speed decay during the first 30 seconds; each burst may transfer up to about 1.75 MiB.
