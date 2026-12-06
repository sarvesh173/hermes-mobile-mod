# Hermes Mobile mod — quickstart

1. **Prerequisites:** Android 10+ phone with USB debugging on, `adb` on your computer, and a Hermes server reachable from the phone with a TTS provider configured (see `USER.md`, "Server requirements").
2. **Get the APK:** download the newest `*-signed.apk` from the repo's Releases page, or build locally (see `README.md`, "Build").
3. **Install:** `scripts/install.sh path/to/hermes-mobile-mod-<version>-signed.apk`. If this fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, uninstall the stock Hermes app first (different signing key; this deletes its local data), then retry.
4. **Open** the Hermes app, make sure your server is added in the app, and open a chat.
5. **Tap Speak** under an assistant reply; tap it again to stop. In the playback bar you can pause/resume, tap the waveform to seek, change speed, and stop. Replays of the same reply use the cached audio.
6. **Files:** downloaded audio is published to `Music/Hermes/hermes_speak_<millis>.<ext>`; a cached copy is kept in the app's `files/tts_cache` for offline replay.
7. **Settings:** background auto-download is on by default. To change it, open the per-chat settings sheet and use the mod's auto-download row.
8. **Trouble?** Open **Diagnostics → Developer logs** in the app. `bridge http 4xx` = server/auth, `bridge threw` = network, `save failed:` = MediaStore write. Full table in `USER.md`.
