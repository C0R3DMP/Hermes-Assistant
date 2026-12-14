# Voice Mode QA — real-device checklist for `7b5f412`

Status: **NOT RUN on a real device.** No Android phone or emulator is connected to
the build machine. The build machine has no `/sdcard`, no `/storage/emulated/0`
and `adb devices` returns an empty list. Every result below is blank on purpose.
Fill it in only after you run the test on the phone.

The checklist covers commit `7b5f412` (Voice Mode: voice screen, streaming
speech, new TTS and cues).

## 1. Build under test

| Item | Value |
| --- | --- |
| APK | `artifacts/openclaw-7b5f412-debug.apk` |
| Size | 120,175,379 bytes |
| SHA-256 | `bf7398b44963395354ecb11637b11db90a548da5d6af46f5070b3cef5528249a` |
| Package | `com.openclaw.assistant.debug` |
| Version name | `7b5f412` |
| Version code | `6` |
| minSdk / targetSdk / compileSdk | 26 / 34 / 35 |
| Signer | Android Debug, SHA-256 `3a61d889f94e65aa439fd371738955c8dec731358d98be1bd615e570319a461b` |
| Build variant | `standardDebug`, debuggable |

The SHA-256 above was computed on the build machine and matches the value in the
request. It is **not** a checksum read back from the phone.

## 2. Transfer to the phone

Run these commands on a computer that has the phone connected by USB and `adb`
installed. The build machine cannot do this.

```bash
adb devices
adb push artifacts/openclaw-7b5f412-debug.apk /sdcard/Download/openclaw-7b5f412-debug.apk
adb shell sha256sum /sdcard/Download/openclaw-7b5f412-debug.apk
```

Expected output of the last command:

```
bf7398b44963395354ecb11637b11db90a548da5d6af46f5070b3cef5528249a  /sdcard/Download/openclaw-7b5f412-debug.apk
```

If `sha256sum` is not present on the phone, compare the file size
(`adb shell stat -c %s ...` → `120175379`) and install with
`adb install` (which verifies the APK signature) instead.

## 3. Install without losing app data

Compatibility check from the two APK files, done on the build machine:

| Check | Previous APK `f91f99d` | New APK `7b5f412` | Result |
| --- | --- | --- | --- |
| Package name | `com.openclaw.assistant.debug` | `com.openclaw.assistant.debug` | same |
| Signing certificate | `3a61d889…a461b` | `3a61d889…a461b` | same |
| Version code | 5 | 6 | higher |
| targetSdk | 34 | 34 | same |

The app can update in place and keep its data. Do **not** uninstall the old app.

```bash
# Update in place, data is kept:
adb install -r artifacts/openclaw-7b5f412-debug.apk

# Optional: back up app data first. The build is debuggable, so run-as works:
adb exec-out run-as com.openclaw.assistant.debug tar -cf - databases shared_prefs \
  > openclaw-debug-backup.tar
```

After the install, check:

```bash
adb shell dumpsys package com.openclaw.assistant.debug | grep versionName
```

Expected: `versionName=7b5f412`. Then open the app and confirm that the earlier
chat sessions are still in the list.

If the previous install used a different certificate (for example a release
build, or a debug build from another computer), the update fails with
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Do not uninstall in that case. Export the
chats from the old app first, or install on a second device.

## 4. Prepare the phone

1. Install a TTS engine with Arabic and Turkish voice data (Google TTS:
   Settings → Accessibility → Text-to-speech output → Install voice data).
2. Grant the microphone permission. Turn off battery optimisation for the app.
3. Set media volume to about 50%. Set the ringer to normal for most tests.
4. In app settings: TTS on, Voice Cues on, speech silence timeout default.
5. Start a log capture before each test:

```bash
adb logcat -c
adb logcat -v time | grep -E "ChatViewModel|AndroidTTSProvider|VoiceCue|OpenClawSession|SpeechRecognizer"
```

## 5. Manual test checklist

Fill the Result column with Pass, Fail, or Blocked, and add the log lines or a
screen recording for each Fail. All results are currently blank: no test was run.

### Language

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| L1 | Arabic recognition | Set Speech Language to Arabic. Open Voice Mode. Say «مرحبا، كيف حالك؟» | The transcript shows the Arabic sentence. The reply arrives. | |
| L2 | Arabic TTS | Continue from L1. Listen to the reply. | The reply is read with an Arabic voice, even if the reply has English words. | |
| L3 | Turkish recognition | Set Speech Language to Turkish. Say «Merhaba, bugün nasılsın?» | The transcript shows the Turkish sentence with ç, ğ, ı, ö, ş, ü intact. | |
| L4 | Turkish TTS | Continue from L3. Listen to the reply. | The reply is read with a Turkish voice. | |
| L5 | English recognition | Set Speech Language to English. Say "Hello, what is the weather today?" | Correct English transcript. | |
| L6 | English TTS | Continue from L5. Listen to the reply. | The reply is read with an English voice and normal speed. | |
| L7 | Mixed reply | Ask in English for an Arabic sentence, and the reverse. | Each spoken sentence uses the voice of its own script. No silent sentence. | |

