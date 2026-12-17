# NetDoctor diagnostic design

## Objective
Identify where the user's mobile VPN connection degrades and whether any app activity or traffic consumption is associated with it. The app must distinguish evidence from speculation.

## Data collection layers

### A. Device and radio context (sample every 5–10 seconds)
- Active network transports and VPN transport presence.
- Cellular generation (2G/3G/4G/5G where Android exposes it).
- Signal strength / ASU / dBm where available and permitted.
- Network identity in privacy-safe form: carrier label and optional MCC/MNC only if user approves; no IMSI, ICCID, phone number or precise location.
- Network handover, loss and restoration events.
- Battery saver / device idle state.

### B. Reachability pipeline (every 5 seconds; one sample per second only for a lightweight latency probe)
Run separate probes and record separate timings:
1. DNS resolution time and returned address family.
2. TCP connect time to controlled endpoints.
3. TLS handshake time.
4. HTTPS request time and status.
5. Optional small bounded download throughput.

Use at least two independent endpoints, preferably one controlled by the project and one established public endpoint. Do not treat ICMP loss alone as proof of censorship. Store endpoint labels, not arbitrary browsing destinations.

### C. VPN-path comparison
- Detect whether Android reports a VPN transport.
- Record user-entered VPN label, protocol and server region optionally; never request credentials or import VPN profiles.
- Compare VPN ON/OFF using explicit user-controlled phases.
- Compare multiple VPN endpoints only when the user manually changes them.
- Record DNS/TCP/TLS/HTTP outcomes separately to locate the failure stage.

### D. App traffic consumption
- Offer optional Android Usage Access permission with a clear explanation.
- Enumerate app labels/package names only after user opt-in; default view can be top consumers without exporting package names.
- Use Android NetworkStatsManager where the device and OS permit per-UID counters. Record received/transmitted byte deltas per UID per interval, not lifetime totals as if they were session traffic.
- Include system apps and VPN app as separate categories when available.
- Mark unsupported, permission-denied and missing data explicitly. Do not fabricate per-app attribution from total mobile byte counters.
- Compare app traffic deltas with total interface deltas and probe performance.
- UsageStats foreground events are timing context only; they are not network-byte counters.
- If the OEM/API blocks reliable per-UID data, show Android's own Data usage screen as the authoritative fallback and retain only phase markers.

### E. Resource pressure
- Sample app process state only where public APIs permit.
- Record device memory pressure, battery saver and thermal status where available.
- Do not use Accessibility, notification access, root, packet sniffing, TLS interception or hidden background surveillance.

## Test modes

### Long observation
10 / 30 / 60 minutes. One light latency probe per second, full DNS/TCP/TLS/HTTPS probe every 10 seconds, throughput probe every 60 seconds with a strict data cap.

### App consumption survey
Observe per-UID byte deltas for 10–15 minutes with no manual app launches. Show top transmitters, receivers and combined usage. Include an explicit "system / Google Play services / VPN" group.

### Controlled app impact
A/B/A/B phases:
- A1: idle baseline, 5 minutes.
- B1: user opens one selected app and uses it, 5 minutes.
- A2: app closed/background, 5 minutes.
- B2: repeat selected app activity, 5 minutes.
- Optional A3: idle recovery, 5 minutes.

Repeat at least twice and reverse phase order on a later run to reduce time-of-day bias. The app itself must not force-stop other apps.

### VPN comparison
VPN OFF → ON → OFF, 5–10 minutes per phase. Keep phone position and network type constant. Repeat with another server only if user chooses.

## Analysis outputs
- Timeline chart: latency, DNS, TCP, TLS, HTTPS and throughput.
- Packet-loss / timeout percentage and rolling median/p95.
- Per-app RX/TX deltas by interval, with uncertainty flags.
- Overlay app foreground/background phases on the network timeline.
- Cellular signal and handover markers.
- Confidence label: weak / suggestive / repeatable.
- Candidate explanation: mobile congestion, radio handover, VPN endpoint, DNS, TLS/protocol filtering, app data saturation, Android power management, or unknown.

## Correlation rules
An app is only a candidate influence if:
- VPN degradation repeatedly starts during that app's phase;
- the app's network bytes or resource activity rise at the same time;
- performance recovers after the phase;
- the result repeats with control phases and preferably another endpoint.

Even then, report "correlated with app activity", not "app deliberately blocks VPN". To investigate intentional protocol filtering, the app would need to show selective, repeatable interference beyond merely consuming bandwidth; ordinary Android APIs cannot prove intent.

## Data export
- Local JSONL samples plus compact summary JSON and CSV.
- Manual upload only, after preview and confirmation.
- Strip precise location, phone identifiers, subscriber identifiers, URLs, credentials and content.
- App package names are excluded by default; user may explicitly include selected names for analysis.
