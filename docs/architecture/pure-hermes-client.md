# Pure Hermes Client — frozen migration architecture

Status: **FROZEN for implementation** (Stage 0, 2026-12-14).
Owner: Android client. Scope: `app/`, `shared/`, `wear/`, Gradle, docs.
Server: **no change** to the Hermes deployment, its configuration or its secrets.

This document is the baseline for every later stage. A stage may not change a
decision here without a new written decision in §9.

Evidence level of this document: static code reading at commit `bca15d3d`,
existing JVM tests, and `docs/hermes-backend.md` §9 (a 2026-12-11 live check
against `hermes-agent` 0.19.0 made by an earlier change, not by this audit).
No Android device and no Hermes server were available while writing it.
"Verified" below therefore means "verified by code and JVM tests", never
"verified on a phone".

---

## 1. Target architecture

```
┌──────────────────────────────────────────────────────────────────────┐
│ Android UI                                                          │
│  Chat / Voice Mode (ChatViewModel)   System assistant (session)     │
│  Settings / Backend editor           Wear app (direct HTTP)         │
└───────────────┬──────────────────────────────────────────────────────┘
                │  AgentClient (one interface, one implementation)
                ▼
      HermesApiServerClient ─── HTTP + SSE ───► Hermes API Server
        • /v1/chat/completions   (OpenAI, streaming)
        • /v1/runs + /events + /stop (default, 404/405 fallback)
        • /v1/models, /health
        • /api/config, /api/model/options, /api/jobs
                │
                ├── HermesUrl + HermesEndpointRacer (+ secondary URLs)
                └── Bearer API key (Authorization header)

Local, backend-independent:
  Room (sessions + messages)      SettingsRepository (one backend entry)
  SpeechRecognizerManager / MicrophoneCapture / VoiceSessionGuard
  TTSManager + providers          Wake word (Vosk) / Voice cues
  MobileBridge (Hermes → phone, optional, off by default)
  Terminal tab (Hermes PTY URL + session token, optional)
```

No WebSocket. No mDNS. No device identity / pairing token. No gateway node RPC.
No `OpenClaw` type, setting, string, asset or package segment remains after
Stage 7.

### 1.1 Module outcome

| Area | Outcome |
|---|---|
| `backend/` | Kept: `AgentClient`, `AgentMessage`, `AgentEvent`, `AgentBackendConfig`, `BackendRepository`, `HermesApiServerClient`, `HermesConfigApi`, `HermesUrl`, `HermesEndpointRacer`, `SseParser`, `AgentDiagnostics`, `PrimaryBackendDispatcher` (single path). Removed later: `OpenClawAdapters`, `OpenClawCronApi`, `BackendType` OpenClaw values. |
| `gateway/` | Removed (all 8 files). |
| `api/` | Removed (`OpenClawClient`). |
| `protocol/` | Removed (gateway command/event constants, Canvas A2UI). |
| `chat/` | `ChatController` removed; chat state lives in `ChatViewModel` + Room. |
| `node/` | Handlers whose logic is reused by the Mobile Bridge stay (re-homed under `bridge/` or kept where they are). `NodeRuntime`, `ConnectionManager`, `GatewayEventHandler`, `InvokeDispatcher`, `A2UIHandler`, `CanvasController` removed. |
| `service/` | `OpenClawSession` renamed (Stage 7) and stripped of gateway branches. `NodeForegroundService`, `OpenClawNotificationListenerService` removed unless the bridge needs them. Assistant/recognition/session services stay. |
| `bridge/` | Kept unchanged as the only device-capability transport. |
| `speech/`, `ui/voice/`, `ui/chat/`, `data/` | Kept. STT defects fixed in Stage 1, independent of backend work. |
| `wear/` | Kept. It already posts to a Hermes-compatible chat-completions endpoint. Its strings/classes are renamed in Stage 7 only. |

---

## 2. Feature-loss matrix (final)

Legend: **Keep** = same user-visible behaviour; **Adapt** = same feature, new
transport; **Drop** = feature removed on purpose.

