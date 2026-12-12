# Hermes Assistant

Native Android client with multi-language Voice Mode (Arabic, Turkish, English)
for a Hermes AI backend.

Hermes Assistant is a fork of the OpenClaw Assistant Android app. It keeps the
OpenClaw Gateway and HTTP backends and adds a first-class Hermes API Server
backend with streaming replies.

## Features

- **Real-time text chat.** Streamed replies over WebSocket or HTTP. Chat
  history is stored on the device.
- **Multi-language Voice Mode.** Speech input and text-to-speech with automatic
  language detection for Arabic, Turkish and English. Detection uses sentence
  vocabulary and suffixes, not only special characters. Ambiguous text is not
  forced to a language; the app then uses the Speech Language setting.
- **Session isolation via `VoiceSessionGuard`.** Every voice request carries a
  generation token. Closing Voice Mode cancels the active voice request, stops
  queued speech and waiting cues, releases audio focus and cancels recognition.
  Late callbacks from an old session cannot reach a new session. Text chat
  requests are not cancelled.

## Requirements

- JDK 17
- Android SDK, compile SDK 35, build tools 35.0.0
- Gradle wrapper (`./gradlew`); no local Gradle install is needed

## Build

```bash
# Unit tests and a debug APK for the standard flavor
./gradlew :app:testStandardDebugUnitTest :app:assembleStandardDebug

# Full flavor (adds VOICEVOX Japanese text-to-speech)
./gradlew :app:assembleFullDebug
```

Set `FIREBASE_ENABLED=false` to build without a Firebase configuration.

The APK is written to `app/build/outputs/apk/<flavor>/debug/`.

## Configure the Hermes server

Server settings are not stored in this repository. Set them on the device:

1. Start your Hermes server with the API server enabled (default port `8642`).
2. Open the app, then **Settings → Backends → Add Hermes API Server**.
3. Enter the host, for example `http://host:8642`, and the API key.
   Authentication uses `Authorization: Bearer <key>`.
4. Run the connection test.

Local build settings go in `local.properties`, which is ignored by Git:

```properties
sdk.dir=/path/to/android-sdk
# Release signing only
storeFile=/path/to/release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

## License

MIT License. See [LICENSE](LICENSE).

Third-party binaries and assets are listed in
[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
