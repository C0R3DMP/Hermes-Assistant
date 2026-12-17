# Stage 1.5 — Deep Code Audit and Reliability Review

Project: Hermes Assistant (Android), package `com.openclaw.assistant`.
Audit branch: `stage1/android-stt-lifecycle`.
Commits audited: `e7297072` (Stage 1, S1–S7) and `9245473e` (Stage 1 follow-up, S6 gate and S3 release gate).
Audit date: 2026-12-14.
Mode: **audit only.** No production file was changed. Stage 2 was not started.

---

## 1. Executive summary

The Stage 1 work is a clear improvement. Capture ownership is now a single lock, the
recognizer release is exactly-once, and the silence/reply race has a named owner.
The JVM suite is green: **408 tests, 0 failures, 0 errors, 3 skipped**.

The audit still found defects that must be fixed before real-device testing.

| Severity | Count | Meaning |
| --- | --- | --- |
| Critical | 0 | None found. |
| High | 5 | Can cause a wrong capture, a lost or duplicated reply, or a resource that outlives its owner. |
| Medium | 10 | Wrong state, privacy exposure, or a recovery path that does not run. |
| Low | 5 | Dead code, wasted work, stale configuration. |

The four most important results:

1. **The S6 follow-up is incomplete in one path (A2).** `ChatViewModel.speak()` — the
   normal spoken-reply path — resumes listening without asking the new gate. Two of
   the three reply-resume sites claim the gate; this one does not. The "exactly one
   resume" guarantee therefore does not hold for the most common reply path.
2. **A chat request can outlive its ViewModel (A1).** The HTTP send runs on
   `ChatRepository.applicationScope`. `onCleared()` cancels `viewModelScope` but not
   that job, so a reply can still speak and reopen the microphone with no screen and
   no ViewModel.
3. **The microphone guard is per manager, not per process (A3).** `ChatViewModel` and
   `OpenClawSession` each own a `SpeechRecognizerManager` with its own
   `MicrophoneCapture`. Two recognizers can hold the microphone at the same time.
4. **Two security features are present but inert (A8, A9).** Cleartext HTTP is allowed
   app-wide while a Bearer token is sent, and the TOFU certificate pin store is never
   wired, so the documented MITM defence does nothing.

S3 and S6 code-level analysis is in section 5. The S3 change holds up: the wait is
bounded, the release stays pending on timeout, and a new capture is refused until it
completes. The S6 design holds up, but the wiring does not (A2).

---

## 2. Architecture and execution-path map

### 2.1 Layers

```
UI (Compose)                     ChatActivity, MainActivity, SettingsActivity, VoiceSurface
   |                             (Voice Mode overlay lives in OpenClawSession)
ViewModels / controllers         ChatViewModel (2055 lines), ChatController, TerminalViewModel
   |
Voice                            SpeechRecognizerManager -> MicrophoneCapture + SpeechCaptureLifecycle
   |                             + RecognizerReleaseGate
   |                             TTSManager -> {AndroidTTS, ElevenLabs, OpenAI, RigQwen, VoiceVoiceVox}
   |                             VoiceCuePlayer, StreamingSpeechCoordinator
   |                             ContinuousVoicePolicy, VoiceTurnResumeGate, VoiceSessionGuard,
   |                             VoiceListenWatchdog
   |
Services                         HotwordService (Vosk), SessionForegroundService,
   |                             OpenClawAssistantService, OpenClawSession (VoiceInteractionSession),
   |                             NodeForegroundService, MobileBridgeService
   |
Backends                         AgentClient interface
                                 |- HermesApiServerClient  (chat/completions + runs, SSE)
                                 |- OpenClawHttpAdapter    (legacy OpenClaw HTTP)
                                 |- OpenClawGatewayAdapter (via NodeRuntime websocket)
                                 PrimaryBackendDispatcher, HermesEndpointRacer, SseParser
   |
Storage                          Room (ChatRepository), EncryptedSharedPreferences
                                 (SettingsRepository, BackendRepository, SecurePrefs,
                                  TofuCertPinStore)
```

### 2.2 Critical paths traced

**Voice turn (Chat screen)**

1. `ChatActivity` → `ChatViewModel.startListeningInternal` (line 1024) → new job, gate turn
   id at 1072 → `speechManager.startListening` (flow) → recognizer on main thread.
2. `SpeechResult.Result` → `sendVoiceUtterance` → `sendMessage` → `sendToBackend`.
3. Reply → `afterResponseReceived` (line 880) → `speak()` (line 1400) → TTS progress flow.
4. Reply end → resume branch (line 1442, line 919, line 951).

