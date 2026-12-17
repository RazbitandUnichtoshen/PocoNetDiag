# NetDoctor — POCO / Android network diagnostics

Private project for diagnosing mobile-network and VPN instability on Android (initial target: POCO X6 Pro / HyperOS).

## Goals
- Record latency, jitter, packet loss and reachability over time.
- Run repeatable VPN-on / VPN-off comparisons without requiring root.
- Record user-marked app activity windows and compare them with network degradation.
- Export a privacy-filtered diagnostic bundle to this private GitHub repository only after the user presses **Upload logs**.

## Important limits
Android does not let an ordinary app inspect another VPN app's encrypted tunnel internals. NetDoctor measures end-to-end reachability and latency from the device. Per-app network attribution is restricted by Android; any optional Usage Access integration must be explicit, transparent and limited to aggregate app-usage timestamps/bytes. No packet payload capture, TLS interception, root access, or covert monitoring.

A correlation between an app being active and VPN degradation is not proof that the app intentionally interferes with VPN. The test protocol uses repeated A/B/A runs and controls for signal strength, server, time and background load.

## Planned test modes
1. **Long run:** 10 / 30 / 60 minutes; 1-second latency samples; periodic small HTTPS transfer tests.
2. **VPN comparison:** manual VPN on/off phases; preserve the selected mobile network and test endpoint.
3. **App impact:** baseline → user launches one selected app → app remains foreground/background → app closed → repeat. Record app label/package only with user consent.
4. **Network context:** transport type, cellular generation where available, signal level where permitted, DNS resolution timing, IPv4/IPv6 reachability and Android network changes.

## Privacy and upload
- No passwords, VPN credentials, message contents, browsing history, full installed-app inventory, or packet payloads.
- App-activity recording is opt-in and user-selected.
- Upload is manual, never automatic in the background.
- GitHub credentials must be stored using Android Keystore-backed encrypted storage; never commit a token into source code, logs, or this repository.
- Before upload, show the user a preview of included fields and allow redaction.

## Status
Specification and test protocol are being established before APK implementation. No APK is claimed to exist yet.