Note: the spoken language comes from the reply text, not from the Speech
Language setting. A Turkish sentence with no Turkish-specific letter (ç, ğ, ı,
ö, ş, ü) is detected as English.

### Streaming and interruption

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| S1 | First-word latency | Ask for a long answer (4–8 sentences). Record the screen and the log. | Speech starts on the first complete sentence, before the whole reply is written. Record the time from the first reply token to the first audio. | |
| S2 | Sentence queue | Same long answer. | Sentences play in order, with no gap and no repeat. | |
| S3 | Stop button | While speaking, tap the round Stop button next to the microphone. | Audio stops at once. The state goes to Ready. The microphone does not open again. | |
| S4 | Mic interrupt | While speaking, tap the microphone. | Speech stops, the microphone opens, and the new request replaces the old one. | |
| S5 | Stop in text chat | Send a text message with TTS on. Tap Stop. | Same behaviour as S3. Text chat is not affected. | |

### Repeat and duplicate protection

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| D1 | Repeated phrase | Say the same short phrase twice in a row, quickly. | One user message. The second result is dropped. | |
| D2 | Recognizer repeat | Say one phrase and let the recognizer send a final result twice. | One user message. | |
| D3 | Normal repeat | Say the same phrase again after a pause of about 5 seconds. | Two user messages. The second one is sent. | |
| D4 | Text chat duplicate | Send the same text twice from the keyboard. | Two messages. Dedupe applies to voice only. | |

### Audio focus, calls, silent mode

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| A1 | Incoming call while speaking | Start a long spoken reply. Call the phone from another phone. | Speech stops or is cut by the call. The phone call audio is normal. | |
| A2 | After the call | End the call. Return to the app. | The app shows a sane state (Ready or Error, not stuck on Speaking). The microphone works again. | |
| A3 | Incoming call while listening | Open the microphone. Call the phone. | The microphone closes. No crash. | |
| A4 | Silent mode | Set the ringer to silent. Start a voice request. | No cue sounds. Speech is still audible if media volume is above zero. | |
| A5 | Vibrate mode | Set the ringer to vibrate. Start a voice request. | No cue sounds. | |
| A6 | Media volume zero | Set media volume to zero. Start a voice request. | No cue sounds. | |
| A7 | Cues off | Turn Voice Cues off. Start a voice request. | No cue sounds. | |
| A8 | Music ducking | Play music in another app. Start a spoken reply. | Music ducks or pauses during speech, then comes back. It does not stay muted. | |
| A9 | No loop | Start a slow request and wait 30 seconds. | Each cue plays once. No repeated ringing every few seconds. | |

### Closing Voice Mode

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| C1 | Close while recording | Open Voice Mode, start the microphone, tap X. | The microphone is released. The system microphone indicator goes off. No crash. | |
| C2 | Close while speaking | Start a long reply, tap X during speech. | Speech stops. The chat screen shows the reply as text. | |
| C3 | Close while thinking | Send a voice request, tap X before the reply starts. | The request is cancelled on the backend. The microphone closes. No speech starts after the close. Any text that already arrived stays in the chat as a partial reply. | |
| C4 | Screen off | Lock the screen during a voice request. | The session continues to the end of the reply (wake lock). | |

### Backend and continuity

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| B1 | Hermes selection | Open chat settings. Select the Hermes backend. Send a message. | The reply comes from Hermes. No error. | |
| B2 | Voice with Hermes | With Hermes selected, send a voice request. | Streaming reply and streaming speech work. | |
| B3 | Continuity | Ask a question, then a follow-up that needs the first answer ("and the second one?"). | The follow-up uses the same conversation. The answer makes sense. | |
| B4 | Restart | Close the app, reopen it, open the same session, ask a follow-up. | The history is still there. The follow-up works. | |
| B5 | Backend switch | Switch to another backend and back. Ask a follow-up. | The session and its history are kept. | |

### Regression

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| R1 | Text chat | Send and receive three messages with the microphone closed. | No voice UI opens. No unexpected speech. Streaming works. | |
| R2 | Rotation | Rotate the phone in Voice Mode and in the chat. | The state survives. No crash. | |
| R3 | Permission denied | Deny the microphone permission. Tap the microphone. | A clear message, no crash. | |

## 6. Known limits and open risks (from code review, not from a test)

- **No device test has been done.** The items above are unverified.
- Arabic and Turkish speech depend on the installed TTS voices. The app cannot
  check that the voice is present. If it is missing, the reply may be silent or
  read with the wrong accent.
- Cues stay silent in vibrate mode by design (`VoiceCuePolicy`).
- Language detection is a heuristic. A very short or unclear Latin text (for
  example "ok") stays unknown, and the app then uses the Speech Language
  setting as the fallback. A single rare English word that looks like a
  Turkish ending can still be misread.