**Voice turn (Assistant overlay)**

`HotwordService` → broadcast/intent → `OpenClawAssistantSessionService` → `OpenClawSession`
→ `startListening` (line 512) → `sendToOpenClaw` → `speakResponse` (line 1244) → resume
(line 1335) or no-TTS resume (line 1176) → `onHide`/`onDestroy`.

**Chat turn (HTTP)**

`ChatScreen` → `sendMessage` → `sendToBackend` → `sendViaHttp` (job on
`chatRepository.applicationScope`, line 781) → `streamViaAgentClient` (1921) →
`HermesApiServerClient.sendMessage` → SSE → `afterResponseReceived`.

**Cancel**

`cancelActiveRequest` (870) → `voiceSession.endRequest`, `activeChatJob?.cancel()`,
`activeClient?.stopCurrentRun()`.

### 2.3 Microphone ownership, as built

| Owner | Guard | Where |
| --- | --- | --- |
| `ChatViewModel.speechManager` | own `MicrophoneCapture` + `SpeechCaptureLifecycle` | ChatViewModel:1000 area |
| `OpenClawSession.speechManager` | own `MicrophoneCapture` + lifecycle | OpenClawSession:97, recreated at 292 |
| `HotwordService` | Vosk `SpeechService` (no shared guard) | HotwordService:79 |

There is **no process-wide owner** of the microphone. This is the root of A3.

---

## 3. Findings by severity

Each finding gives: severity, file and lines, root cause, reproduction, user impact,
evidence, recommended fix, regression test proposal.

### HIGH

#### A1 — Chat request outlives its ViewModel and can reopen the microphone

- **Severity:** High — confirmed defect (code reading).
- **Files:** `app/src/main/java/com/openclaw/assistant/ui/chat/ChatViewModel.kt:781`
  (`chatRepository.applicationScope.launch`), `:1832-1848` (`onCleared`),
  `:870-888` (`cancelActiveRequest`).
- **Root cause:** The HTTP send is launched on the repository's application scope, not
  on `viewModelScope`. `onCleared()` cancels filler jobs, the listening job and the
  speech manager, but never cancels `activeChatJob`. The job later calls
  `afterResponseReceived`, which can speak and call `startListeningInternal`.
- **Reproduction:** Send a message to a slow backend. Leave the chat so the ViewModel
  is cleared (activity finishes, process stays alive). Wait for the reply.
- **User impact:** Speech plays and the microphone reopens with no visible screen.
  Privacy indicator can turn on with no UI. `_uiState` updates on a cleared ViewModel.
- **Evidence:** `sendViaHttp` launches on `applicationScope`; `onCleared` has no
  `cancelActiveRequest()`; `activeChatJob` is assigned inside that job (line 782).
- **Recommended fix:** Run the send on `viewModelScope` with
  `NonCancellable` persistence only for the DB write, or call
  `cancelActiveRequest()` first in `onCleared()` and guard `afterResponseReceived`
  with a "host alive" flag.
- **Regression test proposal:** Unit test with a fake `AgentClient` and a test
  dispatcher: clear the ViewModel while a send is in flight, then assert that no
  `startListening` and no TTS call happened.

#### A2 — The S6 gate is not claimed in the main TTS resume path

- **Severity:** High — confirmed defect in the Stage 1 follow-up (`9245473e`).
- **Files:** `ChatViewModel.kt:1442-1480` (unclaimed) vs `:919` and `:951` (claimed);
  gate at `app/src/main/java/com/openclaw/assistant/ui/voice/VoiceTurnResumeGate.kt:71`.
- **Root cause:** Three reply-end resume sites exist. The `alreadySpoken` site (919) and
  the TTS-disabled site (951) call `&& claimListeningResume()`. The `speak()` success
  site (1442, inner check 1462-1470) does not, so `resumeClaimed` stays false and
  `beginTurn()` (1072, via `startListeningInternal`) clears the pause state without a
  claim.
- **Reproduction:** Hands-free loop on, assistant thinking, a silence report arrives
  (pause). The reply is spoken. The resume runs through `speak()` without a claim.
  Any second reply-end signal for the same turn can resume again.
- **User impact:** The "exactly one listening resume" property claimed for S6 is not
  enforced in the most common path; a duplicate resume opens a second capture.
- **Evidence:** `claimListeningResume()` appears at lines 919 and 951 only; the third
  `shouldResumeListeningAfterTts` block at 1442-1480 has no claim. `OpenClawSession`
  has both of its sites claimed (1176, 1335), so the two implementations differ.