| Feature | Today | After migration | Status | Impact |
|---|---|---|---|---|
| Text chat, streaming | Hermes backend or gateway or legacy HTTP | Hermes only | Keep | None for Hermes users. Gateway/legacy users move to a Hermes entry. |
| Chat history, sessions | Room for Hermes; gateway server sessions | Room only | Adapt | Gateway-side session list is gone; local sessions continue. |
| Cancel a reply | Chat: `/v1/runs/{id}/stop`; overlay: none | Chat: same; overlay: **new** stop call (Stage 3) | Adapt | Overlay gains cancel. |
| Attachments (images) | OpenClaw HTTP only | **Decision D5 open** — either Hermes image content or explicit error | Open | Must be decided before Stage 2 exit. |
| Voice input, wake word, continuous loop, TTS | Via selected backend | Via Hermes | Keep | None, but unverified on device. |
| Streaming speech in Chat / Voice Mode | `StreamingSpeechCoordinator` | Same | Keep | None. |
| Streaming speech in system assistant | Collapsed (speak after full reply) | Same unless D4 is approved | Keep | None (current behaviour). |
| Backend setup QR / pairing | One QR, Hermes + OpenClaw | Hermes-only QR | Adapt | OpenClaw section of the QR is ignored. |
| Backend editor, model picker | Multi-backend list | One Hermes backend (list kept for future) | Adapt | User cannot add a gateway. |
| Gateway discovery (mDNS) | Automatic | Manual URL + endpoint racer | Drop | User types/imports the URL. |
| Gateway TLS trust prompt, device identity, pairing token | TOFU pinning + Ed25519 | Not needed (standard HTTPS + bearer key) | Drop | Install the CA or use a trusted certificate. |
| Gateway chat sessions / `sessions.list` | Gateway RPC | Local Room only | Drop | No server-side session list. |
| **Node capabilities (camera, SMS, contacts, calendar, clipboard, screen, notifications, apps, location, wifi, media, brightness, device info)** | Gateway RPC **and** Mobile Bridge | **Mobile Bridge only** | Adapt | Requires the bridge to be enabled and Hermes to reach the phone (LAN/VPN/Tailscale). Push-style device control is gone. |
| Canvas / A2UI | Gateway only | — | Drop | Canvas screen and A2UI commands removed. |
| Screen recording | Gateway RPC | — | Drop | No bridge equivalent. |
| APK install / app update from the agent | Gateway RPC | — | Drop | User updates the app manually. |
| Photo library browsing | Gateway RPC | — | Drop unless a bridge capability is added later | Camera capture stays via `camera.capture_photo`. |
| Motion / activity recognition | Gateway RPC | — | Drop unless a bridge capability is added later | No user-facing chat feature today. |
| Debug handler, gateway voice-wake remote control | Gateway RPC | — | Drop | Developer-only. |
| Notification listener service | Gateway node | Removed unless the bridge uses it | Drop/Keep | Only the `notifications.active.list` bridge capability uses it; keep the reader, keep the service only if that capability stays enabled. |
| Hermes Mobile Bridge, grants, approvals, pairing | Local HTTP | Same | Keep | None. |
| Terminal tab (Hermes PTY) | Hermes dashboard URL + token | Same | Keep | None. |
| Wear app | Direct HTTP chat | Same | Keep | Naming only. |
| App branding | "OpenClaw" in package, strings, APK name, theme, CI | "Hermes" naming | Adapt | Stage 7; `applicationId` change is decision D1. |

**Approved by the user:** gateway-only features with no Hermes-native
replacement may be dropped. The rows marked *Drop* above are that set. They are
removed only in Stage 4/6, after the rows marked *Keep/Adapt* pass their tests.

---

## 3. Hermes authentication and session continuity

### 3.1 Authentication (code-verified)

- Header `Authorization: Bearer <apiKeyOrToken>` on every request
  (`HermesApiServerClient.authed`, `HermesConfigApi.authed`).
- Key is stored only in `EncryptedSharedPreferences`
  (`BackendRepository`, prefs `openclaw.backends.secure`). Prefs name is kept
  until Stage 6 so existing installs still read their key (D8).
- Connection test: `GET /v1/models`; 404 → `GET /health`; 401/403 →
  "Authentication failed". Verified by
  `HermesApiServerClientHttpTest.connection test sends bearer token to models endpoint`,
  `... reports authentication failure`, `... falls back to root health`.
- Errors never include the key. `docs/hermes-backend.md` §5 claims the same for
  logs; this audit did not re-check every log call.
- Terminal dashboard uses a different token (`X-Hermes-Session-Token`), already
  separate from the API key.

**Not verified:** TLS behaviour against a real certificate chain, clock skew,
and server-side key rotation.

### 3.2 Session continuity (code-verified, server unverified)

