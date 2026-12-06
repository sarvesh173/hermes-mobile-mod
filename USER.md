# Hermes Mobile mod — install and use

A patched build of the Hermes Android app. It adds a **Speak** action under assistant replies, a playback bar, background audio archiving, and image generation in the composer. Speech audio is produced by the TTS provider configured on your Hermes server: the mod sends reply text to `POST /api/audio/speak` on the server configured in the app and plays the returned audio.

## Prerequisites

| Item | Requirement |
| --- | --- |
| Server | Hermes dashboard reachable from the phone, on the same base URL you chat through |
| TTS | A provider configured on the server (test it on the server first) |
| Auth | The server must accept the mod's request — see "Server requirements" below |
| Phone | Android 10 or newer |
| Computer | `adb` on `PATH`; `gh` plus `HERMES_MOD_REPO` only if you install from a release tag |
| Build | A signing keystore you keep, if you build or update the APK yourself — see "Updating and signing" |

## Server requirements

The mod calls `POST /api/audio/speak?profile=<profile>` on the app's saved server and expects a JSON response containing `data_url` and `mime_type`. It sends the build-time TTS key as a bearer token and, when present, the session credential stored by the app.

Whether a request is accepted depends on the server build: the route must exist, and the server must accept one of the credentials above. Check your server before installing:

```bash
curl -sS -o /dev/null -w '%{http_code}\n' -X POST 'https://<host>/api/audio/speak?profile=default' \
  -H 'Content-Type: application/json' -d '{"text":"<text>"}'
```

| Code | Meaning |
| --- | --- |
| `200` | Route reachable and accepted |
| `401` | Request not accepted (authentication required or rejected) |
| `404` | This server build has no `/api/audio/speak` route |
| `000` | Nothing listening: wrong host/port, or bound to another interface |

If the check fails, the fix is server-side; there is no client setting that overrides it.

## Install

Use the helper script, with a local APK path or a release tag:

```bash
scripts/install.sh path/to/hermes-mobile-mod-<version>-signed.apk
HERMES_MOD_REPO=sarvesh173/hermes-mobile-mod scripts/install.sh <release-tag>
scripts/install.sh   # newest build/*-signed.apk in the repo
```

