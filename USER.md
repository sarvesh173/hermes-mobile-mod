# Hermes Mobile mod — install and use

A patched build of the Hermes Android app that adds a **Speak** button under assistant replies. It asks
your Hermes dashboard for speech, saves the clip to `Music/Hermes`, and plays it. No on-device TTS engine,
no third-party API — the audio is produced by the TTS provider your Hermes server already uses.

## Prerequisites

| Item | Requirement |
| --- | --- |
| Server | Hermes dashboard reachable from the phone, on the same base URL you chat through |
| TTS | a provider configured under `tts:` in `config.yaml` (test it in the CLI first) |
| Auth | see "Which parts of the app can reach the server" below — this is what usually fails |
| Phone | Android 10 or newer (the APK is `minSdk 29`, `smali_out/apktool.yml:7`) |
| Computer | `adb` on `PATH`; `gh` only if you install straight from a release tag |
| Build | a signing keystore you keep — see "Updating" |

## Which parts of the app can reach the server

The app calls `POST /api/audio/speak?profile=<profile>` and nothing else. Whether that works depends on
the server version:

| Server | Behaviour |
| --- | --- |
| a tree that allowlists the route (the 0.23.1-era deployment does) | answers with no cookie: `200` + `data_url` |
| Hermes `v0.23.6` | every `/api/audio/*` route is gated; `public_paths.py` has no audio entry at that tag |

Note that a stock `v0.23.1` checkout is gated too — the tag has no audio entry; only a tree with that one
line added answers anonymously. "Works on 0.23.1" therefore means the patched deployment, not every install.

The build is **anonymous-only today**. It does forward the credential the app stores for your server, in
an `X-Hermes-Session-Token` header, but a gated dashboard rejects that value with
`token_auth_failure` / `no_provider_recognises_token`. So on a current server, Speak gets `401`, shows
**Audio unavailable**, and no audio is produced. There is no setting that fixes this client-side.

Check your server before installing:

```bash
curl -sS -o /dev/null -w '%{http_code}\n' -X POST 'http://<HERMES_HOST>:<PORT>/api/audio/speak?profile=<PROFILE>' \
  -H 'Content-Type: application/json' -d '{"text":"hello"}'
```

`200` → the mod will work. `401` → it will not; the fix is server-side (see `BUG_REPORT.md`, D1/D2).
`404` → route missing on that build. `000` → nothing listening: wrong host/port, or bound to another interface.

## Install (one step)

```bash
scripts/install.sh <path-or-tag>
```

Examples: `scripts/install.sh ~/Downloads/hermes-mobile-mod-v25-signed.apk`,
`scripts/install.sh v7-18` (downloads the newest `*-signed.apk` from that release via `gh`), or no argument
to pick the newest `build/*-signed.apk` in the repo. The script checks the APK, finds the one attached
device (or honours `ANDROID_SERIAL`), runs `adb install -r`, and prints the exact remedy for
`INSTALL_FAILED_OLDER_SDK` and `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.

## Point it at your server

Nothing is hardcoded per host in the normal case: the mod reads the base URL and credential from the app's
own saved server list (`HermesBridge.java:75-121`), so **add your server in the app exactly as you do for
chat** and Speak uses the same address. `profile=default` unless you run multiple Hermes profiles.

Build-time fallback: `FALLBACK_BASE` ships empty (`""`). Leave it empty unless you intend to hardcode your own host at build time; with no saved instance, TTS fails closed with "no paired server for TTS".

## Use

1. Open a chat and tap **Speak** under an assistant reply.
2. A spinner runs while the server synthesizes (a few seconds; read timeout is 45 s).
3. Playback starts when the audio arrives; the clip is written to `Music/Hermes/hermes_speak_<epoch>.ogg`
   and shows up in any music app.
4. Tap the same **Speak** again to stop. `Audio unavailable` / `Try again` means the request failed —
   check the log lines in the table below.

## Logs and troubleshooting

Open the faint dot at the top-right of a chat → **Diagnostics** → **Developer logs** — copy or share the
text right there, no logcat needed. Or pull the file:

```bash
adb shell run-as ai.nousresearch.hermes.mobile cat files/hermes_mod.log
```

Lines are prefixed `I/tts:`. These are the ones that matter:

| Symptom | Line in Developer logs | Meaning |
| --- | --- | --- |
| Tap does nothing, no spinner | no `tts tap textLen=` at all | mod not injected / wrong APK installed — or a build before **1.5.7**, where the Speak button was created disabled (`enabled=false`) and taps never fired; install 1.5.7+ |
| Spinner, then "Audio unavailable" | `bridge http 401` | server gated the route — see the auth table above |
| Same, route missing | `bridge http 404` | server build has no `/api/audio/speak` |
| Same, other 4xx/5xx | `bridge http 500` (etc.) | provider failed server-side; check `hermes` logs |
| `bridge threw java.net.ConnectException` | `bridge threw java.net.ConnectException: failed to connect to /<ip>:<port>` | wrong host/port, or phone not on that network |
| `bridge threw java.net.UnknownHostException` | `bridge threw java.net.UnknownHostException: Unable to resolve host "<name>"` | use the IP, or fix DNS on the phone |
| `bridge threw java.net.SocketTimeoutException` | `bridge threw java.net.SocketTimeoutException: timeout` | read timeout (45 s) hit — slow provider |
| Wrong server used | `endpoint=<configured> tokenLen=<n> cookies=<n>` | the configured endpoint is not your server → edit the saved instance (host is redacted in logs; check the app's saved server entry) |
| No saved instance | `endpoint lookup failed: …` | app has no server entry; add one in the app (the shipped `FALLBACK_BASE` is empty) |
| Audio plays, nothing in Music | `save failed: …` | MediaStore insert failed (permissions / storage) |
| Plays but silent | `bridge ok audio/ogg 5108` then `play error what=1 extra=-1004` | decoder refused the bytes (truncated or wrong mime) |
| Tap says "Audio stopped", nothing plays | no `play ` line after `bridge ok` | stale state; reopen the chat (fixed in mod 1.5.3) |
| Install fails `INSTALL_FAILED_OLDER_SDK` | — | phone below Android 10 |
| Install fails `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | — | different signing key; uninstall first (wipes app data) |

## Updating and signing

In-place updates need the same key that signed the installed app, or Android refuses. Keep your own
keystore (outside git) and its password somewhere safe and reuse it for every build via
`HERMES_KEYSTORE` / `HERMES_KS_PASS`; losing it means every user uninstalls and loses app data. The
version lives in the `VERSION` file (read by `scripts/build_apk.sh`).

## Cost and limits

Each tap calls your TTS provider once; paid providers bill per character, and a tap that reaches the
provider bills it even if playback then fails. Clips stay on the phone in `Music/Hermes` and are never
cleaned up automatically. The on-device cache keeps at most 30 clips (`TTS_CACHE_MAX`,
`HermesModHelper.java:82`). Audio comes back in the HTTP response body (base64 `data_url`), so the mod
sends your text to your own dashboard and its provider, nowhere else.
