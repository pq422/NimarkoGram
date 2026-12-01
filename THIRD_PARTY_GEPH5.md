# Geph5 third-party engine

NimarkoGram packages the `armeabi-v7a` Geph5 executable extracted from the following public release:

- Project: https://github.com/surena-prog/arena-vpn2
- Release APK: https://github.com/surena-prog/arena-vpn2/releases/download/arena-build-5d5fa67-45798844265-1/Arena-armeabi-v7a-release.apk
- Extracted path: `lib/armeabi-v7a/libgeph5.so`
- Local file: `TMessagesProj/jni/armeabi-v7a/libgeph5.so`
- SHA-256: `deed591f4a0f898e21856f0e58add984c84ff5b286ff8730c27d0f5a946db24b`

The launcher follows Arena's published `GephRelaySession.kt` contract: it starts the executable with `--socks5-listen`, `--state-dir`, `--region`, and `--country-hint`, and passes the account secret through `ARENA_GEPH5_SECRET` rather than the process command line.

This integration is intentionally limited to account-code storage, engine start/stop, and a local SOCKS5 listener on `127.0.0.1:20850`. Telegram proxy settings are not changed automatically.
