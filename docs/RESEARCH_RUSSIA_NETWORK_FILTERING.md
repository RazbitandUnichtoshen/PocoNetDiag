# Research notes: Russian network filtering and VPN degradation

Research snapshot: 17 December 2026. This is a technical summary, not a claim about the cause of one user's symptoms.

## What public sources describe

1. **TSPU / DPI at ISP level.** Human Rights Watch describes TSPU equipment installed in Russian ISP networks and centrally managed filtering, including DPI-based filtering by traffic patterns and protocol types. HRW notes that implementation and outcomes vary by ISP, region, time and connection type. It also documents VPN/proxy protocol blocking and IP-based measures.
2. **More than simple blocking.** Selectel's technical documentation (updated 12 November 2026) describes TSPU criteria including IP addresses, TLS SNI, QUIC metadata and protocol signatures. It reports both persistent and intermittent connection/speed issues, including cases where basic ICMP or TCP reachability checks succeed while higher-level protocols have trouble.
3. **VPN pressure is documented.** Reuters reported on 31 March 2026 that Russian officials described reducing VPN use as a policy goal amid broader restrictions and mobile internet disruptions.
4. **Measurement needs multiple layers.** OONI's Web Connectivity methodology separately checks resolver identification, DNS, TCP, TLS and HTTP. A single ping or TCP connect test cannot identify which layer is failing.
5. **App-level data accounting is available but constrained.** Android's TrafficStats and NetworkStats APIs expose aggregate network counters; per-UID historical data access is subject to Android permissions and platform restrictions. UsageStats can indicate app foreground/usage timing but does not prove that the app caused network degradation.

## Possible causes to distinguish

- **ISP / TSPU path:** repeatable failures or degradation on a specific network/ASN, mobile operator, destination IP, protocol family or VPN endpoint; often differs between mobile data and Wi-Fi.
- **VPN server/path:** degradation isolated to one VPN endpoint or route, while direct connectivity and other endpoints remain stable.
- **Radio/mobile network:** signal changes, cell handover, congestion, 4G/5G switching, roaming or APN behavior coincide with degradation.
- **DNS/TLS/HTTP layer:** DNS succeeds but TCP, TLS or HTTP fails; or only selected hostnames/handshakes fail.
- **Phone/app resource use:** high app byte deltas, foreground/background activity, CPU/battery saver or a competing local VPN/firewall correlate with degraded measurements.
- **Background data consumption:** other apps may consume the data allowance or saturate the uplink/downlink. This is different from selectively interfering with VPN traffic.

## Caution

The sources establish that traffic filtering and VPN restrictions exist in Russia. They do not establish that an ordinary Russian app on this particular phone is intentionally throttling this user's VPN. NetDoctor must treat app activity as a correlation signal, then run controlled repeat tests before drawing conclusions.

## Sources
- Human Rights Watch, *Disrupted, Throttled, and Blocked* (30 July 2025): https://www.hrw.org/report/2025/07/30/disrupted-throttled-and-blocked/state-censorship-control-and-increasing-isolation
- Selectel, *Diagnosing TSPU impact* (updated 12 November 2026): https://docs.selectel.ru/en/dedicated/troubleshooting/tspu/
- Reuters, *Russia goes after VPNs as 'great crackdown' gathers pace* (31 March 2026): https://www.reuters.com/technology/russia-goes-after-vpns-great-crackdown-gathers-pace-2026-03-31/
- OONI, *Interpreting OONI data*: https://labs.ooni.io/support/interpreting-ooni-data/
- Android Developers, TrafficStats: https://developer.android.com/reference/android/net/TrafficStats
- Android Developers, UsageStatsManager: https://developer.android.com/reference/android/app/usage/UsageStatsManager
- OONI Probe tests: https://labs.ooni.io/nettest/