- **Recommended fix:** Add `&& claimListeningResume()` to the inner condition at
  1462-1470. Prefer one helper `resumeListeningAfterReply(sessionToken)` used by all
  three sites, so a fourth site cannot be added without the claim.
- **Regression test proposal:** Extract the decision
  (`policy.allows && gate.onReplyFinished()`) into a pure function and test it for
  order A and order B. Add a source-level guard test (a simple string check in the
  test suite) that every `shouldResumeListeningAfterTts(` used before
  `startListeningInternal(` is paired with a claim. Device test: S1-7 and S1-8 in
  `docs/voice-mode-qa.md`.

#### A3 — Two recognizers can own the microphone at the same time

- **Severity:** High — confirmed design defect.
- **Files:** `ChatViewModel.kt:1000-1010` area (`speechManager`),
  `OpenClawSession.kt:97` and `:292` (own manager, recreated in `onShow`),
  `speech/MicrophoneCapture.kt:15` (guard is per instance),
  `speech/SpeechRecognizerManager.kt:108` (`releaseGate` is per instance too).
- **Root cause:** Ownership is enforced inside one manager object only. Two managers
  mean two guards and two release gates. Nothing coordinates them.
- **Reproduction:** Open Voice Mode in the Chat screen, then say the wake word so the
  assistant overlay starts its own capture.
- **User impact:** Two `SpeechRecognizer` clients compete. One gets
  `ERROR_RECOGNIZER_BUSY` or silence; the privacy badge may stay on after one of them
  stops. This is exactly the Stage 1 class of defect (S1/S2), one level higher.
- **Evidence:** Each class constructs `SpeechRecognizerManager` itself; guards are
  instance fields; no singleton or application-level coordinator exists.
- **Recommended fix:** Move `MicrophoneCapture` and `SpeechRecognizerLifecycle` to an
  application-scoped owner (`OpenClawApplication`), and have both managers borrow it.
  A second caller gets a busy error with a clear message.
- **Regression test proposal:** Pure test on a process-wide coordinator: two managers
  request the capture, exactly one wins, the loser emits busy, and the winner's stop
  lets the loser start.

#### A4 — Global uncaught-exception handler is replaced and never restored

- **Severity:** High — confirmed defect.
- **File:** `app/src/main/java/com/openclaw/assistant/service/HotwordService.kt:142-176`,
  `onDestroy` at `:244-251`.
- **Root cause:** `onCreate` installs a handler that captures the service instance and
  forwards only non-Vosk crashes. `onDestroy` never restores the previous handler, so
  every service restart stacks a new handler over the old one.
- **Reproduction:** Start and stop hotword detection several times, then crash a
  non-Vosk thread.
- **User impact:** Old service instances stay reachable (leak). Crash reporting becomes
  order-dependent, and a Vosk crash in a dead instance can call into a destroyed
  service (`speechService`, `scope`).
- **Evidence:** No `Thread.setDefaultUncaughtExceptionHandler(previousHandler)` exists;
  `onDestroy` only cancels the watchdog, the receiver and the scope.
- **Recommended fix:** Store `previousHandler` in a field and restore it in
  `onDestroy`; make the handler static-safe (no service fields) or use a dedicated
  Vosk thread with its own handler.
- **Regression test proposal:** JVM test on a small `UncaughtHandlerInstaller` helper:
  install, uninstall, assert the previous handler is restored and installs are nested
  in the right order.

#### A5 — `currentCall`/`currentRunId` are shared by concurrent flows

- **Severity:** High — confirmed defect (concurrency), impact depends on use.
- **File:** `app/src/main/java/com/openclaw/assistant/backend/HermesApiServerClient.kt:55-56`,
  `:281`, `:315`, `:321`, `:334`, `:360`, `:370`, `:376`, `:408-409`, `:216-217`.
- **Root cause:** Two mutable fields hold "the" in-flight call and run for the whole
  client. Each flow sets them and clears them in `finally`. A second flow overwrites
  the first, and the first `finally` clears the second's values.
- **Reproduction:** Start a voice turn and a chat turn to the same backend (two
  `sendMessage` flows on one client), then press stop on one.
- **User impact:** `stopCurrentRun()` can cancel the wrong HTTP call, or no call. The
  server-side stop can target a run id that no longer belongs to the stream. A
  cancelled run can leave a stale job and a second assistant message for one user
  turn.
- **Evidence:** Field writes at 281/334/376; clears at 321/360/408-409; the stop path
  reads both fields at 210-218. No lock, no per-call token.
- **Recommended fix:** Keep a map of active calls keyed by a per-flow id, return the id
  from `sendMessage` (or hold it in `AgentSendOptions`), and let the caller stop that
  one id. At minimum, compare identity before clearing (`if (currentCall === call)`).