What the app sends today:

| Path | Body | Session field |
|---|---|---|
| Chat Completions | `messages` = current turn only | none |
| Runs API | `input` = current user turn, `conversation_history` = messages *before* the last user turn | `session_id` when the caller passes one |

Call sites: `ChatViewModel.streamViaAgentClient` and
`PrimaryBackendDispatcher.sendViaAgentClient` both build `[system?, user]`.
Therefore **`conversation_history` is empty at runtime**, and continuity depends
entirely on `session_id`. `HermesApiServerClientTest` verifies the body builder
supports history, not that callers send it.

Session id sources:
- Chat: Room session id (`_currentSessionId`).
- Voice overlay: `settings.sessionId`, which the overlay also overwrites.
- Wear: its own stored URL/key, no session id.

Verified by tests: `runs api streams events` (asserts `session_id` in the create
body), `runs body omits empty session id and history for a single turn`,
`runs api 404 falls back to chat completions`, `stop run with no active request
is a no-op`.

**Open questions that must be answered by the server, not guessed:**
1. Does Hermes keep conversation state per `session_id` across app restarts?
2. Is `session_id` echoed back, and can the app store it (`AgentEvent` has no
   session field today)?
3. What is the retention/expiry of a session?
4. If the app sends full `conversation_history` *and* a `session_id`, does the
   server duplicate history?

Until (1)–(4) are answered with evidence from the actual Hermes source or a live
probe, **Stage 3 acceptance is blocked**. This is decision **D6**.

---

## 4. STT separation (Stage 1 is standalone)

The STT work is Android speech recognition only. It must not be mixed with the
backend migration, and it must land and pass first.

Defects owned by Stage 1 (file: `speech/SpeechRecognizerManager.kt` unless
noted):

| # | Defect | Fix direction | Test |
|---|---|---|---|
| S1 | `synchronized(this)` locks the `ProducerScope`, not the manager | private lock object for begin/stop/release | JVM test with a fake recognizer |
| S2 | `releaseCapture` falls back to `?: known`, and a failed `finish()` skips `destroyRecognizer` | always destroy when capture is not the known owner; no silent reuse | JVM test: double release + failed finish |
| S3 | `latch.await(5, SECONDS)` can return while callbacks are queued | bound by callback completion, not a fixed wait | JVM test: late callback ignored |
| S4 | Silence extras are advisory; `MINIMUM_LENGTH` = full timeout adds latency | document advisory nature; set minimum length to a small value | config test |
| S5 | Stale "30s" log while the loop waits 120 s | correct text | none (log only) |
| S6 | Silence error while THINKING stops the loop (`hasActuallySpoken = true`) | policy: keep listening or restart after reply | policy unit test |
| S7 | 120 s watchdog is a hidden constant in the voice session | named, configurable, documented scope | unit test on the policy |

S6/S7 live in the voice session, not in `speech/`, but they are session
lifecycle, not backend. They stay with Stage 1 so the backend migration starts
from a stable voice baseline.

Owned by the backend migration: the gateway health gate in `onShow`, the 60 s
gateway reply polling, the OpenClaw session-key branch, and the shared
`settings.sessionId`. They disappear with the gateway code (Stages 2–3).

---

## 5. Stages, gates and acceptance criteria

Every stage is one commit, builds on the previous one, and runs the same
baseline command set:

```
FIREBASE_ENABLED=false ./gradlew :app:testStandardDebugUnitTest
FIREBASE_ENABLED=false ./gradlew :app:assembleStandardDebug
```

(Firebase off because CI has no `google-services.json`; locally the file exists.)

