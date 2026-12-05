# Security policy

## Reporting a vulnerability

Please report security issues privately instead of opening a public issue:

- Use GitHub's **Report a vulnerability** button (Security tab → Advisories), or
- email the maintainer via the GitHub profile linked from this repository.

Do not include live bearer keys, session tokens, signing passwords, or private server addresses in a report.

## What is NOT committed

This repository contains no signing keystore, no keystore password, and no TTS bearer key. Those are build-time inputs:

- Signing: `HERMES_KEYSTORE`, `HERMES_KS_PASS`, `HERMES_KEY_PASS` (GitHub secrets / env vars). Without them the build writes an unsigned APK.
- TTS: `HERMES_MOBILE_TTS_KEY` is compiled into `BuildConfig` at build time. Anything compiled into an APK is extractable — treat it as a shared secret scoped to `/api/audio/speak` only, rotate it if a build is shared beyond your own devices, and never reuse a dashboard password or provider API key here.

## Threat model (short)

- The upstream Hermes Mobile app is patched, not redistributed. Its decompiled code is not covered by the upstream MIT licence and is kept in a private mirror (see `NOTICE.md`).
- Release APKs are signed with the maintainer's private key. If you fork, generate your own keystore — in-place updates require the *same* signing key.
- Diagnostics logs redact the endpoint host, session token, and bearer key, but connection-exception text can still contain a host/IP. Redact logs before sharing them publicly.
- Text-to-speech goes to the server configured in the app. Image prompts go to Pollinations, then AI Horde on fallback — do not put private material in prompts.
