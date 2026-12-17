# NetDoctor test protocol

## Purpose
Determine whether VPN degradation is associated with mobile-network conditions, VPN path/server behavior, Android power management, or activity from a selected app. This protocol is observational and does not assume malicious intent.

## Sampling plan
- Latency/reachability: one probe per second, with monotonic and wall-clock timestamps.
- Use at least two independent HTTPS targets and one DNS timing probe. Avoid treating ICMP-only failure as proof of internet failure.
- Throughput: small bounded HTTPS download/upload probes every 30–60 seconds; configurable data cap and clear disclosure.
- Record timeout, DNS failure, TLS/connect failure and HTTP status separately.
- Record network handovers and VPN state changes when Android exposes them.
- Store raw samples locally; calculate rolling median, p95, jitter, timeout ratio and throughput trend.

## Session durations
Offer 10, 30 and 60 minute sessions. Default to 10 minutes and a conservative data budget. The user must explicitly start and stop each session.

## A/B/A VPN comparison
1. Keep location, mobile operator, device position and test targets constant.
2. VPN OFF baseline for 5 minutes.
3. VPN ON for 10 minutes.
4. VPN OFF for 5 minutes.
5. Repeat at least twice, preferably with a second VPN server/protocol if available.
6. Note signal level and cellular technology. Do not compare runs across a network handover without flagging it.

## App-impact experiment
For each user-selected app, perform:
1. Baseline idle for 5 minutes with VPN ON.
2. Launch and use only that app for 5 minutes.
3. Leave it in background for 5 minutes.
4. Force-stop it only if the user chooses to do so; observe 5 more minutes.
5. Repeat the baseline and app phases in reverse order where practical.

Record only the selected app's package identifier/label and user-marked phase timestamps. Android Usage Access may provide limited aggregate foreground/usage events after the user explicitly grants access; it does not provide universal per-app packet inspection. Do not request Accessibility, notification, or packet-capture permissions for this feature.

## Interpretation
- A repeatable degradation during the same app phase, followed by recovery after the phase, is a correlation worth investigating.
- Repeat with a different endpoint and another VPN server.
- Rule out signal changes, cellular handover, congestion, server load, DNS and power management.
- Never label an app as malicious from one run. Report confidence and alternative explanations.

## Safety / data budget
- No continuous high-volume speed tests.
- Set per-session and daily transfer caps.
- Stop probes when the user stops the session, loses connectivity, or reaches the cap.
- Never run tests covertly or upload without a direct user action.


## Separate transport sessions
- Treat Wi-Fi and cellular as independent test populations.
- When Android reports a default-network or underlying physical transport transition, close the previous session and create a new session ID.
- Keep VPN connect/disconnect events inside the active physical transport session.
- Do not aggregate latency, loss or throughput across Wi-Fi and cellular.
- If the transport changes during an app-impact A/B test, mark that test interrupted and restart the comparison on the new transport.
- In the daily report, compare Wi-Fi and mobile results side by side and include the chronological transition timeline.