- **Regression test proposal:** Two concurrent flows with a fake OkHttp interceptor;
  assert that stopping flow B does not cancel flow A, and that the run-id stop request
  carries B's run id.

### MEDIUM

#### A6 — A truncated stream is reported as a complete answer

- **Severity:** Medium — confirmed defect.
- **File:** `HermesApiServerClient.kt:315`, `:488`.
- **Root cause:** When the socket ends without `[DONE]`, `finish_reason` or
  `run.completed`, the loop falls through to `emit(AgentEvent.Completed(collected))`.
- **Reproduction:** Kill the server or the Wi-Fi during a streamed reply.
- **User impact:** The partial answer is shown, saved and spoken as a finished reply.
  The user cannot tell it was cut off.
- **Evidence:** Both stream loops end with an unconditional `Completed`.
- **Recommended fix:** Track a `sawTerminator` flag. Without it, emit
  `AgentEvent.Error("stream ended early")` and keep the partial text as a recoverable
  fragment.
- **Regression test proposal:** `HermesApiServerClientHttpTest`: a mock SSE body that
  ends mid-message must yield `Error`, not `Completed`.

#### A7 — No idle timeout on the chat stream

- **Severity:** Medium — confirmed risk (depends on the network path).
- **File:** `HermesApiServerClient.kt:539` (`readTimeout(0, SECONDS)`).
- **Root cause:** The read timeout is disabled for streaming; nothing else bounds the
  wait.
- **Reproduction:** Accept a TCP connection, then send nothing (half-open link, or a
  proxy that stalls).
- **User impact:** "Thinking" stays on forever with no error and no cancel prompt. The
  voice path has `VoiceListenWatchdog`; the chat path has nothing.
- **Evidence:** Only `connectTimeout` and `writeTimeout` are set.
- **Recommended fix:** Keep `readTimeout(0)` for SSE but wrap the collect in an idle
  watchdog (for example 60 s without a byte) that cancels the call and surfaces a
  retry.
- **Regression test proposal:** Mock client that sends one event then stalls; assert
  the idle watchdog fires and the flow ends with an error.

#### A8 — Cleartext HTTP is allowed app-wide while a Bearer token is sent

- **Severity:** Medium — confirmed configuration; impact depends on the deployment.
- **Files:** `app/src/main/AndroidManifest.xml:92`
  (`android:usesCleartextTraffic="true"`),
  `app/src/main/res/xml/network_security_config.xml:3`
  (`cleartextTrafficPermitted="true"`),
  `HermesApiServerClient.kt:530` area (`authed`, `Authorization: Bearer`).
- **Root cause:** Cleartext is permitted everywhere because Hermes commonly runs on a
  LAN address, and the client sends the API key on every request.
- **Reproduction:** Configure `http://192.168.x.x:port` with an API key on a shared or
  hostile Wi-Fi.
- **User impact:** The API key and all chat content are readable and changeable on the
  local network. Android gives no warning for this in-app traffic.
- **Evidence:** Manifest flag plus base config allow all cleartext; token is attached
  to every request by `authed`.
- **Recommended fix:** Prefer HTTPS, and keep a per-host cleartext exception only for
  private ranges (`10/8`, `172.16/12`, `192.168/16`, `.local`). Warn the user when a
  cleartext key is saved.
- **Regression test proposal:** Instrumented test or manifest assertion test that the
  base config denies cleartext and only the private-range domain config allows it.

#### A9 — TOFU certificate pinning is dead code

- **Severity:** Medium — confirmed dead code; the security feature is absent.
- **File:** `app/src/main/java/com/openclaw/assistant/backend/TofuCertPinStore.kt:45`
  (`pinner()`); no call site in the repository (grep for `TofuCertPinStore` and
  `pinner(` finds only this file).
- **Root cause:** The store was written but the OkHttp client never installs its
  `CertificatePinner`, and nothing calls `captureIfAbsent`.
- **Reproduction:** Connect to an HTTPS backend through a proxy with a valid CA; no pin
  check occurs.
- **User impact:** The documented MITM defence for a paired backend does nothing. The
  KDoc implies protection that does not exist.
- **Evidence:** `HermesApiServerClient.defaultHttpClient` (534-541) builds a plain
  client with no pinner and no interceptor.
- **Recommended fix:** Wire the pinner into the Hermes HTTP client (after capture) or
  remove the class and the claim. Do not leave a false security promise.
- **Regression test proposal:** OkHttp `MockWebServer` with a self-signed chain: first
  connection captures and succeeds, second connection with a different chain fails.

