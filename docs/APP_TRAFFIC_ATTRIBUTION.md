# Android per-app traffic accounting

## What we can measure
Android exposes network byte and packet counters through TrafficStats and NetworkStatsManager. TrafficStats provides total/mobile/interface counters, but on modern Android its per-UID convenience methods are restricted to the calling UID. NetworkStatsManager is the intended route for historical/per-UID network accounting, subject to platform permissions, OEM behavior and available network templates.

UsageStatsManager can report app usage and foreground timing after the user grants special Usage Access. This is not a traffic counter. It must not be presented as proof that an app transferred data.

## Implementation policy
1. Request Usage Access only when the user enables the "App traffic" feature.
2. Query per-UID NetworkStats only when the API grants access and a valid network template is available.
3. Sample counters at the start and end of each interval and calculate deltas. Handle counter resets, unsupported values, roaming and VPN accounting.
4. Compare per-UID totals with mobile-interface totals. Flag discrepancies and avoid double-counting VPN encapsulation.
5. Identify VPN app UID separately where possible. Explain that VPN routing can affect how Android attributes bytes between the original app and VPN process.
6. If per-app mobile stats are unavailable on a specific HyperOS build, report that limitation and guide the user to Settings → SIM cards & mobile networks → Data usage (menu labels may vary).

## Do not do
- Do not request root, Accessibility Service, notification access, or a local packet-capture VPN just to count bytes.
- Do not collect packet contents, destinations, DNS history or message data.
- Do not silently inventory installed apps.
- Do not infer deliberate blocking from foreground time alone.

## Interpretation
A large RX/TX delta indicates consumption, not interference. An app can slow the VPN simply by saturating a weak mobile uplink/downlink. Selective VPN interference needs a different signature: the device remains otherwise connected, control endpoints work, and VPN-specific DNS/TCP/TLS/HTTPS phases repeatedly fail under controlled conditions.