| Stage | Content | Exit criteria (all required) |
|---|---|---|
| **0** | This document. Baseline build + test measurement. No production code change. | Document merged; baseline numbers recorded in §7; review approved. |
| **1** | STT fixes S1–S7 only. No backend change. | New unit tests fail before and pass after; `SpeechRecognizerManagerTest`, `MicrophoneCaptureTest`, `VoiceSessionGuardTest`, `VoiceLifecycleReleaseTest`, `ContinuousVoicePolicyTest` green; APK builds; device checklist rows added (not run). |
| **2** | Hermes-only runtime: single `BackendType`, factory one branch, saved OpenClaw entries migrated/disabled, Chat loses `useNodeChat` and legacy HTTP fallback. Gateway code still present but unreachable from Chat. | Chat text + streaming + history tests green; `BackendMigration` test converts a gateway entry into a disabled/removed entry with a user-visible notice; no UI path can select an OpenClaw backend; APK builds. |
| **3** | Voice session de-OpenClaw: remove gateway branch, health gate, server session keys; one session id owner; overlay stop. | Voice JVM tests green; D6 answered and a test asserts the chosen session strategy; no `chatHealthOk` read in the voice path; APK builds. |
| **4** | Device capabilities via Mobile Bridge only. Remove gateway node transport, discovery, notification wiring, `NodeForegroundService`. Capability handlers kept behind the bridge. | Bridge tests green (`MobileBridgeServerTest`, grants, pairing, handler tests); each kept capability has a bridge test; removed capabilities listed in the QA doc; APK builds. |
| **5** | Settings/UI cleanup, Hermes-only QR, remove gateway settings and trust dialog. | Settings tests (if any) green; no OpenClaw setting string reachable; import flow test for a Hermes-only QR; APK builds. |
| **6** | Delete dead code and its tests (`gateway/`, `api/`, `protocol/`, `chat/ChatController`, `OpenClawAdapters`, `OpenClawCronApi`, dead services). | `./gradlew :app:assembleStandardDebug` with no reference to removed symbols; full JVM suite green; line count recorded; APK builds. |
| **7** | Naming and branding (decision D1). | New package/name compiles; update-in-place behaviour documented; APK builds. |

### 5.1 Regression suite that must exist before Stage 2

New or extended JVM tests (no device needed):

1. `BackendMigrationTest` — OpenClaw gateway entry becomes a Hermes entry or a
   disabled record; user data and API key are not lost.
2. `ChatBackendRoutingTest` — a chat turn always reaches `HermesApiServerClient`,
   never the gateway adapter.
3. `SessionContinuityTest` — the chosen `session_id`/history strategy is sent on
   every turn and survives a restart of the view model.
4. `VoiceTargetResolutionTest` — one target, no gateway fallback.
5. `PrimaryBackendDispatcherTest` — no gateway branch, error text is Hermes
   specific.
6. `MobileBridgeCapabilityParityTest` — every kept capability is reachable
   through the bridge, and every dropped capability is absent from the
   manifest.

### 5.2 Device acceptance (cannot run here)

`docs/voice-mode-qa.md` gets new sections. They stay blank until a phone runs
them:

- Early endpointing: silence before speech, silence mid-sentence, provider
  returns `ERROR_NO_MATCH` while thinking.
- Microphone release: privacy indicator off after stop, close, cancel, error.
- Backend matrix: Hermes Chat Completions, Hermes Runs API, Runs 404 fallback.
- Session continuity across app restart.
- Bridge capability call from Hermes.
- Overlay stop while a Hermes run is active.

Every claim about these is "not run" until then.

---

## 6. Branding removal map (Stage 7, decision D1)

| Item | Location |
|---|---|
| Package `com.openclaw.assistant*` | all sources, tests, manifest |
| `namespace`, `applicationId` | `app/build.gradle.kts` |
| `rootProject.name = "OpenClawAssistant"` | `settings.gradle.kts` |
| APK file name `openclaw-...` | `app/build.gradle.kts` |
| Theme `Theme.OpenClawAssistant` | manifest, `values/themes.xml` |
| App class `OpenClawApplication` | manifest, all casts |
| Voice session `OpenClawSession` | assistant service |
| Strings "OpenClaw", app name, notification text | all `values*/strings.xml`, `values/assistant.xml` |
| Prefs names `openclaw_secure_prefs`, `openclaw.backends.secure`, `wear_openclaw_prefs` | keep readable for migration, rename keys only with a migration |
| CI workflow names, artifact names, docs, README | `.github/`, `docs/`, `README.md`, `BUILDING.md` |

Renaming `applicationId` breaks update-in-place and loses app data. Keeping it
keeps the name visible under the icon. That trade-off is decision D1.

---

## 7. Stage 0 baseline (measured)

Command set: see §5. Recorded on the build machine, no device.

| Check | Result |
|---|---|
| `:app:testStandardDebugUnitTest` | **PASS** — 381 tests, 0 failures, 0 errors, 3 skipped (the live Hermes tests, which need env vars) |
| `:app:assembleStandardDebug` | **PASS** — `openclaw-bca15d3d-debug.apk`, 95 MB, sha256 `7e6c12ef…b89665` |
| Test result files | 57 XML files; 58 test source files |
| Hermes backend tests | 47 tests in 7 classes: Http 11, client 13, config 4, racer 3, URL 6, selector 7, live 3 (skipped) |
| Code under test | HEAD `bca15d3d`, no source change |