- The system voice session (`OpenClawSession`) has no automated test for the new
  cue and audio focus changes.

## 7. Automated checks that already pass (not device validation)

These were run on the build machine at commit `7b5f412`, before this checklist.

| Check | Result |
| --- | --- |
| `:app:testStandardDebugUnitTest` | 279 tests, 0 failures, 3 skipped (live Hermes tests need environment variables) |
| `:app:compileStandardDebugKotlin` | Build successful |
| `:app:lintStandardDebug` | 0 errors, 729 warnings, 14 hints |
| `:app:assembleStandardDebug` | Build successful |

Voice-specific unit tests:

- `VoiceLanguageTest`: Arabic, Turkish and English detection, locale choice,
  sentence splitting.
- `StreamingSpeechCoordinatorTest`: stream text to sentence segments.
- `VoicePhaseTest`: UI state mapping.
- `VoiceCuePolicyTest`: setting, silent mode, vibrate mode and volume gates.
- `VoiceSessionGuardTest`: close during generation, close with queued speech,
  close during text chat, reopen after close, rapid open and close.

These tests use the JVM. They do not use the microphone, the speaker, a real
recognizer, a real TTS engine or a phone.

## 8. Milestone 3.2 — microphone release on a real device

Status: **NOT RUN on a real device.** The JVM tests prove the session state and
that a closed capture rejects late callbacks. Only a phone can prove that the
Android privacy indicator turns off.

Run these checks on Android 12 or newer, where the green microphone badge is
visible in the status bar.

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| M1 | X while listening | Open Voice Mode, speak, tap X during listening. | Badge goes off at once. No recognizer error in logcat. | |
| M2 | X while idle | Open Voice Mode, wait, tap X. | Badge never stays on. | |
| M3 | Back gesture | Open Voice Mode, then swipe back. | The sheet slides down and the badge goes off. | |
| M4 | Scrim tap | Open Voice Mode, tap outside the sheet. | Same as M3. | |
| M5 | Leave the chat | Start Voice Mode, press Home and open another app. | Badge goes off when the chat Activity is destroyed. | |
| M6 | Reopen quickly | Open, close, open Voice Mode five times fast. | One badge only while listening; no crash; no stale recognizer. | |
| M7 | Mute then close | Mute the microphone, then tap X. | Badge is off. Unmute in a new session works. |
| M8 | Language switch | Switch AR / EN / TR while listening. | Old capture closes, new one opens. Only one badge. | |
| M9 | System voice overlay | Open the assistant overlay, press X, then reopen. | Badge goes off after X and after the overlay is destroyed. | |
| M10 | RTL text | Set the device to Arabic. Read the hint line. | Arabic is right-aligned. Switch to English: the hint is LTR and the sentence "you pause." is not mirrored. | |
| M11 | Turkish | Speak Turkish in Auto mode. | Turkish text is LTR and the reply is spoken in Turkish. | |

If a badge stays on, run `adb shell dumpsys media.audio_flinger | grep -i record`
and check which client still records, then attach the logcat output.

## 9. Stage 1 — STT lifecycle fixes (S1–S7)

Status: **NOT RUN on a real device.** The JVM tests prove capture ownership,
exactly-once release, the silence policy and the watchdog default. Only a phone
can prove microphone ownership, TTS output, the privacy indicator and the wake
word.

| ID | Test | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| S1-1 | Concurrent start and stop | Open and close Voice Mode quickly five times. | No crash, one badge, no "refusing to start" loop. | |
| S1-2 | Stale capture release | Start, stop, start again during the first stop. | The new capture keeps the microphone; the old one does not close it. | |
| S1-3 | Exactly-once release | Stop the same capture with X, back and the scrim in turn. | No double release; the badge goes off once. | |
| S1-4 | Silence while THINKING | Ask a long question, stay silent while the reply is generated. | The reply still speaks and the microphone reopens after TTS. | |
| S1-5 | Watchdog default | Ask a question, then leave the phone locked and silent. | Listening ends after 120 s, as before. | |
| S1-6 | No microphone during TTS | Let a long reply play without speaking. | The privacy badge stays off while TTS speaks. | |
| S1-7 | Silence, then reply end | Stay silent while a long reply is generated. | The reply speaks, then the microphone opens exactly once. | |
| S1-8 | Reply end, then silence | Let the reply finish, then stay silent for one more turn. | One capture opens; no second capture opens from the late silence report. | |
| S1-9 | Blocked main thread | Not reproducible by hand; covered by the JVM tests of `RecognizerReleaseGate`. | No new capture starts while a release is still pending. | |

### S7 watchdog scope

The listening watchdog (`voiceListenWatchdogMs`, default 120 s) is an
**internal preference**. No screen shows or changes it, so this build always
uses the default. It is not a user-facing setting, and no UI was added in this
follow-up.
