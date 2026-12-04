# rwprobe — test app for rewrite rules, block lists, DNS stage

Single-screen Android app (`com.nathanhanapps.wayd.rwprobe`) that sends fixed requests and prints one line per WAYD rule. Separate Gradle project, not part of the WAYD build. Sends only marker values (`PROBE-IDFA-0000`, `PROBE-DEVICE-0000`).

## Build and install

```
export JAVA_HOME="C:/Program Files/Android/Android Studio1/jbr"
export ANDROID_HOME=C:/Users/Nathan/AppData/Local/Android/Sdk
./gradlew -p tools/rwprobe assembleDebug
adb -s 320146880841 install -r tools/rwprobe/build/outputs/apk/debug/rwprobe-debug.apk
```

## Prepare WAYD (Nat, on the phone)

1. Install the WAYD user CA, enable decryption, add `com.nathanhanapps.wayd.rwprobe` to decrypted apps. The probe trusts user CAs.
2. Add rewrite rules for the probe: Tools → Block & rewrite → Rewrite rules → Import rule plugin → `probe-rules.plugin` (this folder; phone copy `Download/wayd-probe-rules.plugin`) → enter the package → Import. Manual equivalent (host `httpbin.org`):

| # | Method | Match | Pattern | Action | Parameter |
|---|---|---|---|---|---|
| 1 | any | contains | `idfa=` | remove query | `idfa` |
| 2 | any | starts with | `/anything/strip` | remove header | `X-Device-Id` |
| 3 | any | starts with | `/anything/strip` | set header | `User-Agent: generic` |
| 4 | POST | starts with | `/anything/collect` | local answer | `200-json` |
| 5 | GET | exact | `/anything/old` | redirect | `307 https://httpbin.org/anything/new` |
| 6 | any | regex | `^https://httpbin\.org/anything/v\d+/ads\b` | local answer | `204` |

3. Block lists: import a list holding the probe's "blocked" host (default `example.org`; one line `||example.org^` is enough) and enable it.
4. Start the WAYD VPN.

## Run

Tap **Run probe**, or:

```
adb shell am start -n com.nathanhanapps.wayd.rwprobe/.MainActivity --ez run true
adb shell cat /sdcard/Android/data/com.nathanhanapps.wayd.rwprobe/files/result.txt
```

Options: `--es echo https://<echo server>/anything`, `--es blocked <host>`. The echo server must return the request (path, query, headers, body) in its body.

## Read results

| Line | Meaning |
|---|---|
| `PASS` / `FAIL` | Must hold with or without rules: unmatched requests reach the server, the connection survives a local answer, near-miss paths do not match. `FAIL` = WAYD broke something |
| `INFO … yes / no` | Whether a WAYD rule took effect. All `no` without rules or decryption; all `yes` with all rules and the list |
| Step 9 time | Compare list off vs on to see host-wait cost |

Expected with everything set: steps 2, 3, 5, 6, 7, 8 show `INFO … yes`; steps 1, 4, 5 (second line) and 7 (near miss) show `PASS`. WAYD shows rewrite hit counts, local answers tagged `X-WAYD-Rewrite` in the viewer, and one blocked name on the list counter.

## Limits

- HTTP/1.1 via `HttpURLConnection`; QUIC not tested.
- Default echo server is public (`httpbin.org`); if unreachable, point `echo` elsewhere and adjust rule hosts.