---

## 8. Risks accepted by this architecture

1. Device control becomes pull-based. If Hermes cannot reach the phone, no
   device capability works. Mitigation: Mobile Bridge + Tailscale/VPN.
2. Gateway-only features are lost permanently (Canvas/A2UI, screen recording,
   APK install, photo browsing, motion, debug).
3. Session continuity depends on server-side `session_id` semantics that are not
   verified yet (D6). Fallback is to send full Room history per turn.
4. Removing code in Stage 6 can break hidden reflective/string references
   (manifest names, pref keys, deep links). Guarded by the build and by a
   grep-based checklist per deletion commit.
5. No device verification here. Voice behaviour after migration is unproven
   until `docs/voice-mode-qa.md` is run on a phone.

---

## 9. Decisions log

| ID | Decision | State |
|---|---|---|
| D1 | Rename package/applicationId, or keep `com.openclaw.assistant` | **Open**; default: keep until Stage 7, decide before rename commit |
| D2 | Device capabilities: Mobile Bridge only | **Approved** by user (gateway-only features may be dropped) |
| D3 | Canvas / A2UI | **Dropped** (approved as gateway-only) |
| D4 | Streaming TTS in the system assistant overlay | **Open**; default: keep current full-reply speech |
| D5 | Attachments for Hermes | **Open**; blocks Stage 2 exit |
| D6 | Session strategy (server `session_id` vs full history) | **Open**; blocks Stage 3 |
| D7 | Overlay cancel via `/v1/runs/{id}/stop` | **Open**; default: implement in Stage 3 |
| D8 | Saved OpenClaw backends: delete or disable | **Open**; default: keep as disabled record with a notice |
| D9 | Wear module alignment | **Open**; default: leave as is |
| D10 | Terminal tab | **Keep** (already Hermes) |
| D11 | STT fixes as a separate Stage 1 | **Approved** by user ("separate Android STT lifecycle fixes") |
| D12 | Device + live-server verification | **Blocked**: unavailable here |

---

## 10. Non-goals

- No change to the Hermes server, its config, deployment or secrets.
- No new paid/cloud STT.
- No WebView or layout redesign.
- No change to the current UI look before Stage 5/7.
- No deletion of OpenClaw code before its replacement passes its stage gate.

---

## 11. Evidence log

Stage 0, 2026-12-14, build machine only. No device, no emulator, no thread to a
Hermes server.

Toolchain (installed for this run, outside the repo):

| Item | Value |
|---|---|
| JDK | Temurin 17.0.21.1+2 (`JAVA_HOME`) |
| Gradle | wrapper 8.13 |
| Android SDK | cmdline-tools `commandlinetools-linux-11076708`, platform 35, build-tools 35.0.0, platform-tools 37.0.3 |
| `sdk.dir` | project `local.properties` via a temporary `.tools/sdk` symlink (untracked) |
| Host | Linux (gVisor), 8 GB RAM, 4 cores |

Commands and results:

```
FIREBASE_ENABLED=false ./gradlew :app:testStandardDebugUnitTest --console=plain
  exit 0, BUILD SUCCESSFUL in 49s
  381 tests, 0 failures, 0 errors, 3 skipped

FIREBASE_ENABLED=false ./gradlew :app:assembleStandardDebug --console=plain \
  --no-daemon --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx3072m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8"
  exit 0, BUILD SUCCESSFUL in 1m57s
  app/build/outputs/apk/standard/debug/openclaw-bca15d3d-debug.apk
  95 MB, sha256 7e6c12efe31b4b801e28a4b9d10cafb0ffe1cc7e869436e1414581b92ab89665
```

Problem seen and worked around: with the project default
`-Xmx4096m` the Gradle daemon disappeared during `dexBuilderStandardDebug` on
this 8 GB host. The build passed with a 3 GB heap, no daemon and 2 workers. No
repository file was changed for this; `gradle.properties` is untouched.

Not checked: install on a device, launch, microphone, TTS, gateway connection,
live Hermes calls. The 3 skipped tests are exactly the ones that need
`API_SERVER_URL` and `API_SERVER_KEY`; no key is present and none was used.