#### A10 — Recognized speech text is written to logcat

- **Severity:** Medium — confirmed privacy defect.
- **File:** `HotwordService.kt:617` (`Log.e(TAG, "Hotword detected! Text: $text")`),
  `:613` (`debugLog("heard: \"$text\"…")` → `HotwordDebugLogger`, 60-entry ring).
- **Root cause:** Leftover debugging. The `Log.e` is unconditional; the debug ring is
  gated by a setting.
- **Reproduction:** Say the wake word, then read logcat or a bug report.
- **User impact:** User speech leaves the app in plain text. It also sits in memory for
  the debug UI.
- **Evidence:** Line 617 has no `BuildConfig.DEBUG` guard and no length limit.
- **Recommended fix:** Log only the target and the confidence. Keep text behind the
  existing debug setting, or hash it.
- **Regression test proposal:** Static check in the test suite that no
  `Log.*` call interpolates `text`/`hypothesis` in `HotwordService`; or a lint custom
  rule.

#### A11 — The Chat screen keeps the microphone in the background without a microphone foreground service

- **Severity:** Medium — confirmed logic; runtime effect not verified here.
- **Files:** `ChatActivity.kt:251-262` (`onPause` skips stop when
  `isVoiceSessionActive()`), `ChatViewModel.kt:1604-1610`,
  `SessionForegroundService` started only from `OpenClawSession.onShow` (`:299`).
- **Root cause:** The "keep talking with the screen off" design is applied to the Chat
  screen too, but only the assistant overlay starts the microphone-type foreground
  service.
- **Reproduction:** Start Voice Mode on the Chat screen, press Home while the assistant
  is thinking or speaking.
- **User impact:** On Android 14+ the process may be frozen or the mic start refused;
  the privacy indicator can stay on with no visible UI. Battery and privacy risk.
- **Evidence:** `isVoiceSessionActive` returns true for `isThinking`/`isSpeaking`;
  `onPause` returns early; no `SessionForegroundService.start` call in `ChatActivity`.
- **Recommended fix:** Start `SessionForegroundService` from `ChatViewModel` before
  opening the microphone, or stop the capture on `onPause` in the Chat screen.
- **Regression test proposal:** Instrumented/lifecycle test: `onPause` with an active
  voice session must leave either a running microphone FGS or a stopped capture.

#### A12 — A new `TTSManager` per Activity recreation, and no shutdown

- **Severity:** Medium — confirmed resource leak.
- **Files:** `ChatActivity.kt:168` (`initializeTTS()` in `onCreate`), `:264-273`
  (`onDestroy` does nothing for TTS), `ChatViewModel.kt:485-494`.
- **Root cause:** The ViewModel outlives the Activity, but `onCreate` replaces its
  `ttsManager` with a new instance each time. The old one is never `shutdown()`.
- **Reproduction:** Rotate the Chat screen ten times, then inspect audio focus and
  engine bindings.
- **User impact:** Repeated Android TTS engine bindings, audio focus churn, possible
  double speech if an old manager still speaks. On MIUI-like ROMs this shows as "TTS
  stops working after a while".
- **Evidence:** `initializeTTS()` assigns a new `TTSManager` unconditionally; the
  `onDestroy` comment says "TTSManager is managed by ViewModel", and `onCleared` does
  not shut it down.
- **Recommended fix:** Initialize once and reuse (`if (ttsManager == null)`); call
  `shutdown()` in `onCleared()`.
- **Regression test proposal:** Unit test on the ViewModel with a fake manager factory:
  two `initializeTTS()` calls create one instance; `onCleared()` shuts it down once.

#### A13 — S6 pause leaves the session state at LISTENING

- **Severity:** Medium — confirmed state inconsistency.
- **Files:** `ChatViewModel.kt:1177-1190`, `OpenClawSession.kt:662-672`;
  `isVoiceSessionActive` at `ChatViewModel.kt:1604`; `VoiceSessionGuard` state is not
  updated on pause.
- **Root cause:** The pause path only ends the capture. It does not mark the session
  idle or processing, and does not tell the UI that the microphone is closed.
- **Reproduction:** Hands-free loop, ask a long question, stay silent until the reply
  starts, then check the orb and `isVoiceSessionActive()`.
- **User impact:** The orb can show "listening" with the microphone closed, the
  wakelock is held, and `onPause` keeps hotword detection paused for the whole reply.
- **Evidence:** Only `_uiState.isListening=false` is set; no `markIdle()`/`markProcessing()`.
- **Recommended fix:** Mark the session PROCESSING when pausing for a reply, and set a
  dedicated UI state (for example `waitingForReply`) so the orb matches reality.
