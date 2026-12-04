# Routing transport

Go adapter around **Mihomo v1.19.33** (hashes in `go.sum`), built as `libwayd_route.so` for the `clash` variant only. WAYD owns the Android VPN and enforces local blocks before this transport sees any connection. C transport ABI v1; Kotlin/Rust start ABI v2. Behaviour and limits: [docs/architecture/clash.md](../docs/architecture/clash.md).

## Two input formats

| Format | Code | Limits |
|---|---|---|
| Legacy subset profile | `profile.go` | ≤ 256 KiB UTF-8 YAML; `proxies`, `proxy-groups`, `rules` only; SOCKS5, HTTP CONNECT; numeric proxy IPs; static `select`; `PROCESS-NAME`, `DOMAIN`, `DOMAIN-SUFFIX`, `IP-CIDR(6)`, final `MATCH`. Rejected: aliases, duplicate keys, unknown fields. Legacy profiles cannot route by name (fail closed for D-050) |
| `WAYD-CLASH-1` bundle | `extension.go` | ≤ 48 MiB bundle, ≤ 4 MiB source YAML. Source profile, provided resources, selected group members, mode, optional explicit probe results. All Mihomo rule types and providers (D-075) |

Bundle rules:

- Private C command/free exports for inspect / prepare / configure / download / latency and GeoIP load/query. No controller socket.
- Routing and country enrichment share one immutable MMDB reader.
- `RULE-SET` entries keep top-level rule order through Mihomo's indexed providers.
- Private profile/resource tests: `extension_test.go`. Keep credentials and downloads under ignored `build/`.

## Runtime requirements

- Only apps chosen in WAYD with consent are routed; others and unknown/shared UIDs go direct. Grants bind user/package/signer.
- Profile, mode, access control and switch change only while stopped. `select` nodes switch live; `url-test`/`fallback` pin/unpin live via `WaydRouteSelect`; open connections keep their node. Delays go to the running engine via `live-delays`.
- Proxy errors never open a direct socket. Invalid enabled profile fails start.
- Numeric targets from the VPN are used; no second resolution. DNS stays on the underlying network unless routed. No fake-IP, encrypted DNS or leak-protection claims.
- Profiles AES-GCM encrypted (Keystore), no-backup storage; imported disabled; delete revokes grants. No credential export, no profile pull timers.
- Fixed error strings; upstream Go logs dropped. No local listener or remote controller.
- Shares WAYD's UID: the API holds no inspection/CA/DB handles, but this is **not process isolation**. Never call it a sandbox.

## Build and verify

- Android arm64, API 29, NDK 29.0.14206865, Go 1.27.3.
- `:capture:buildRouting` uses `-PgoExecutable=<path>`, else `build/tools/go/bin/go[.exe]`, else PATH. `-PskipNative` reuses outputs.
- `go test ./...`: hostile profiles, metadata, matching, real Mihomo HTTP CONNECT, direct TCP/UDP, no direct fallback.
- `go test -fuzz=FuzzProfile -fuzztime=10s`: bounded parser fuzzing.
- Android native Rust tests: C ABI/socketpair, pending-dial cancel, half-close, block-first, proxy-failure relay. Need `libwayd_route.so` on `LD_LIBRARY_PATH`; no VPN or unlocked screen needed.

## Licence

WAYD and this adapter: GPL-3.0-or-later. Mihomo v1.19.33: GPLv3 ([source](https://github.com/MetaCubeX/mihomo/tree/v1.19.33), [licence](https://github.com/MetaCubeX/mihomo/blob/v1.19.33/LICENSE)). Keep notices, pinned module lists and corresponding source when redistributing. A full release licence review is not done.
