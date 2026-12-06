# Hermes Mobile Mod

[![Build signed APK](https://github.com/sarvesh173/hermes-mobile-mod/actions/workflows/build-apk.yml/badge.svg)](https://github.com/sarvesh173/hermes-mobile-mod/actions/workflows/build-apk.yml)

<p align="center"><img src="docs/hermes-mod-hero.svg" width="720" alt="Hermes Mobile Mod animated waveform hero"></p>

A patcher for the **Hermes** Android app that adds what the stock client leaves out: a **Speak** button on every assistant reply, a real audio player, automatic audio archiving, and AI image generation in the composer.

No root, no Xposed. The project decodes the upstream APK with apktool, applies the smali overlay, compiles a small Java overlay into `classes4.dex`, and rebuilds and signs the APK. Same package name, so it installs as Hermes — not beside it.

> Unofficial. Not affiliated with or endorsed by Nous Research. You need your own copy of the Hermes Android app; this repo ships the patch, not the app. The full decompiled reference tree and full smali patch files are kept in a **private** build mirror because the Android app's decompiled code is not covered by the upstream MIT licence (see `NOTICE.md`).

## Download

Latest signed build: [Latest Build](https://github.com/sarvesh173/hermes-mobile-mod/releases/tag/latest-build) — `hermes-mobile-mod-v1.9.2.apk` (109 MB, `versionName 1.9.2`, `minSdk 29`).

Rolling build: [Latest Build](https://github.com/sarvesh173/hermes-mobile-mod/releases/tag/latest-build).

## Features

| Feature | What it does |
| --- | --- |
| **Speak, per message** | A speaker icon sits next to **Copy** under each assistant reply. One tap sends that reply's text to your Hermes server (`POST /api/audio/speak`), plays the returned audio, and a second tap stops it. The same reply plays from cache on later taps. |
| **Compact waveform player** | A ChatGPT-style bar at the top of the chat: play/pause, RMS waveform, elapsed / total time, a speed pill (1x → 1.25x → 1.5x → 1.75x → 2x), and stop. Tap anywhere on the waveform to seek. |
| **Background auto-download** | On by default. When an assistant reply appears, its audio is fetched in the background and written to `Music/Hermes`, so the Speak tap is instant and the clip is already in your music library. One TTS request per reply — see [Cost](#cost-and-limits). |
| **MediaStore save** | Audio is published as `Music/Hermes/hermes_speak_<epoch>.ogg` (or `.wav` / `.m4a`, following the server's mime type) through MediaStore. No storage permission on Android 10+. |
| **AI image generation** | **Create image** in the composer toolbar opens a prompt dialog: Flux Square 1024×1024, Portrait 768×1024, Landscape 1024×768, or AI Horde SDXL. The phone calls Pollinations' Flux API, falls back to AI Horde, and gives you a live preview, **Save to Pictures/Hermes**, and **Share**. |
| **Diagnostics** | The faint dot at the top-right of a chat opens **Developer logs** and **TTS diagnostics**, readable and shareable in-app — no logcat required. |

Playback state, cache, and preferences live in the mod, not in the app: a SHA-256 keyed cache of the last 30 clips under the app's cache dir, and auto-download state in `hermes_mod_state` SharedPreferences.

## How it works

```
upstream APK
     │  apktool d
     ▼
smali_out/  ── five smali hooks ──────┐
     │                                 │
     │  apktool b                      │
     ▼                                 │
unsigned.apk                           │
     │                                 │
     │   hermes_mod/src/*.java         │
     │   javac (android.jar + stubs)   │
     │   d8 --min-api 28               │
     ▼                                 ▼
classes4.dex ─────── injected into the APK
     │
     ▼
zipalign -p 4  →  apksigner  →  signed APK
```

The app has three dex files; the overlay is added as a fourth. Nothing is patched at runtime and no framework is required.

**Smali hooks** (all in `smali_out/`):

| File | Injection |
| --- | --- |
| `smali/ai/nousresearch/hermes/mobile/HermesMobileApplication.smali` | `HermesBridge.init(this)` after the app's service graph is built |
| `smali_classes2/jda.smali` | assistant message action row → `HermesBridge.renderSpeakButton(msg, composer)` |
| `smali_classes2/qm2.smali` | composer toolbar → `HermesBridge.renderImageGenButton(composer)` |
| `smali_classes2/vlh.smali`, `smali_classes2/w2i.smali` | capture the chat controller's `(instanceId, profileId)` pair |

**Overlay sources** (`hermes_mod/src/`):

| Class | Role |
| --- | --- |
| `HermesBridge` | endpoint lookup, HTTP to `/api/audio/speak`, button rendering, action dispatch |
| `HermesModHelper` | player UI, waveform decode, cache, MediaStore writes, image generation |
| `HermesModAction` | one-method callback implementing the app's obfuscated action interface |
| `hermesmod.ModState` | auto-download preference |
| `HermesLog` | rotating 200 KB file log at `files/hermes_mod.log` |

`hermes_mod/stubs/` exists only so `javac` can compile against obfuscated app types (`vi2`, `je3`, `c80`, `psc`, …). **Stubs are never packaged.** A stub that shadows a real app class will crash the app at runtime — this has bitten the project before. Only `hermes_mod/src` goes into `classes4.dex`.

The overlay lives in the default package (plus `hermesmod` and `ai.nousresearch...`) so smali can call it without rewriting package names. Class and method names come from one pinned app version; an upstream update will move them and the hooks must be re-applied.

## Build

### GitHub Actions

Push to `main` or `master`, or run the workflow manually:

**Actions → Build Signed Hermes Mod APK → Run workflow**

`.github/workflows/build-apk.yml` checks out the repo, sets up Temurin JDK 17, runs `scripts/build_apk.sh`, uploads the APK as a build artifact (30 days), and publishes releases (`latest-build` on branch pushes, `v*` tags for versioned releases). Signing, secret use, and publishing are skipped on `pull_request` builds (those steps are gated off); release publishing only runs on `push` / tags.

### Local

Requirements:

- JDK 17 (`javac`, `keytool`)
- Android SDK with a platform (`android.jar`) and build-tools (`d8`, `zipalign`, `apksigner`, `aapt2`)
- Python 3, `curl`, bash
- Network on first run (the script downloads apktool 3.0.3)

```bash
git clone https://github.com/sarvesh173/hermes-mobile-mod.git
cd hermes-mobile-mod

export ANDROID_SDK_ROOT="$HOME/Android/Sdk"   # or ANDROID_HOME
./scripts/build_apk.sh
```

The script:

1. compiles the stubs against `android.jar`, then the overlay against stubs + `android.jar`;
2. dexes the overlay with `d8 --min-api 28`;
3. rebuilds `smali_out/` with apktool;
4. patches `versionName` inside the binary manifest (same-length UTF-16 replacement — it asserts exactly one match);
5. replaces any existing `classes4.dex` and injects the new one;
6. zipaligns at 4 bytes and signs when `HERMES_KEYSTORE` + `HERMES_KS_PASS` are set (otherwise writes an unsigned APK).

Output: `build/hermes-mobile-mod-v50-signed.apk` (the output filename is fixed in the script; change it there if you fork). The script ends with `aapt2 dump badging`, `apksigner verify --print-certs`, and `ls -lh` so you can see exactly what you built.

**Building for another app version:** decode your APK yourself into `smali_out/`, re-apply the hooks above (obfuscated names will differ), and update the version string replacement in `scripts/build_apk.sh`. The patcher is version-pinned by design — there is no stable interface to hook.

## Install

Android 10 or newer (`minSdk 29`). USB debugging on, `adb` on your PATH.

```bash
adb install -r build/hermes-mobile-mod-v50-signed.apk
```

Or use the helper, which validates the APK, picks the single attached device (or honours `ANDROID_SERIAL`), and explains the two common failures:

```bash
scripts/install.sh build/hermes-mobile-mod-v50-signed.apk
scripts/install.sh v7-42          # download a release asset via gh
scripts/install.sh                # newest build/*-signed.apk
```

The stock Hermes app is signed by its vendor; this mod is self-signed. Android will refuse to install over it (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Uninstall the stock app first — **that wipes its local data** — then install. Later mod builds signed with the same key upgrade in place with `-r`.

First launch: open a chat. The Speak icon should appear under an assistant reply and **Create image** in the composer. If neither is there, you are running the stock APK, not this build.

## Point it at your Hermes server

There is no server URL to type into the mod. It reads the base URL and credential from the app's own saved server list, so configure the app exactly as you would for chat.

1. **Add your server in the app** (the same base URL you use for the dashboard/chat), and make sure the instance is enabled.
2. **Open a chat.** The controller hands the mod its profile id; the mod falls back to `profile=default`.
3. The mod calls:

   ```http
   POST <base>/api/audio/speak?profile=<profile>
   Content-Type: application/json
   Authorization: Bearer <MOBILE_TTS_KEY>
   X-Hermes-Session-Token: <credential from the app's instance store>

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
     -H "Authorization: Bearer $TTS_KEY" \
     -d '{"text":"hello"}'
   ```

   | Code | Meaning |
   | --- | --- |
   | `200` | route reachable and accepted — the mod will work |
   | `401` | dashboard auth rejected the request; the route is gated or the bearer key is wrong |
   | `404` | this server build has no `/api/audio/speak` |
   | `000` | nothing listening: wrong host/port, or bound to another interface |

   `TTS_KEY` is the shared key your server expects (`HERMES_MOBILE_TTS_KEY` for the `mobile_tts` plugin).

Current Hermes releases gate `/api/audio/*` behind dashboard auth. The mod sends a bearer key that the small `mobile_tts` dashboard plugin verifies (`HERMES_MOBILE_TTS_KEY`); that plugin is **not bundled in this repo**. Without either the plugin or a server build that exposes the route, Speak returns `Audio unavailable: bridge http 401` and no audio is produced — there is no client-side setting that fixes it. This is the main setup failure; the client is honest about it instead of pretending to work.

Use HTTPS, or a private network such as Tailscale. The audio and the reply text go to your own server and whichever TTS provider it is configured with — nowhere else.

## Security

Read this before you publish a fork or hand someone an APK.

- **No signing key or password is committed.** `keystore/hermesmod.jks` is not in this repo (it is gitignored); `scripts/build_apk.sh` reads `HERMES_KEYSTORE` / `HERMES_KS_PASS` / `HERMES_KEY_PASS` from the environment and writes an unsigned APK when they are absent. Generate your own key before distributing anything, keep it and its password out of git, and sign every release with it:

  ```bash
  keytool -genkeypair -v -keystore my-release.jks -alias hermesmod \
    -keyalg RSA -keysize 2048 -validity 10000
  ```

  Losing that key means every user must uninstall (and lose app data) to update. In CI, store it as a base64 secret and decode it in the workflow instead of committing it.

- **The bearer key is a build input, not a source constant.** `hermes_mod/src/HermesBridge.java` reads `BuildConfig.MOBILE_TTS_KEY`, and `scripts/build_apk.sh` generates that class from the `HERMES_MOBILE_TTS_KEY` environment variable (empty default). Nothing is committed. Still: anything compiled into an APK is extractable, so treat the key as a shared secret between your phone and your own server, and never reuse your dashboard password or a provider API key here.

- **Check the fallback host.** `FALLBACK_BASE` in the same file ships empty (`""`). Leave it empty unless you intend to hardcode your own host at build time — with no paired app instance, TTS fails closed with "no paired server for TTS" instead of silently calling someone else's server.

- **The mod forwards the credential the app already stores** as `X-Hermes-Session-Token`. It adds no Android permissions, but it does write audio to `Music/Hermes` and generated images to `Pictures/Hermes` through MediaStore. A patched app holding your session token deserves the same care as the real one: install only APKs you built or downloaded from this repo's Releases, and prefer a private network over plain HTTP.

- **Diagnostics are redacted, but redact again before sharing.** Logs no longer print the resolved endpoint host, session token, or bearer key. Connection-failure exception text can still include the host/IP, so redact logs before posting them publicly.

## Exact save locations

- Downloaded/played audio (persistent, survives in-place updates): `<app files>/tts_cache/<sha256>.<ext>` plus waveform sidecar `<sha256>.wave`. On device: `/data/data/ai.nousresearch.hermes.mobile/files/tts_cache/...` (app-private; any future version of this app reads it back).
- Playback is fully offline: the clip is read from app-private storage, so it works with no network after the first download.
- Public copy (visible in any music player): `/storage/emulated/0/Music/Hermes/hermes_speak_<millis>.<ext>` via MediaStore (`RELATIVE_PATH=Music/Hermes`). No storage permission is needed on Android 10+ for either path.

## Cost and limits

- **Auto-download is on by default.** Every assistant reply with text triggers one TTS request, whether or not you tap Speak. On a paid TTS provider that bills per character, a long chat bills every reply. There is no in-app toggle yet (the preference exists in `ModState`, the UI does not). Disable it by editing `ModState.autoDownload`'s default and rebuilding, or wait for the roadmap item.
- Audio clips stay in `Music/Hermes` and are never cleaned up. The on-device cache keeps the 30 most recent (`TTS_CACHE_MAX`).
- Image generation sends your prompt to Pollinations, then AI Horde on failure. Those are third-party services with their own terms and retention; do not put private material in a prompt.
- The patcher is pinned to one upstream app version. App updates will break the hooks until they are re-applied; there is no auto-update and no promise that a new Hermes release still has the same class names.

## Roadmap

- [ ] Bundle the server side: `mobile_tts` dashboard plugin and a reference `config.yaml`, so Speak works on a current Hermes without patching the auth allowlist.
- [ ] Remove the hardcoded bearer key and fallback host; read them from build properties / an in-app setting.
- [ ] Auto-download toggle in the UI, plus cost guards: Wi-Fi only, skip very long replies, per-chat off switch.
- [ ] Provider-agnostic image generation and an optional server-side proxy so prompts need not go to third parties.
- [ ] Rebase tooling: a script that reports which hook sites moved after an upstream update.
- [ ] Playback polish: lock-screen/media-session controls, resume position, delete-from-player.
- [ ] CI checks for hook presence and a published SHA-256 for every release asset.

## License

MIT for the mod's own code — the Java overlay, build scripts, and docs. The smali tree is a patched decode of the upstream app and is not relicensed here.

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
- **Apktool** — iBotPeaches and contributors, for making smali rebuilding bearable.
- **smali / baksmali** — JesusFreke and contributors.
- **Android build tools** — `d8`, `zipalign`, `apksigner`, `aapt2` from the Android SDK.
- **Pollinations** — Flux image generation.
- **AI Horde** — free SDXL fallback.
- **AndroidX Core** — `FileProvider` for sharing generated images.

Built by the Hermes Mobile Mod contributors, with bugs found by everyone who sideloaded a build and sent back a log.