- **Regression test proposal:** Pure test on the pause decision: after
  `PAUSE_FOR_REPLY`, `isPausedForReply()` is true and the session state is
  PROCESSING/IDLE, never LISTENING.

#### A14 — S6 pause is never resumed when TTS fails

- **Severity:** Medium — suspected risk (needs a failing TTS engine).
- **Files:** `ChatViewModel.kt:1442-1497`, `OpenClawSession.kt:1328-1345`.
- **Root cause:** The resume branch is `if (success && …)`. A TTS error takes the
  `else` branch, which only releases the wake lock. The pause recorded by the gate is
  never consumed, so no one reopens the microphone.
- **Reproduction:** Disable or break the TTS engine mid-reply (for example revoke the
  engine, or use a provider with a bad key) while paused for a reply.
- **User impact:** The hands-free loop stops silently. The user must tap the mic again.
- **Evidence:** `success` comes from `speakWithTTSManager`; the `else` path has no
  resume and no gate release.
- **Recommended fix:** On reply end, claim the resume even when TTS failed (speak
  nothing, listen again), or release the pause and return to a clear idle state.
- **Regression test proposal:** Pure gate test: `onSilenceWhileBusy` → `onReplyFinished`
  returns true (claim), and a "reply failed" variant must not leave
  `isPausedForReply()` true.

#### A15 — Cue playback races its own release

- **Severity:** Medium (low probability) — confirmed race.
- **File:** `app/src/main/java/com/openclaw/assistant/speech/VoiceCuePlayer.kt:88-110`
  (play thread), `:113-124` (`stop()`).
- **Root cause:** `playBlocking` sleeps for the cue duration and then uses
  `localTrack`. `stop()` can release the same `AudioTrack` from another thread in the
  meantime; the `finally` block releases again.
- **Reproduction:** Call `play(LISTENING)` and `stop()` within the cue duration
  (normal on barge-in and on Voice Mode close).
- **User impact:** `IllegalStateException` noise, audio focus abandoned while TTS or
  STT owns it, and a cue that is cut off.
- **Evidence:** `Thread.sleep` at line 100; `release()` in `stop()` at 121; the two
  paths share `track`.
- **Recommended fix:** Keep the track owned by the playing thread only; `stop()` should
  set a generation flag and let the player thread release. Never release from two
  threads.
- **Regression test proposal:** JVM test with a fake track: `stop()` during playback
  must result in one release and no exception.

### LOW

#### A16 — Gateway reply path busy-polls for up to 60 seconds

- **Severity:** Low — confirmed inefficiency.
- **File:** `app/src/main/java/com/openclaw/assistant/backend/PrimaryBackendDispatcher.kt:150-175`.
- **Root cause:** The legacy gateway path compares assistant message counts in a loop
  with `delay(250)` and a 60 s `withTimeout`, instead of waiting on a flow.
- **Reproduction:** Use an OpenClaw Gateway backend and send a message.
- **User impact:** 4 wake-ups per second for up to a minute; CPU and battery cost. It
  also relies on count-diffing, so a replayed message can be missed or matched twice.
- **Recommended fix:** Collect `chatMessages` with `first { … }` inside the timeout.
- **Regression test proposal:** None needed beyond the Stage 2 removal; keep as a note.

#### A17 — Backend mode is captured once per ViewModel

- **Severity:** Low — confirmed .
- **File:** `ChatViewModel.kt:128` (`useNodeChat` is a `val`), `:194` (`if (useNodeChat)`
  in `init`).
- **Root cause:** The collectors for NodeRuntime start only if the mode matched at
  construction time.
- **Reproduction:** Change the Primary backend type while the chat screen stays alive.
- **User impact:** The screen keeps the old mode until it is recreated; messages can go
  to the wrong path.
- **Recommended fix:** Rebuild the collectors when the resolved backend type changes.
- **Regression test proposal:** ViewModel test with a fake backend repository that
  flips the type.

#### A18 — Watchdog value has no operator control

- **Severity:** Low — accepted in this stage.
- **Files:** `speech/VoiceListenWatchdog.kt:14-27`, `SettingsRepository.kt:202-217`.
- **Root cause:** Documented as an internal preference; no screen reads or writes it.
- **Impact:** Support cannot tune the 120 s default without a new build.
- **Fix (later):** Add it to the Voice settings screen in a UI-approved stage.

#### A19 — Endpoint winner cache never expires

- **Severity:** Low — confirmed .
- **File:** `backend/HermesEndpointRacer.kt:96-108` (`HermesEndpointSelection`).
- **Root cause:** The winning URL is remembered for the process lifetime and only
  refreshed by a new race, which runs only when more than one candidate exists.
