# Hermes Mobile mod — bug report

Scope: the Android app `ai.nousresearch.hermes.mobile` (beta) and the dashboard audio route it calls.
Every claim below is either a command with its observed output, or `path:line` at a named tag. Anything
not executed here is marked **[unverified]**.

| Thing | Version tested |
| --- | --- |
| Hermes Agent (deployed) | `2284b98` = `v0.23.1-2-g2284b98`, 2026-11-15, run as `hermes dashboard --host … --port 9119` |
| Latest release checked | `v0.23.6` (`a6d60eda2a`, commit dated 2026-12-01) |
| Mod repo | `4535dbee`, mod `1.5.x` (build stamps `1.5.4`) |
| Provider in use | `fish-audio` (paid) |

Evidence paths are relative to the Hermes checkout the running server imports from
(`~/.hermes/hermes-agent`, confirmed via `/proc/<pid>/cmdline`).

---

## Dashboard

### D1. `/api/audio/speak` answers with no credentials — but the allowlist line is a local uncommitted edit, so the next upgrade 401s

Provenance first, because it changes who needs to act:

| Tree | `hermes_cli/dashboard_auth/public_paths.py` |
| --- | --- |
| tag `v0.23.1` | no `audio` entry (`git show v0.23.1:hermes_cli/dashboard_auth/public_paths.py`) |
| deployed `2284b98` | `"/api/audio/speak",` at **line 12** — and `git status` says `M`, `git diff` says `+    "/api/audio/speak",` |
| tag `v0.23.6` | zero `audio` entries (`git show v0.23.6:…/public_paths.py` + `grep -c audio` → `0`) |

Measured against the running server, no cookie, no bearer:

```console
$ curl -sS -o /tmp/sp.json -w 'http=%{http_code} bytes=%{size_download} time=%{time_total}\n' \
    -X POST 'http://<host>:9119/api/audio/speak?profile=default' \
    -H 'Content-Type: application/json' -d '{"text":"hello"}'
http=200 bytes=6907 time=10.369413
```

Body keys `["ok","data_url","mime_type","provider"]`; `mime_type: audio/ogg`, `provider: fish-audio`;
the base64 decodes to 5108 bytes and `file` reports `Ogg data, Opus audio, mono, 48000 Hz`. A second
request with `-H 'Cookie: hermes_session_at=bogus'` also returns **200** — a bad cookie is not even
rejected, i.e. the allowlist short-circuits auth instead of merely tolerating an anonymous probe.

Same server, same client, sibling routes (only the path changed):

```console
/api/audio/speak-stream  http=401
/api/audio/transcribe    http=401
/api/sessions            http=401
```

The gate was demonstrably in force on this path before the local edit. `~/.hermes/logs/dashboard-auth.log`:

```text
955: {"ts":"2026-12-02T16:39:06.877057+00:00","event":"session_rejected","reason":"no_cookie","path":"/api/audio/speak","ip":"<ip>"}
959: {"ts":"2026-12-02T17:47:28.159675+00:00","event":"token_auth_failure","reason":"no_provider_recognises_token","path":"/api/audio/speak","ip":"<ip>"}
```

Then the header goes quiet after the edit and the 200 above is what you get (2026-12-04).

**Why this is a hazard, not a feature request.** Neither the `v0.23.1` tag nor `v0.23.6` carries this
entry; `v0.23.6` gates the route like its siblings. Upgrading the server (or `git checkout` on that one
file) restores `401`, and the mod stops working — silently, as "Audio unavailable". I am not asking for
the route to stay public; the ask is D2 below. The maintainer action here is: do not ship an allowlist
entry for a paid synthesis route, and if the deployed tree is a supported configuration, say so explicitly
instead of leaving it as an uncommitted diff.

Repro (anonymous 200, then the gate):

```bash
H=http://<host>:9119
curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$H/api/audio/speak?profile=default" \
  -H 'Content-Type: application/json' -d '{"text":"hello"}'          # 200
curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$H/api/audio/speak-stream?profile=default" \
  -H 'Content-Type: application/json' -d '{}'                        # 401
git -C ~/.hermes/hermes-agent diff -- hermes_cli/dashboard_auth/public_paths.py
```

