# Stage 1 voice barge-in decision

Status: **Accepted** for Stage 1 (2026-12-18).
Scope: Android voice loop in `app/`. This decision is separate from the frozen
Stage 0 document. It does not change any Stage 0 decision.

## Decision

- After TTS finishes, the microphone reopens after one fixed delay of `350ms`
  (`ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS`).
- Stage 1 does not implement Auto Barge-in during TTS.
- Wake Word barge-in stays independent of this delay. It remains available on
  all devices and is not changed by this decision.
- Stage 1 removes the unused `shouldAllowAutoBargeIn` policy and its test.
- Stage 1 removes `AudioOutputDetector` and its five call sites.
- Stage 1 does not detect the active audio route and does not add a smaller
  headset delay. Both are deferred.

## Reason

A fixed `350ms` delay is simple and gives one behavior on every output route.
It is the same delay that the loop already used when no headset was connected.

`AudioOutputDetector` checked for connected output devices. It did not check
which device was the active audio route. A connected headset does not prove
that audio is routed to it. The `80ms` headset delay could therefore reopen the
microphone too early and increase the chance of speaker-to-mic echo pickup.

## Tradeoff

The `80ms` headset delay gave a faster handoff when audio was truly routed to a
headset. The tradeoff is a longer wait before listening resumes on a headset.
The fixed `350ms` delay accepts that longer wait to avoid relying on an
unreliable route signal.

The delay reduces the chance of echo pickup. It does not guarantee that echo is
prevented.

## Verification limit

No comprehensive test on real Android devices was done for this decision. The
behavior is checked by JVM tests and build checks only.