- **Reproduction:** Move from home Wi-Fi (LAN URL wins) to mobile data (LAN URL dead).
- **User impact:** Requests keep going to the dead LAN URL and fail until a health check
  or a settings edit triggers a new race.
- **Recommended fix:** Re-race on connection failure, or expire the entry after a few
  minutes or on network change.

#### A20 — Four network stacks for one user action

- **Severity:** Low (architecture) — confirmed .
- **Files:** `api/OpenClawClient.kt`, `backend/OpenClawAdapters.kt`,
  `backend/OpenClawCronApi.kt`, `backend/HermesApiServerClient.kt`,
  `gateway/GatewaySession.kt`, `node/NodeRuntime.kt`.
- **Root cause:** The OpenClaw era code is still present next to the Hermes client.
- **Impact:** Duplicate parsing, duplicate authentication handling, and different
  timeout behaviour for the same action. It is also where A5 and A7 hide.
- **Fix:** Stage 2 removes the OpenClaw paths. Do not delete them in this audit.

---

## 4. Confirmed defects vs suspected risks

**Confirmed (read directly in code, no device needed):**
A1, A2, A3, A4, A5, A6, A8, A9, A10, A11 (logic), A12, A13, A15, A16, A17, A19, A20.

**Suspected (a condition or device behaviour must hold):**
A7 (needs a stalled network path), A14 (needs a failing TTS engine), A11 (device
effect: Android 14 background mic policy), A5 (needs two concurrent sends).

**Not defects, checked and rejected:**
- S1 locking: `SpeechCaptureLifecycle` uses one lock; start/stop cannot interleave.
- S2 exactly-once: `release()` returns the recognizer once; a failed guard finish does
  not skip destruction.
- S3 deadlock: the main-thread path never waits; the off-main path waits in bounded
  slices. No unbounded block exists after the follow-up.
- Duplicate assistant text on a normal finish: `Completed` returns from the flow
  immediately, so the loop cannot emit twice.
- SSE parsing: `readUtf8Line` strips `\r`; comments are skipped; multi-line `data` is
  joined with `\n`.

---

## 5. S3 and S6 — detailed analysis

### 5.1 S6: every listening resume path

| # | Path | File:line | Claims the gate? | Correct? |
| --- | --- | --- | --- | --- |
| 1 | Chat, reply already spoken while streaming | ChatViewModel:919 | yes | yes |
| 2 | Chat, TTS disabled | ChatViewModel:951 | yes | yes |
| 3 | Chat, reply spoken by `speak()` | ChatViewModel:1442-1480 | **no** | **A2** |
| 4 | Chat, `stopSpeaking()` (user stops TTS) | ChatViewModel:1540 area | no (user action) | yes |
| 5 | Chat, `interruptAndListen()` | ChatViewModel:1610 area | no (user/barge-in) | yes |
| 6 | Chat, graceful silence restart | ChatViewModel:1192 | not a reply resume | yes |
| 7 | Overlay, TTS disabled | OpenClawSession:1176 | yes | yes |
| 8 | Overlay, reply spoken | OpenClawSession:1335 | yes | yes |
| 9 | Overlay, `stopSpeaking`/`interruptAndListen` | OpenClawSession:1210/1240 area | no (user action) | yes |
| 10 | Overlay, watchdog while busy | OpenClawSession:715-722 | pause only, no claim | yes (no reply end remains) |

**Stale turn protection.** A turn id comes from `beginTurn()` at job start
(`ChatViewModel.kt:1072`, `OpenClawSession.kt:571`). A silence report is passed with
its turn id (`1156`, `645`). A mismatch returns `IGNORED`, so a late report from an
older capture cannot pause or resume a newer turn. This part is correct.

**Order A (silence first).** Pause is recorded once; the reply end claims the one
resume. Correct in paths 1, 2, 7 and 8.

**Order B (reply end first).** The reply end claims the resume and starts a new turn.
The late silence carries the old turn id and is ignored. If the resume was blocked by
policy, the silence finds `resumeClaimed=true` and returns `CONTINUE_LOOP`, so the
existing graceful-restart branch runs once. Correct.

**Residual gaps.** A2 (path 3 has no claim), A13 (session state), A14 (TTS failure).

### 5.2 S3: bounded wait, no overlap

- Wait mechanism: `RecognizerReleaseGate` (`speech/RecognizerReleaseGate.kt`), 250 ms
  slices, 2 s deadline, counted releases.
