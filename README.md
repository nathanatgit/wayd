<p align="center">
  <img src="docs/brand/banner.svg" alt="WAYD: see what every app sends. Block it. Rewrite it. Understand it." width="100%">
</p>

# <img src="docs/brand/app-icon.svg" width="64" align="center" alt=""> WAYD (What Are You Doing) · 在干嘛

> An on-device Android privacy monitor: records what every app on the phone sends and receives, explains it in plain language, and helps you block what you do not want.

- **Package:** `com.nathanhanapps.wayd`
- **Publisher:** nathanhanapps
- **Platform:** Android 10+ (API 29+), targets the latest stable SDK
- **UI:** Jetpack Compose + Material 3 Expressive
- **Core principle:** inspect and analyse on the device. WAYD never uploads captured traffic, inspection logs, reports or AI analysis automatically. You export data explicitly to a place you choose. Apps still talk to their targets; user-started model/database downloads use the network. An opt-in routing adapter sends allowed traffic of chosen apps through the configured proxy.

**The one opt-in exception:** with an external OpenAI-compatible AI server enabled, analysis text (hosts, IPs, app names, times, and decrypted content if you choose) goes to the server you picked. Off by default, confirmed per server, and every send shows the exact text for approval.

<p>
  <img src="docs/screenshots/home.png" width="19%" alt="Home">
  <img src="docs/screenshots/traffic.png" width="19%" alt="Traffic">
  <img src="docs/screenshots/rules.png" width="19%" alt="Rules">
  <img src="docs/screenshots/insights.png" width="19%" alt="Insights">
  <img src="docs/screenshots/settings.png" width="19%" alt="Settings">
</p>

> **v0.6.0, in development.** Features first; UI and wording still change. English and Simplified Chinese (screenshots show the Chinese UI).

# Features

- Per-app traffic recording (local VPN) with domains, companies and trackers
- DNS rules: local answers, dnsmasq / hosts import, block by record type
- Block lists and per-app blocking
- Clash rules (Mihomo-compatible, `clash` variant)
- Traffic editing (MITM): request rewrite rules for chosen apps
- LLM analysis: local Gemma 4 or an OpenAI-compatible API
- APK scanner, export/import, Quick Settings tile

# Credits

https://github.com/iTXTech/Daedalus

https://github.com/Loyalsoldier/surge-rules

https://github.com/chen08209/FlClash
