# NetDoctor diagnostic design

## Objective
Identify where the user's mobile VPN connection degrades and whether any app activity or traffic consumption is associated with it. The app must distinguish evidence from speculation.

## Data collection layers

### A. Network identity and transitions (event-driven + 5–10 second context)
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
- A transition from cellular to Wi-Fi closes the cellular session and opens a new Wi-Fi session immediately.
- A transition from Wi-Fi to cellular closes the Wi-Fi session and opens a new cellular session.
- A VPN connecting/disconnecting or changing underlying network is recorded as a separate path-change event inside the active transport session.
- Wi-Fi reconnects, switching access points, cellular technology changes and network loss/recovery create transition markers; if Android supplies a new Network identity, start a new sub-session.
- When VPN is the default route and Android exposes multiple possible physical networks without identifying the VPN's underlying route, label the transport vpn_underlying_unknown. Do not guess based on Wi-Fi preference or validation score.
- Preserve the previous session's final counters and summary. Never calculate a single speed/latency average across different transports.
- The daily report shows separate totals and charts for Wi-Fi, mobile data, and VPN state, plus a chronological transition timeline.
- App traffic counters are attributed to the transport/template Android reports. If Android cannot reliably split per-app bytes by transport, label them "transport attribution unavailable" instead of guessing.

### C. Reachability pipeline (per active session)
Run a lightweight latency probe once per second; run full DNS/TCP/TLS/HTTPS checks every 10 seconds.
1. DNS resolution time and returned address family.
2. TCP connect time to controlled endpoints.
3. TLS handshake time.
4. HTTPS request time and status.
5. Optional small bounded download throughput every 60 seconds.

Use at least two independent endpoints, preferably one controlled by the project and one established public endpoint. Do not treat ICMP loss alone as proof of censorship. Store endpoint labels, not arbitrary browsing destinations.

### D. VPN-path comparison
- Detect whether Android reports a VPN transport.
- Record user-entered VPN label, protocol and server region optionally; never request credentials or import VPN profiles.
- Compare VPN ON/OFF using explicit user-controlled phases.
- Compare multiple VPN endpoints only when the user manually changes them.
- Record DNS/TCP/TLS/HTTP outcomes separately to locate the failure stage.
- Record whether the VPN path changes when switching Wi-Fi/mobile data.

### E. App traffic consumption
- Offer optional Android Usage Access permission with a clear explanation.
- Use Android NetworkStatsManager querySummary separately for Wi-Fi and mobile network types, with a null subscriber ID to avoid restricted subscriber identifiers.
- Record per-UID RX/TX byte totals without package names by default. UID-to-app labels are not currently exported.
- The current prototype queries a rolling 15-minute range once per minute. Android network statistics use time buckets that may be much coarser, so these values are approximate window totals, not precise per-minute deltas.
- Mark unsupported, permission-denied and missing data explicitly. Do not fabricate per-app attribution from total mobile byte counters.
- UsageStats foreground events are timing context only; they are not network-byte counters.
- If the OEM/API blocks reliable per-UID data, show Android's own Data usage screen as the authoritative fallback and retain only phase markers.

### F. Resource pressure
- Sample app process state only where public APIs permit.
- Record device memory pressure, battery saver and thermal status where available.
- Do not use Accessibility, notification access, root, packet sniffing, TLS interception or hidden background surveillance.

## Test modes

### Daily observation
- Offer a user-started observation window with a visible ongoing notification and pause/stop controls.
- Keep separate Wi-Fi and mobile sessions across the day; survive transport transitions without merging data.
- Offer 10 / 30 / 60 minute focused sessions as well.
- Use a lightweight latency probe once per second, full DNS/TCP/TLS/HTTPS probe every 10 seconds, and a small throughput probe every 60 seconds with a strict daily/session data cap.
- If Android kills the process, mark the gap; do not fabricate continuity.
- Current foreground-service implementation is not an all-day recorder. On Android 15 with target SDK 35, dataSync foreground services have a six-hour aggregate limit per 24 hours; timeout handling must stop the service cleanly.

### App consumption survey
Observe per-UID byte totals and compare the rolling system-reported window on Wi-Fi and mobile. The API's time buckets may be coarse; this is a consumption survey, not a second-by-second attribution timeline. Include system UIDs where Android reports them.

### Controlled app impact
A/B/A/B phases within one network session:
- A1: idle baseline, 5 minutes.
- B1: user opens one selected app and uses it, 5 minutes.
- A2: app closed/background, 5 minutes.
- B2: repeat selected app activity, 5 minutes.
- Optional A3: idle recovery, 5 minutes.
If the transport changes during the experiment, stop the comparison and mark it interrupted; resume as a new experiment on the new transport.

### VPN comparison
VPN OFF → ON → OFF, 5–10 minutes per phase. Keep phone position and network type constant. Repeat separately on Wi-Fi and mobile data. Never compare a Wi-Fi VPN phase directly with a cellular VPN phase as if only VPN state changed.

## Analysis outputs
- Separate timeline charts for Wi-Fi and mobile sessions.
- A transition timeline showing cellular ↔ Wi-Fi, VPN connect/disconnect and network handovers.
- Latency, DNS, TCP, TLS, HTTPS and throughput per session.
- Timeout percentage and rolling median/p95 per session.
- Per-app RX/TX byte totals by transport, with API bucket-granularity and uncertainty flags.
- Overlay app foreground/background phases on the matching network session only.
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
- Local JSONL samples plus compact summary JSON and CSV.
- Include one record per network session and a separate transition event stream.
- Manual upload only, after preview and confirmation.
- Strip precise location, phone identifiers, subscriber identifiers, SSID/BSSID, URLs, credentials and content.
- App package names are excluded by default; user may explicitly include selected names for analysis.