- Main-thread path: `SpeechRecognizerManager.kt:449-452` calls the action directly, so
  the main thread never waits. No deadlock is possible on that path.
- Off-main path: `:471-490` loops while `latch.count > 0`, asking the gate for the next
  slice. On timeout or interrupt it stops waiting and leaves the release pending.
- Overlap prevention: `startListening` refuses a new capture while
  `releaseGate.isPending()` (`:159-171`), so an old and a new recognizer cannot overlap
  inside one manager.
- Late completion: `completeRelease()` in a `finally` (`:446`) clears the pending count,
  so the next start works again.
- Known limitation: if the main thread never runs again, captures are refused until the
  process ends. This is the documented safe choice (no overlap), not a block.
- Residual gap: the gate is per manager, so it does not protect across the two manager
  instances (A3). A new manager starts with an empty gate even if an old release is
  still queued.

---

## 6. Test coverage gaps

| Area | Current coverage | Gap |
| --- | --- | --- |
| Capture ownership | `SpeechCaptureLifecycleTest` (6), `MicrophoneCaptureTest` | No wiring test; no two-manager test (A3). |
| Release wait | `RecognizerReleaseGateTest` (7) | The manager's use of the gate is untested (needs Robolectric). |
| Silence policy | `ContinuousVoicePolicySilenceTest` (3) | Policy only, not wiring. |
| Resume gate | `VoiceTurnResumeGateTest` (7) | Pure gate only; the missing claim at A2 is invisible to it. |
| Watchdog | `VoiceListenWatchdogTest` (3) | The session-side timeout path is untested. |
| SSE | `HermesApiServerClientHttpTest` | Single-flow only; no truncation, no concurrency (A5, A6), no idle timeout (A7). |
| Services | none | HotwordService (A4, A10), SessionForegroundService, OpenClawSession untested on JVM. |
| Activity lifecycle | none | A1, A11, A12 cannot be caught by the current suite. |
| Security | none | Cleartext policy, pin wiring, log content (A8, A9, A10) have no test. |

Suite state at audit time (HEAD `9245473e`): `:app:testStandardDebugUnitTest` = **408
tests, 0 failures, 0 errors, 3 skipped** (the 3 skipped are live Hermes tests that need
`API_SERVER_URL`/`API_SERVER_KEY`). APK: `app/build/outputs/apk/standard/debug/
openclaw-e7297072-dirty-debug.apk`, 98,708,175 bytes.

Static analysis: `:app:lintStandardDebug` was started and **did not finish**. The Gradle
daemon disappeared at about four minutes (out of memory in this VM). No lint report was
produced. This is recorded as "not verified", not as "no findings".

---

## 7. Recommended remediation order

1. **A2** — one condition, and it is the difference between the claimed S6 guarantee and
   the actual code. Blocks Stage 1 approval.
2. **A1** — a reply that outlives its ViewModel can speak and reopen the microphone.
3. **A3** — one process-wide microphone owner. This closes the S1/S2 class of defect at
   the level above the manager.
4. **A5, A4** — shared call state and the global crash handler; both corrupt state that
   is hard to reproduce later.
5. **A6, A7, A14** — make a broken stream and a broken TTS visible instead of silent.
6. **A10, A8, A9** — privacy and transport: stop logging speech, constrain cleartext,
   and either wire or remove the pin store.
7. **A11, A12, A13, A15** — lifecycle and state cleanup.
8. **A16-A20** — cleanup, most of it removed by Stage 2.

Each fix should land with the regression test named in its finding. Do not batch A1-A3
into one commit: they touch different owners and need separate evidence.

---

## 8. Areas that could not be verified here

- **Any Android runtime behaviour.** No phone and no emulator were available. Nothing in
  this report was observed on a device: not microphone ownership, not the privacy
  indicator, not TTS, not the wake word, not background microphone policy.
- **Hermes server behaviour.** Session continuity (`session_id`, `conversation_history`),
  run cancellation semantics and error payloads are inferred from the Android client
  only. The server repository was not available.
- **TLS and pinning.** Pinning is not wired (A9), so it cannot be tested as a behaviour.
- **Lint and other static analysis.** Killed by an out-of-memory daemon (see section 6).
- **Memory and leak profiling.** No heap dump or profiler run.
- **Release build and R8.** Only the standard debug variant was built.
- **Wear module, bridge server, NodeRuntime gateway path.** Read only at call sites; not
  audited in depth and out of Stage 1 scope.
- **Concurrency proof.** The JVM race tests (200 and 400 iterations) found no failure,
  but they are not a proof of absence.

---

End of audit. No production code was changed. No fix was implemented. Stage 2 was not
started.
