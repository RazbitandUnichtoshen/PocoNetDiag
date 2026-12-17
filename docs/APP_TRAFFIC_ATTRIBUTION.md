# Android per-app traffic accounting

## What we can measure
Android exposes network byte and packet counters through TrafficStats and NetworkStatsManager. TrafficStats per-UID convenience methods are restricted to the calling UID on modern Android. NetworkStatsManager is the intended route for historical/per-UID network accounting, subject to platform permissions, OEM behavior and available network templates.

UsageStatsManager can report app usage and foreground timing after the user grants special Usage Access. This is not a traffic counter. It must not be presented as proof that an app transferred data.

## Current prototype
- The user explicitly opens Android's Usage Access settings from NetDoctor.
- NetDoctor checks the GET_USAGE_STATS app-op before querying.
- NetworkStatsManager querySummary(TYPE_WIFI, null, start, end) and the corresponding mobile query are used. A null mobile subscriber ID requests aggregate mobile-network data without reading restricted subscriber identifiers.
- Each result is grouped by UID and contains RX/TX byte totals. Package names, app labels and destinations are not written to diagnostic logs.
- The most recent result is stored locally. The app screen resolves labels for UIDs with visible packages and shows top consumers separately for Wi-Fi and mobile data. If Android hides a package mapping, the screen falls back to the UID. Foreground-app UID transitions are also shown in the diagnostic report; package names remain local.
- Focused tests query once per minute over a rolling 15-minute range. Daily WorkManager snapshots query from local midnight to the current time. Android's accounting uses time buckets that can be much coarser than a minute; results can lag and must not be interpreted as exact minute deltas.
- Missing permission, null API results and OEM/API failures are recorded as unavailable, not zero traffic.

## Implementation policy
1. Request Usage Access only when the user enables the "App traffic" feature.
2. Query per-UID NetworkStats only when the API grants access and a valid network type is available.
3. Treat query results as aggregate window totals, not a real-time stream. Handle counter resets, unsupported values, roaming and VPN accounting.
4. Compare per-UID totals with mobile-interface totals only when both sources cover compatible intervals. Avoid double-counting VPN encapsulation.
5. Identify VPN app UID separately only where possible and only with explicit user consent. VPN routing can affect how Android attributes bytes between the original app and VPN process.
6. If per-app mobile stats are unavailable on a specific HyperOS build, report that limitation and guide the user to Settings → SIM cards & mobile networks → Data usage (menu labels may vary).

## Do not do
- Do not request root, Accessibility Service, notification access, or a local packet-capture VPN just to count bytes.
- Do not collect packet contents, destinations, DNS history or message data.
- Do not silently inventory installed apps.
- Do not infer deliberate blocking from foreground time or a per-UID byte total alone. Probe correlation needs repeated controlled runs.

## Interpretation
A large RX/TX total indicates consumption, not interference. An app can slow the VPN simply by saturating a weak mobile uplink/downlink. Selective VPN interference needs a different signature: the device remains otherwise connected, control endpoints work, and VPN-specific DNS/TCP/TLS/HTTPS phases repeatedly fail under controlled conditions.
