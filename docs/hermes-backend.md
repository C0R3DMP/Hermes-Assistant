# Hermes Agent backend

WakeHermesClaw for Android can talk to a **Hermes Agent API Server**
(https://github.com/NousResearch/hermes-agent) as a first-class backend,
next to OpenClaw Gateway and OpenClaw HTTP. This page covers configuration,
the API surface the app uses, what is verified, and what is not supported.

## 1. Start the Hermes API Server

The server is opt-in and binds to `127.0.0.1:8642` by default.

```bash
export API_SERVER_ENABLED=true
export API_SERVER_KEY="$(openssl rand -hex 32)"   # required, even on loopback
export API_SERVER_PORT=8642
# Bind to the LAN/VPN so the phone can reach it:
export API_SERVER_HOST=0.0.0.0
hermes gateway
```

Put the server behind Tailscale or a WireGuard tunnel if it is not on a
trusted LAN. Prefer HTTPS (a reverse proxy such as Caddy) for anything that
leaves the local network.

## 2. Add the backend in the app

**Settings → Backends → Add backend → Hermes Agent**

| Field | Value |
|-------|-------|
| Primary URL | `http://host:8642` or `http://host:8642/v1` (both accepted) |
| LAN / Tailscale / public URL | Optional extra endpoints, raced in parallel on connect |
| API key | The `API_SERVER_KEY` value (sent as `Authorization: Bearer …`) |
| Model | Usually leave empty — see below |
| Connect timeout | TCP connect timeout in seconds (3–120, empty = 20) |
| Use Runs API | On by default; automatically falls back to chat completions on 404/405 |
| Stream responses | On by default (SSE, token by token) |

Then tap **Test connection**. The app calls `GET /v1/models` and falls back to
`GET /health` for older builds. Tapping **Load models** reads
`/api/model/options` and `/api/config` for the model picker.

Mark the backend **Primary** to route wake word, Voice Overlay, the Android
assistant and continuous conversation to Hermes. The chat screen has its own
selector, so you can keep OpenClaw as Primary and chat with Hermes.

### URL handling

`HermesUrl` normalizes the URL you type: it trims a trailing slash and appends
`/v1` exactly once. `http://host:8642`, `http://host:8642/`,
`http://host:8642/v1` and `https://host/openai/v1` are all valid. Paths are
never doubled (`/v1/v1/...` cannot happen).

### Model selection

An empty model field means "let Hermes use its default agent". The app then
**omits** the `model` field. Hermes treats an unknown `model` value as an
upstream provider model id, so sending a placeholder such as `default` makes
requests fail. Legacy saved backends with `modelName = "default"` are treated
as unset.

Use a real alias only when you configured `API_SERVER_MODEL_NAME` or a model
route. The names come from `GET /v1/models`.

## 3. API endpoints used

| Endpoint | Use |
|----------|-----|
| `POST /v1/chat/completions` | Chat, streaming and non-streaming |
| `GET /v1/models` | Connection test, model list |
| `GET /health` | Connection test fallback (also aliased as `/v1/health`) |
| `POST /v1/runs` | Runs API: create a run |
| `GET /v1/runs/{id}/events` | Runs API: SSE event stream |
| `POST /v1/runs/{id}/stop` | Cancel an active run |
| `GET /api/config`, `GET /api/model/options` | Model picker in the backend editor |

Streaming parses OpenAI `chat.completion.chunk` deltas, the named
`hermes.tool.progress` event, and Runs API events (`message.delta`,
`tool.started`/`tool.completed`, `reasoning.available`, `run.completed`,
`run.failed`). Reasoning events are not shown as assistant text.

Session continuity:

- Chat Completions mode sends the full message history in `messages`.
- Runs API mode sends `input` (latest user turn), `session_id` when the app has
  one, and `conversation_history` (`[{role, content}]`). Hermes does not read
  `messages` on `/v1/runs`.
- Chat history is stored in the local Room database for every backend, so a
  conversation survives app restarts.

## 4. Android features

| Feature | Hermes |
|---------|--------|
| Chat (text) | Supported |
| Streaming chat rendering | Supported |
| Cancel an active request | Supported (Stop button while thinking; cancels the HTTP call and posts `/stop` for Runs) |
| Voice input / TTS / wake word / Voice Overlay | Supported through the Primary backend (reply is spoken after the full response) |
| Continuous conversation | Supported |
| Conversation history | Supported (local DB) |
| Attachments (images) | Not supported for Hermes; the chat screen shows an error instead of silently dropping them |
| Node capabilities (camera, SMS, contacts …) | OpenClaw Gateway only. Hermes can use them only through the optional Mobile Bridge |
| Canvas / A2UI | OpenClaw Gateway only |

## 5. Troubleshooting

| Symptom | Cause and fix |
|---------|---------------|
| "Connection refused" | Server not running, wrong port, or bound to `127.0.0.1` only. Set `API_SERVER_HOST=0.0.0.0`. |
| "Authentication failed (HTTP 401)" | `API_SERVER_KEY` does not match the key in the app. |
| "Host not found" | Wrong host name, or the phone is not on the LAN/VPN. |
| "Connection timed out" | Firewall, wrong port, or a VPN that blocks the subnet. Raise the connect timeout. |
| "Endpoint not found (HTTP 404)" | URL path is wrong, or the server is not a Hermes API Server. |
| Empty response | The Hermes agent/model/provider is misconfigured on the server. Check the server log. |
| Runs API fails but chat works | The server is older than the Runs API. The app falls back automatically; you can also turn **Use Runs API** off. |
| TLS error | Certificate not trusted by the device. Do not disable TLS checks; install the CA or use a trusted certificate. |

Logs never contain the API key, request bodies or tokens.

## 6. Mobile Bridge (optional)

The bridge is a separate, opt-in local HTTP service inside the app that lets
Hermes call a curated set of Android capabilities. See
[hermes-mobile-bridge.md](hermes-mobile-bridge.md). It is off by default, binds
to `127.0.0.1`, and requires a bearer token.

## 7. Differences from OpenClaw

| Area | OpenClaw Gateway | Hermes API Server |
|------|------------------|-------------------|
| Transport | WebSocket RPC | HTTP + SSE |
| Auth | Pairing token / device identity | Bearer API key |
| Discovery | mDNS/Bonjour | Manual URL (+ LAN/VPN/public candidates raced) |
| Streaming | Gateway chat events | SSE chunks |
| Node capabilities | Native | Only via Mobile Bridge |
| Sessions | Gateway session keys | `session_id` / `conversation_history` (Runs) or full `messages` (Chat Completions) |

## 8. Build and test

```bash
cp app/google-services.json.example app/google-services.json
FIREBASE_ENABLED=false ./gradlew testStandardDebugUnitTest
FIREBASE_ENABLED=false ./gradlew assembleStandardDebug
```

Hermes unit tests:

- `HermesUrlTest` — URL normalization, no duplicate `/v1`
- `HermesApiServerClientTest` — request bodies, SSE event mapping, Arabic text
- `HermesApiServerClientHttpTest` — MockWebServer: auth header, 401, /health
  fallback, unreachable host, streaming deltas, empty response, HTTP errors,
  Runs API streaming, Runs 404 fallback
- `HermesEndpointRacerTest` — parallel endpoint selection

A live test is available with `API_SERVER_KEY` and `API_SERVER_URL` set
(`HermesLiveLocalTest`, `HermesLiveInstrumentedTest`). It is skipped when the
environment variables are absent.

## 9. Verification record

Checked on 2026-12-11 against a real `hermes gateway` (`hermes-agent` 0.19.0,
API server on port 8642):

- 26 live API checks passed: `/health` and `/v1/health`; 401 for a missing or
  wrong key; `/v1/models`; non-streaming and SSE chat; Arabic text in both
  modes; conversation history; Runs API create, events and status; and
  `/v1/runs/{id}/stop` (final status `cancelled`).
- 3 live tests passed inside the app's own `HermesApiServerClient`:
  connection test, model catalog, and a Runs API streaming reply that carried
  `session_id` plus `conversation_history`.
- Unit tests: 236 tests, 0 failures, 3 skipped (the live tests, which need
  environment variables). Lint: 0 errors, 716 warnings, 14 hints.

Limits of this verification:

- The model behind Hermes was a local OpenAI-compatible stub, because the test
  machine has no LLM provider key. Hermes itself was the real server.
- The Runs API 404 fallback is covered by MockWebServer unit tests only. Hermes
  0.19.0 implements the Runs API, so a natural 404 cannot be produced; a test
  proxy that returns 404 could not be driven reliably from the JVM client.
- No Android device or emulator was available. Install, voice routing, restart
  persistence and Logcat were therefore not checked on a device.