The script checks the APK, finds the one attached device (or honours `ANDROID_SERIAL`), runs `adb install -r`, and prints the exact remedy for `INSTALL_FAILED_OLDER_SDK` and `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. A release tag requires `gh` and `HERMES_MOD_REPO`.

The stock Hermes app is signed by its vendor and this mod is self-signed, so Android refuses to install the mod over it. Uninstall the stock app first — **that wipes its local data** — then install. Later mod builds signed with the same key upgrade in place.

## Point it at your server

Nothing is hardcoded per host in the normal case: the mod reads the base URL and credential from the app's own saved server list, so **add your server in the app exactly as you do for chat** and Speak uses the same address. The profile comes from the open chat, defaulting to `profile=default`.

Build-time fallback: `FALLBACK_BASE` ships empty (`""`). Leave it empty unless you intend to hardcode your own host at build time; with no saved instance, TTS fails closed with "no paired server for TTS".

## Use

1. Open a chat and tap **Speak** under an assistant reply.
2. A spinner is shown while the server synthesizes the audio (connect timeout 8 s, read timeout 180 s).
3. Playback starts when the audio arrives, in the player bar at the top of the chat: play/pause, waveform (tap to seek), elapsed / total time, speed control, and stop. The clip is also written to `Music/Hermes/hermes_speak_<millis>.<ext>` and shows up in any music app.
4. Tap the same **Speak** again to stop. Tapping a different reply starts that reply instead.
5. `Audio unavailable` with a **Try again** action means the request failed — check the log lines in the table below.

**Create image** in the composer toolbar opens the image dialog (Flux sizes via Pollinations with AI Horde fallback, or AI Horde directly). Generated images can be previewed, saved to `Pictures/Hermes`, or shared.

Replays of a reply whose audio is already cached play from `files/tts_cache` on the device, with no network request.

## Settings

The mod has no separate settings screen. Its options are in the app's per-chat settings sheet and the playback bar:

| Setting | Where | Default | Effect |
| --- | --- | --- | --- |
| Auto-download audio (mod-added row) | Per-chat settings sheet | On | When on, completed streamed assistant replies are fetched in the background and saved to the cache and `Music/Hermes`. When off, audio is fetched only when you tap **Speak**. |
| Playback speed | Player bar | 1x | Cycles 1x → 1.25x → 1.5x → 1.75x → 2x for the current playback. Not saved. |

The auto-download choice is saved in the `hermes_mod_state` SharedPreferences. Turn auto-download off if your TTS provider bills per request or per character and you do not want background synthesis for every reply.

## Logs and troubleshooting

Open **Diagnostics** in the chat screen → **Developer logs** to read the log in-app; it can be copied or shared from there. **TTS diagnostics** shows the result of the most recent speech attempt. The log file itself is `files/hermes_mod.log` in the app's private storage. Lines are prefixed `I/tts:`. These are the ones that matter:

| Symptom | Line in Developer logs | Meaning |
| --- | --- | --- |
| Tap does nothing, no spinner | no `tts tap textLen=` line at all | The installed build does not contain the mod (for example, the stock APK is installed) |
| Spinner, then "Audio unavailable" | `bridge http 401` | The server did not accept the request (authentication) — see "Server requirements" |
| Same, route missing | `bridge http 404` | The server build has no `/api/audio/speak` route |
| Same, other 4xx/5xx | `bridge http 500` (etc.) | The server or its TTS provider failed; check the server logs |
| "Audio unavailable" | `bridge threw java.net.ConnectException: ...` | Wrong host/port, or the phone cannot reach the server |
| "Audio unavailable" | `bridge threw java.net.UnknownHostException: ...` | The saved host name cannot be resolved; check the server address in the app |
| "Audio unavailable" | `bridge threw java.net.SocketTimeoutException: ...` | The 180 s read timeout was hit; the provider is slow |
| "Audio unavailable" | `no paired server for TTS` / `endpoint lookup failed: ...` | The app has no saved server instance; add one in the app |
| Unexpected TTS requests (cost) | `auto_downloaded ...` | Background auto-download is on; turn it off in the per-chat settings sheet (mod row) |
| Audio plays, nothing in `Music/Hermes` | `save failed: ...` | The MediaStore publish failed |
| Playback fails or is silent | `bridge ok ...` followed by `play error what=... extra=...` | The returned bytes could not be decoded (truncated or unsupported format) |
| "Audio stopped" toast, nothing plays | `tap textLen=...` with no following `play ...` line | The same message was tapped while playing (tap again to stop), or playback was replaced by another tap |
| Install fails `INSTALL_FAILED_OLDER_SDK` | — | Phone is below Android 10 |
| Install fails `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | — | Different signing key; uninstall first (wipes app data) |

The endpoint host and credentials are not printed in the log (`endpoint=<configured> tokenLen=<n> cookies=<n>`); to check which server is configured, look at the saved server entry in the app. Redact logs before sharing them publicly — connection-failure exception text can still contain a host or IP.

## Updating and signing

In-place updates need the same key that signed the installed app, or Android refuses. Keep your own keystore (outside git) and its password somewhere safe and reuse it for every build via `HERMES_KEYSTORE` / `HERMES_KS_PASS`; losing it means every user uninstalls and loses app data. The version string comes from the `VERSION` file, read by `scripts/build_apk.sh`.

## Cost and limits

- Each Speak tap — and each completed streamed reply while auto-download is on — makes one request to your server's TTS provider. Paid providers bill per character, and a request that reaches the provider bills it even if playback then fails. Reply text sent for speech is trimmed to 3,500 characters.
- Clips published to `Music/Hermes` are never cleaned up automatically. The on-device cache in `files/tts_cache` keeps at most 30 files (including waveform sidecars) and evicts the oldest first.
- Audio goes to your own dashboard and its configured TTS provider, nowhere else. Image prompts, by contrast, go to Pollinations or AI Horde — do not put private material in a prompt.
