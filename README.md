# Hermes Mobile Mod

[![Build signed APK](https://github.com/sarvesh173/hermes-mobile-mod/actions/workflows/build-apk.yml/badge.svg)](https://github.com/sarvesh173/hermes-mobile-mod/actions/workflows/build-apk.yml)

<p align="center"><img src="docs/hermes-mod-hero.svg" width="720" alt="Hermes Mobile Mod animated waveform hero"></p>

A patcher for the **Hermes** Android app that adds a **Speak** button on assistant replies, an audio player, automatic audio archiving, and AI image generation in the composer.

No root, no Xposed. The project decodes your copy of the upstream APK with apktool, applies a smali overlay, compiles a Java overlay into `classes4.dex`, and rebuilds the APK — signing it when a keystore is supplied. Same package name, so it installs as Hermes, not beside it.

> Unofficial. Not affiliated with or endorsed by Nous Research. You need your own copy of the Hermes Android app; this repo ships the patch, not the app. The full decompiled reference tree and full smali patch files are kept in a **private** build mirror because the Android app's decompiled code is not covered by the upstream MIT licence (see `NOTICE.md`).

## Download

Latest signed build: [Latest Build](https://github.com/sarvesh173/hermes-mobile-mod/releases/tag/latest-build) — `hermes-mobile-mod-latest.apk` from the rolling release.

## Features

| Feature | What it does |
| --- | --- |
| **Speak, per message** | A Speak action appears under each assistant reply. One tap sends that reply's text to your Hermes server (`POST /api/audio/speak`), plays the returned audio, and a second tap stops it. The same reply replays from cache on later taps. |
| **Waveform player** | A compact bar at the top of the chat during playback: play/pause, waveform, elapsed / total time, a speed control (1x → 1.25x → 1.5x → 1.75x → 2x), and stop. Tap anywhere on the waveform to seek. |
| **Background auto-download** | On by default (turn it off in [Settings](#settings)). When a streamed assistant reply completes, its audio is fetched in the background and written to the cache and to `Music/Hermes`, so the Speak tap is instant and the clip is already in your music library. One TTS request per completed reply — see [Cost](#cost-and-limits). |
| **MediaStore save** | Audio is published as `Music/Hermes/hermes_speak_<millis>.<ext>` through MediaStore, with the extension and mime type matched to the returned audio. No storage permission on Android 10+. |
| **AI image generation** | **Create image** in the composer toolbar opens a prompt dialog: Flux Square 1024×1024, Portrait 768×1024, Landscape 1024×768, or AI Horde SDXL. Flux modes call Pollinations' Flux API and fall back to AI Horde on failure. The result is previewed in the dialog, with **Save** (to `Pictures/Hermes`) and **Share** actions. |
| **Diagnostics** | A diagnostics button in the chat screen opens **Developer logs** and **TTS diagnostics**, readable and shareable in-app — no logcat required. |

The mod keeps its own playback state, cache, and preferences: a SHA-256-keyed cache under `files/tts_cache` (see [Exact save locations](#exact-save-locations)), and the auto-download preference in the `hermes_mod_state` SharedPreferences.

## How it works

1. Decode the base APK (`BASE_APK`) with apktool into `smali_out/`.
2. Copy the smali overlay from `SOURCE_PATCHES_DIR` (default: `smali_patches/`) into `smali_out/`.
3. Compile the stubs against `android.jar`, then compile `hermes_mod/src/` plus a generated `BuildConfig` (the TTS key, from the environment) against the stubs and `android.jar`; dex the overlay with `d8 --min-api 28`.
4. Rebuild with apktool, patch `versionName` from the `VERSION` file (same-length UTF-16 replacement; the script asserts exactly one match), and inject the result as `classes4.dex`.
5. `zipalign -p -f 4`, then sign with `apksigner` when a keystore and password are supplied; otherwise write an unsigned APK. The script verifies afterwards that the manifest `versionName` matches `VERSION`.

The app has three dex files; the overlay is added as a fourth. Nothing is patched at runtime and no framework is required.

**Overlay entry points** (called from the smali overlay; the overlay files themselves are not redistributed in this repo — see `NOTICE.md`):

| Entry point | Role |
| --- | --- |
| `HermesBridge.init(app)` | Initializes mod state, the helper, and the file log |
| `HermesBridge.renderSpeakButton(msg, composer)` | Adds **Speak** to the assistant message action row |
| `HermesBridge.renderImageGenButton(composer)` | Adds **Create image** to the composer toolbar |
| `HermesBridge.captureProfile(profile)` | Records the chat profile used in TTS requests |
| `HermesBridge.onReplyComplete(messages)` | Background auto-download for completed streamed replies |
| `HermesBridge.showLogs()` | Opens the diagnostics dialogs |

**Overlay sources** (`hermes_mod/src/`):

| Class | Role |
| --- | --- |
| `HermesBridge` | endpoint lookup, HTTP to `/api/audio/speak`, button rendering, action dispatch |
| `HermesModHelper` | player UI, waveform decode, cache, MediaStore writes, image generation |
| `HermesModAction` | one-method callback implementing the app's obfuscated action interface |
| `HermesSettings` / `HermesAutoDownloadToggle` | callbacks for the mod's auto-download row in the per-chat settings sheet |
| `hermesmod.ModState` | auto-download preference (`hermes_mod_state` SharedPreferences) |
| `HermesLog` | file log at `files/hermes_mod.log`, reset once it exceeds 200 KB |

`hermes_mod/stubs/` contains compile-time stubs for obfuscated app types so `javac` can build the overlay. **Stubs are never packaged.** Only `hermes_mod/src` (plus the generated `BuildConfig`) is dexed into `classes4.dex`; a stub must never shadow a real app class.

The overlay lives in the default package (plus `hermesmod` and `ai.nousresearch.hermes.mobile`) so the smali overlay can call it directly. Entry-point names are pinned to one upstream app version; an upstream update requires re-applying the overlay.

## Build

### GitHub Actions

Push to `main`, push a `v*` tag, or run the workflow manually (**Actions → Build Hermes Mod APK → Run workflow**).

`.github/workflows/build-apk.yml` checks out the repo, sets up Temurin JDK 17, fetches the base APK and smali overlay from the private mirror, runs `scripts/build_apk.sh`, and uploads the APK as a build artifact (30 days). Branch pushes publish the rolling `latest-build` release; `v*` tags publish versioned releases. Steps that need secrets (keystore, base APK, release publishing) are skipped on `pull_request` builds.

### Local

Requirements:

- JDK with `javac` and `keytool` (CI uses Temurin 17)
- Android SDK with a platform (`android.jar`) and build-tools (`d8`, `zipalign`, `apksigner`, `aapt2`)
- Python 3, `curl`, bash
- A copy of the Hermes Mobile APK (`ai.nousresearch.hermes.mobile`)
- Network on first run (the script downloads apktool 3.0.3 if `APKTOOL_JAR` is not set)

```bash
git clone https://github.com/sarvesh173/hermes-mobile-mod.git
cd hermes-mobile-mod

export ANDROID_SDK_ROOT="$HOME/Android/Sdk"   # or ANDROID_HOME
export BASE_APK=/path/to/hermes-mobile.apk
# the app's saved server entry supplies the credential at runtime
./scripts/build_apk.sh
```

Output: `build/hermes-mobile-mod-<VERSION>-signed.apk` when a keystore and password are supplied (`HERMES_KEYSTORE` + `HERMES_KS_PASS`), otherwise `build/hermes-mobile-mod-<VERSION>-unsigned.apk`. `<VERSION>` is read from the `VERSION` file and must be exactly 5 characters (for example `1.9.4`).

**Building for another app version:** decode your APK yourself, point `SOURCE_PATCHES_DIR` at an overlay re-applied to that version's obfuscated names, and keep `VERSION` at 5 characters. The patcher is version-pinned by design — there is no stable interface to hook.

## Install

Android 10 or newer. USB debugging on, `adb` on your PATH.

```bash
adb install -r build/hermes-mobile-mod-<VERSION>-signed.apk
```

Or use the helper, which validates the APK, picks the single attached device (or honours `ANDROID_SERIAL`), and explains the two common failures:

```bash
scripts/install.sh build/hermes-mobile-mod-<VERSION>-signed.apk
HERMES_MOD_REPO=sarvesh173/hermes-mobile-mod scripts/install.sh <release-tag>
scripts/install.sh   # newest build/*-signed.apk
```

A release tag requires `HERMES_MOD_REPO` and `gh`. The stock Hermes app is signed by its vendor; this mod is self-signed. Android will refuse to install over it (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Uninstall the stock app first — **that wipes its local data** — then install. Later mod builds signed with the same key upgrade in place with `-r`.

First launch: open a chat. The Speak action should appear under an assistant reply and **Create image** in the composer. If neither is there, you are running the stock APK, not this build.

## Point it at your Hermes server

There is no server URL to type into the mod. It reads the base URL and credential from the app's own saved server list, so configure the app exactly as you would for chat.

1. **Add your server in the app** (the same base URL you use for the dashboard/chat), and make sure the instance is enabled.
2. **Open a chat.** The controller hands the mod its profile id; the mod falls back to `profile=default`.
3. The mod calls:

   ```http
   POST <base>/api/audio/speak?profile=<profile>
   Content-Type: application/json
   Authorization: Bearer <build-time TTS key>
   X-Hermes-Session-Token: <credential from the app's saved instance, if present>

   {"text": "..."}
   ```

   and expects `200` with:

   ```json
   {"data_url": "data:audio/ogg;base64,....", "mime_type": "audio/ogg"}
   ```

   Connect timeout is 8 s, read timeout 180 s.

4. **Verify the route before blaming the phone:**

   ```bash
   curl -sS -o /dev/null -w '%{http_code}\n' \
     -X POST 'https://<your-host>/api/audio/speak?profile=default' \
     -H 'Content-Type: application/json' \
     -d '{"text":"<text>"}'
   ```

   | Code | Meaning |
   | --- | --- |
   | `200` | route reachable and accepted |
   | `401` | request not accepted (authentication required or rejected) |
   | `404` | this server build has no `/api/audio/speak` |
   | `000` | nothing listening: wrong host/port, or bound to another interface |

`TTS_KEY` is the shared key your server expects (`the app session credential` for the `mobile_tts` plugin).

The mod sends two credentials: the build-time TTS key as a bearer token, and the session credential stored by the app, when present. If the server requires dashboard authentication that neither credential satisfies, or does not expose `/api/audio/speak`, Speak shows **Audio unavailable** (`bridge http 401` or `404`) and no audio is produced. There is no client-side setting that changes this.

Use HTTPS, or a private network such as Tailscale. The audio and the reply text go to your own server and its configured TTS provider.

## Settings

The mod has no separate settings screen. Its options live in the app's per-chat settings sheet and in the playback bar.

| Setting | Where | Default | Effect |
| --- | --- | --- | --- |
| Auto-download audio (mod-added row) | Per-chat settings sheet | On | When on, completed streamed assistant replies are fetched in the background and saved to the cache and `Music/Hermes`. When off, audio is fetched only when you tap **Speak** (cached clips still play offline). |
| Playback speed | Player bar | 1x | Cycles 1x → 1.25x → 1.5x → 1.75x → 2x for the current playback. Not saved. |

The auto-download choice is saved in the `hermes_mod_state` SharedPreferences and restored on launch; tapping the row shows a confirmation toast ("Auto-download on/off"). The server used for TTS is the app's saved server instance (see above), not a mod setting.

## Security

Read this before you publish a fork or hand someone an APK.

- **No signing key or password is committed.** `keystore/hermesmod.jks` is not in this repo (it is gitignored); `scripts/build_apk.sh` reads `HERMES_KEYSTORE` / `HERMES_KS_PASS` / `HERMES_KEY_PASS` from the environment and writes an unsigned APK when they are absent. Generate your own key before distributing anything, keep it and its password out of git, and sign every release with it:

  ```bash
  keytool -genkeypair -v -keystore my-release.jks -alias hermesmod \
    -keyalg RSA -keysize 2048 -validity 10000
  ```

  Losing that key means every user must uninstall (and lose app data) to update. In CI, store it as a base64 secret and decode it in the workflow instead of committing it.

- **The bearer key is a build input, not a source constant.** `hermes_mod/src/HermesBridge.java` reads `BuildConfig.MOBILE_TTS_KEY`, and `scripts/build_apk.sh` generates that class from the `the app session credential` environment variable (empty default). Nothing is committed. Still: anything compiled into an APK is extractable, so treat the key as a shared secret between your phone and your own server, and never reuse your dashboard password or a provider API key here.

- **Check the fallback host.** `FALLBACK_BASE` in the same file ships empty (`""`). Leave it empty unless you intend to hardcode your own host at build time — with no paired app instance, TTS fails closed with "no paired server for TTS" instead of silently calling someone else's server.

- **The mod forwards the credential the app already stores** as `X-Hermes-Session-Token`. It adds no Android permissions, but it does write audio to `Music/Hermes` and generated images to `Pictures/Hermes` through MediaStore. A patched app holding your session token deserves the same care as the real one: install only APKs you built or downloaded from this repo's Releases, and prefer a private network over plain HTTP.

- **Diagnostics are redacted, but redact again before sharing.** Logs no longer print the resolved endpoint host, session token, or bearer key. Connection-failure exception text can still include the host/IP, so redact logs before posting them publicly.

## Exact save locations

- Downloaded/played audio (persistent, survives in-place updates): `<app files>/tts_cache/<sha256>.<ext>` plus waveform sidecar `<sha256>.wave`. On device: `/data/data/ai.nousresearch.hermes.mobile/files/tts_cache/...` (app-private). Clips stored by older builds in the legacy cache directory are still found.
- Playback is fully offline: the clip is read from app-private storage, so it works with no network after the first download.
- Public copy (visible in any music player): `/storage/emulated/0/Music/Hermes/hermes_speak_<millis>.<ext>` via MediaStore (`RELATIVE_PATH=Music/Hermes`). No storage permission is needed on Android 10+ for either path.

## Cost and limits

- **Auto-download is on by default.** Each completed streamed assistant reply triggers one TTS request (deduplicated, and skipped when the clip is already cached), whether or not you tap Speak. On a paid TTS provider that bills per character, a long chat bills every reply. Turn it off in [Settings](#settings), or rebuild with `ModState.autoDownload` defaulting to off. Reply text sent for speech is trimmed to 3,500 characters.
- Audio clips stay in `Music/Hermes` and are never cleaned up. The on-device cache keeps at most 30 files (`TTS_CACHE_MAX`, including waveform sidecars) and evicts the oldest first.
- Image generation sends your prompt to Pollinations or AI Horde depending on the selected mode (Flux modes fall back to AI Horde on failure). Those are third-party services with their own terms and retention; do not put private material in a prompt.
- The patcher is pinned to one upstream app version. App updates will break the hooks until they are re-applied; there is no auto-update and no promise that a new Hermes release still has the same class names.

## Roadmap

- [ ] Bundle the server side: `mobile_tts` dashboard plugin and a reference `config.yaml`, so Speak works on a current Hermes without patching the auth allowlist.
- [ ] In-app settings for the TTS key and fallback host (currently build-time only).
- [ ] Cost guards for auto-download: Wi-Fi only, skip very long replies, per-chat off switch (the on/off row itself is in Settings).
- [ ] Provider-agnostic image generation and an optional server-side proxy so prompts need not go to third parties.
- [ ] Rebase tooling: a script that reports which hook sites moved after an upstream update.
- [ ] Playback polish: lock-screen/media-session controls, resume position, delete-from-player.
- [ ] CI checks for hook presence and a published SHA-256 for every release asset.

## License

MIT for the mod's own code — the Java overlay, build scripts, and documentation in this repository. The upstream app is not covered by this licence (see `NOTICE.md`).

```
MIT License

Copyright (c) 2026 Hermes Mobile Mod contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

The Hermes app itself is **not** covered by this license and remains the property of its authors. This repository patches an APK you already have; do not redistribute the upstream app.

## Credits

- **Hermes / Hermes Agent** — [Nous Research](https://nousresearch.com). The app this patches; the upstream Hermes Agent project is MIT licensed ([LICENSE](https://github.com/NousResearch/hermes-agent/blob/main/LICENSE)). No affiliation.
- **Apktool** — iBotPeaches and contributors.
- **smali / baksmali** — JesusFreke and contributors.
- **Android build tools** — `d8`, `zipalign`, `apksigner`, `aapt2` from the Android SDK.
- **Pollinations** — Flux image generation.
- **AI Horde** — free SDXL fallback.
- **AndroidX Core** — `FileProvider` for sharing generated images.

Built by the Hermes Mobile Mod contributors.
