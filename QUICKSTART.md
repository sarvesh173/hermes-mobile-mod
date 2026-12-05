# Hermes Mobile mod — quickstart

1. **Prereqs:** Android 10+ phone with USB debugging on, `adb` (+ `gh` for the download) on your machine, and a Hermes host the phone can reach (LAN or Tailscale).
2. **Get the APK:** download the newest `*-signed.apk` from the repo's Releases page, or let the script fetch a tag: `scripts/install.sh v7-36`.
3. **Install:** `scripts/install.sh path/to/hermes-mobile-mod-*-signed.apk` — a local path or a release tag both work.
4. **Open** the Hermes app and open a chat.
5. **Tap Speak** under an assistant reply; tap again to stop. A second tap on the same reply reuses the cached audio.
6. **Audio lands in** `Music/Hermes/hermes_speak_<time>.ogg`.
7. **Trouble?** `adb logcat -s HermesBridge` — `bridge http 4xx` = server/auth, `bridge threw` = network, `save failed:` = MediaStore write, `endpoint lookup failed` = instance store unreadable.
