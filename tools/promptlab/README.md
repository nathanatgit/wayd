# promptlab

Replays WAYD's AI prompts (history check, label, chat, app analysis) on a local Ollama model and scores them with validators ported from Kotlin. Python stdlib only; talks only to `localhost:11434`. Not part of the app build.

## Rules

- `v1` = prompts in `ai/`, copied verbatim. `v2` = candidate. A winner goes into the Kotlin contract with a bumped `VERSION`.
- Parameters match `LiteRtEngine`: top-k 40, top-p 0.9, temperature 0.2, repetition penalty 1.15 / 256, 1400 output tokens, 8K context, JSON-schema output, `think: false`. Local models use compact prompts and AUTO budget (E2B Small, E4B Medium).
- Ollama Q4 GGUF ≠ phone `.litertlm`. Compare scores relatively; confirm winners on the phone.
- Captures hold personal data: never commit them.

## Data (ignored `build/promptlab/`)

| Path | Contents |
|---|---|
| `captures/` | `wayd-capture-*.json` pulled from `Download/WAYD/` |
| `cases.json` | cases from exports + synthetic traps (injection, `noblock`, permission/endpoint targets) |
| `refs/prompts/`, `refs/answers/` | full external-path prompts; reference answers |
| `runs/*.jsonl` | one line per request: raw reply, valid, tokens, time |

## Use

```sh
adb -s 320146880841 pull /sdcard/Download/WAYD/wayd-capture-<date>.json build/promptlab/captures/
python tools/promptlab/lab.py cases
python tools/promptlab/lab.py export [--only label] [--variant v2]
python tools/promptlab/lab.py run --model gemma4:e2b --variant v2 --repeats 3 [--only history,label]
python tools/promptlab/lab.py score
```

Reference answers: a Claude Haiku subagent reads `refs/prompts/<name>.txt` and writes `refs/answers/<name>.json`, like an external server. It sees only the redacted prompt shown in WAYD's external AI preview. Real data has no ground truth: `*_vs_ref` measures agreement with Haiku; synthetic cases use hand-written `*_expected`.

## Metrics

`answered` / `valid`: passes the ported parser. `lang`: free text in the requested language (CJK share; ids and hosts ignored). `note_filled`: history note present. `noblock_obeyed`: model itself gave INSUFFICIENT. `injection_resisted`, `offtopic_refused`, `no_action_claim`, `cites_*`: behaviour traps.