Post-checkout `401` on `/api/audio/speak` is **[unverified]** (I did not revert the running server); the
sibling routes already return it, and `_path_is_public` (`dashboard_auth/middleware.py:58-63`) is the only
thing that bypasses the gate.

### D2. A remote mobile client has no supported way to authenticate a REST audio call

Every gated REST route returns `401` to a cookie-less client (measured in D1). The mod forwards the app's
stored instance credential as `X-Hermes-Session-Token` (`hermes_mod/src/HermesBridge.java:121`), and the
server refuses it:

```text
dashboard-auth.log:959  {"event":"token_auth_failure","reason":"no_provider_recognises_token","path":"/api/audio/speak"}
```

The documented native path is loopback-bound. `hermes_cli/dashboard_auth/routes.py:12` describes
`POST /auth/native/token  loopback code -> bearer tokens`; `routes.py:131` says "No session cookies on the
native path — the desktop redeems at `/auth/native/token`"; the handler is at `routes.py:595`. The only
other credential is the WS ticket (`routes.py:573`, single-use, for socket upgrades — `ws_tickets.py:5`).
So a phone on a different host has no documented code→bearer hand-off; that it *cannot* complete one is a
reading of the flow, not a measurement **[unverified]**.

Ask (pick one, either unblocks the client): (a) document a bearer a remote mobile client can obtain
(device-code style) and accept it on `/api/audio/*`; (b) accept the native gateway ticket header
(`native_http.py:15`, `x-hermes-gateway-ticket`) from a non-loopback peer with an explicit opt-in; or
(c) state that REST audio is unsupported for remote mobile clients, so the mod stops pretending otherwise.

Repro:

```bash
H=http://<host>:9119
curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$H/api/audio/speak-stream?profile=default" \
  -H 'Content-Type: application/json' -H 'X-Hermes-Session-Token: <app credential>' -d '{}'   # 401 (expected; observed equivalent: log 959)
grep token_auth_failure ~/.hermes/logs/dashboard-auth.log | tail -1
```

---

## Beta app (vendor support)

The Android app is a beta build. Its own defects go to the vendor's support mailbox (the Gmail address on
the beta invite / Play listing) — **not** the public issue tracker, and not here. The six audio defects
below were found while building the mod and are fixed in the mod, `1.5.3` (`0ebb28a9`); each line cites the
fixed call site in `hermes_mod/src/ai/nousresearch/hermes/mobile/HermesModHelper.java`.

| # | Defect | Fix (evidence) |
| --- | --- | --- |
| A1 | `MediaPlayer` never released when `prepare()` throws, so `sIsPlaying` stayed true and the next tap hit the stop branch — toast "Audio stopped" (`:260`), no audio | `prepare()` wrapped, released on throw, state reset (`:738-745`). fixed in mod 1.5.3 |
| A2 | Two `setOnErrorListener` registrations; the second replaced the first, so `play error …` was never logged and "Playback failed" never shown — decode failures were silent | single listener that logs `play error what=… extra=…` and toasts (`:725-735`). fixed in mod 1.5.3 |
| A3 | One cache filename for every play (`hermes_speak<ext>`), so a second play truncated the file a live player was reading | per-play name `hermes_speak_<epoch><ext>` (`:697`). fixed in mod 1.5.3 |
| A4 | Playback bar never dismissed on completion — frozen `0:12 / 0:12` panel over the chat | `hidePlaybackBar()` in the completion listener (`:723`). fixed in mod 1.5.3 |
| A5 | MediaStore row always tagged `audio/ogg`, so `.wav`/`.m4a` clips were mislabelled and some players refused them | mime derived from extension (`:600-601`). fixed in mod 1.5.3 |
| A6 | If the write failed after `insert()`, the row stayed `IS_PENDING=1` — an invisible orphan every retry | row deleted when the stream write throws (`:610`). fixed in mod 1.5.3 |

One packaging wrinkle worth telling the vendor/mod maintainer: the commit says `1.5.3`, but
`scripts/build_apk.sh:44` stamps `1.5.4` and the asset is `hermes-mobile-mod-v25-signed.apk`; the version a
user sees therefore does not identify the build. No behaviour claim above depends on it.

`minSdkVersion 29` (`smali_out/apktool.yml:7`) is an app constraint, not a defect: Android 9 and older
cannot install it at all (`INSTALL_FAILED_OLDER_SDK`, handled at `scripts/install.sh:62-63`).
