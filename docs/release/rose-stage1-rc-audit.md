# Rose Stage 1 Release Candidate Audit

## Decision

**GO for local release candidate** (debug APK, no commit/push/merge/publish).

## Scope

Release Candidate Audit & stabilization on the existing working tree only.
No new features, architecture changes, Stage 2/3 work, server changes, or secret activation.

## Changes Made

1. Removed content-based deduplication of the current user turn:
   - `ChatViewModel.streamViaAgentClient` now always appends `AgentMessage.user(text)`.
   - `PrimaryBackendDispatcher.sendViaAgentClient` now always appends `AgentMessage.user(userText)`.
   - Call sites load history before persisting the current user turn, so the current turn is added exactly once.
2. Hardened `ChatRepository.getRecentContextMessages`:
   - Session-scoped snapshot via `ChatDao.getMessagesForSessionSync(sessionId)`.
   - Strict character budget; an oversized newest message is bounded in memory only.
   - Blank/partial messages are skipped.
   - Order is oldest to newest.
3. Removed `X-Hermes-Session-Key` from outbound requests:
   - `HermesApiServerClient.applySessionHeaders` no longer sends it.
   - `PrimaryBackendDispatcher` and `ChatViewModel` no longer put `hermesSessionKey` in `extra`.
   - Cross-conversation memory remains disabled by default.
4. STT privacy and diagnostics:
   - Debug logs no longer print spoken text (HotwordService, ChatController).
   - Diagnostic elapsed times use `SystemClock.elapsedRealtime()` instead of wall clock.
5. Added tests:
   - `ChatRepositoryContextTest` (3 tests).
   - `HermesApiServerClientTest` repeated user turn case.
   - Existing STT event mapping and MicrophoneCapture tests remain green.

## Verification

- Unit tests: 485 total, 0 failures, 0 errors, 3 skipped.
- Lint: `lintStandardDebug` BUILD SUCCESSFUL.
- Assemble: `assembleStandardDebug` BUILD SUCCESSFUL.
- APK signature: debug certificate, SHA-256 `4a9cf926b68ff9638cd8655aea0abf8b1106249d293e06be952816e74cb9fe0d`.
- Application ID: `com.openclaw.assistant.debug`.
- Version code: 62.
- APK: `hermes-stage1-final-rc-debug.apk`.
- APK SHA-256: `e2ec4392b3e1e9d339d104f89538313898a5a3ed830e75c7c2bdec9262abe4a3`.

## Known Issues / Deferred

- Base voice/STT endpointing issue is not proven fixed on a device or server; no narrow STT policy/timeout/350ms change was made.
- Cross-conversation memory across channels remains disabled by default; safe activation is deferred to the next stage.
- A late/duplicate STT result test at the Robolectric layer hit a harness null pointer when re-triggering on a released recognizer; coverage remains in `MicrophoneCaptureTest`.
- No server or device verification was available for `X-Hermes-Session-Key`/capabilities/pairing.

## Phone QA Checklist (manual)

- Continuity: repeated identical user text sends the current turn once.
- Session isolation: no history leak between sessions.
- Back/X closes voice session and stops microphone/reply.
- TTS resume and manual stop.
- Wake word ownership.
- Chat streaming cancellation.
- Room history and API fallback.
- Config/secrets/manifest permissions/cleartext/TOFU as previously audited.

## Resume Plan

- Keep this APK and prior APKs unchanged.
- Next stage may activate cross-memory only after capability detection and trusted-server gating.
- Do not commit/push/merge until owner approval.
