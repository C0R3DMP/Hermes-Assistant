package com.openclaw.assistant.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.service.voice.VoiceInteractionSession
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.LayoutInflater
import com.openclaw.assistant.BuildConfig
import com.google.firebase.crashlytics.FirebaseCrashlytics
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.openclaw.assistant.R
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.VoiceBackendSelector
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.api.OpenClawClient
import com.openclaw.assistant.speech.SpeechRecognizerManager
import com.openclaw.assistant.speech.TTSManager
import com.openclaw.assistant.speech.TTSState
import com.openclaw.assistant.speech.SpeechResult
import com.openclaw.assistant.speech.VoiceListenWatchdog
import com.openclaw.assistant.speech.TTSUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicBoolean
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import com.openclaw.assistant.ui.theme.OpenClawAssistantTheme
import com.openclaw.assistant.ui.voice.ContinuousVoicePolicy
import com.openclaw.assistant.ui.voice.VoiceModeCard
import com.openclaw.assistant.ui.voice.VoicePhase
import com.openclaw.assistant.ui.voice.VoiceSessionGuard
import com.openclaw.assistant.ui.voice.VoiceTurnResumeGate
import com.openclaw.assistant.ui.voice.LocalFastPathOutcome
import com.openclaw.assistant.ui.voice.LocalVoiceAvailability
import com.openclaw.assistant.ui.voice.LocalVoiceIntentDispatcher

/**
 * Voice Interaction Session
 * Handles actual voice interaction
 */
class OpenClawSession(
    context: Context,
    initialSessionArgs: Bundle? = null
) : VoiceInteractionSession(context),
    androidx.lifecycle.LifecycleOwner,
    androidx.savedstate.SavedStateRegistryOwner,
    androidx.lifecycle.ViewModelStoreOwner {

    companion object {
        private const val TAG = "OpenClawSession"
        private const val INITIAL_FILLER_DELAY_MS = 750L
        private const val INTERRUPT_LISTEN_DELAY_MS = 350L
    }

    private val settings = SettingsRepository.getInstance(context)
    private var sessionArgs: Bundle? = initialSessionArgs
    private val apiClient = OpenClawClient()
    private lateinit var speechManager: SpeechRecognizerManager
    private lateinit var ttsManager: TTSManager
    
    // Repository
    private val chatRepository = com.openclaw.assistant.data.repository.ChatRepository.getInstance(context)
    private var currentSessionId: String? = null
    
    private var scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var initialFillerPhraseJob: Job? = null
    private var auxiliarySpeechJob: Job? = null
    @Volatile private var ignoreNextTtsStop = false
    private val interruptReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != "com.openclaw.assistant.ACTION_INTERRUPT_TTS") return
            if (currentState.value != AssistantState.SPEAKING &&
                currentState.value != AssistantState.PREPARING_SPEECH) return
            Log.d(TAG, "Barge-in interrupt received in OpenClawSession")
            interruptAndListen()
        }
    }

    // UI State
    private var currentState = mutableStateOf(AssistantState.IDLE)
    private var displayText = mutableStateOf("")
    private var userQuery = mutableStateOf("") // User's spoken text
    private var partialText = mutableStateOf("")
    private var errorMessage = mutableStateOf<String?>(null)
    private var audioLevel = mutableStateOf(0f) // Audio level for visualization
    private var voiceLanguage = mutableStateOf("") // Listening language, empty = Auto

    private fun effectiveVoiceTarget(): String {
        val backends = com.openclaw.assistant.backend.BackendRepository
            .getInstance(context)
            .backends
            .value
        return VoiceBackendSelector.resolveVoiceTarget(
            explicitTarget = sessionArgs?.getString(OpenClawAssistantService.EXTRA_VOICE_TARGET),
            backends = backends,
            fallbackConnectionType = settings.wakewordConnectionType,
        )
    }

    private fun isOpenClawVoiceTarget(): Boolean {
        return effectiveVoiceTarget() == SettingsRepository.VOICE_TARGET_OPENCLAW
    }

    // WakeLock to keep CPU alive during voice conversation when screen is off
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        Log.e(TAG, "Session onCreate start")
        super.onCreate()
        
        // Initialize lifecycle and saved state here (once per session lifetime)
        try {
            savedStateRegistryController.performAttach()
        } catch (e: Exception) {
            Log.w(TAG, "SavedStateRegistry already attached?", e)
        }
        
        try {
            savedStateRegistryController.performRestore(null)
        } catch (e: Exception) {
            Log.w(TAG, "SavedStateRegistry already restored?", e)
        }

        try {
            lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_CREATE)
        } catch (e: Exception) {
             Log.w(TAG, "Lifecycle ON_CREATE failed", e)
        }

        speechManager = SpeechRecognizerManager(context)
        ttsManager = TTSManager(context)
        val initialized = ttsManager.initializeCurrentProvider()
        Log.e(TAG, "Session TTS: initialized=$initialized ready=${ttsManager.isReady()} error=${ttsManager.getErrorMessage()}")
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            interruptReceiver,
            android.content.IntentFilter("com.openclaw.assistant.ACTION_INTERRUPT_TTS"),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private val lifecycleRegistry = androidx.lifecycle.LifecycleRegistry(this)
    private val savedStateRegistryController = androidx.savedstate.SavedStateRegistryController.create(this)
    
    // Audio Cue (short, non-looping, follows the Voice Cues setting)
    private val toneGenerator = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 100)
    private val toneGeneratorReleased = AtomicBoolean(false)
    private val voiceCues = com.openclaw.assistant.speech.VoiceCuePlayer(context.applicationContext)

    private fun playTone(tone: Int, durationMs: Int = -1) {
        if (toneGeneratorReleased.get()) return
        try {
            if (durationMs == -1) toneGenerator.startTone(tone)
            else toneGenerator.startTone(tone, durationMs)
        } catch (e: RuntimeException) {
            Log.w(TAG, "ToneGenerator already released", e)
        }
    }

    // AudioFocus management
    private var audioFocusRequest: android.media.AudioFocusRequest? = null

    // Session foreground service keeps process alive during conversation (prevents MIUI/HyperOS freeze)

    override val lifecycle: androidx.lifecycle.Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: androidx.savedstate.SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    override fun onCreateContentView(): View {
        Log.e(TAG, "Session onCreateContentView")
        val composeView = ComposeView(context).apply {
            Log.e(TAG, "Initializing ComposeView with owners")
            // Set ViewTree owners using extensions
            try {
                setViewTreeLifecycleOwner(this@OpenClawSession)
                setViewTreeViewModelStoreOwner(this@OpenClawSession)
                setViewTreeSavedStateRegistryOwner(this@OpenClawSession)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to set ViewTree owners", e)
            }
            
            setContent {
                AssistantUI(
                    state = currentState.value,
                    displayText = displayText.value,
                    userQuery = userQuery.value,
                    partialText = partialText.value,
                    errorMessage = errorMessage.value,
                    audioLevel = audioLevel.value,
                    languageTag = voiceLanguage.value,
                    continuousVoiceLoop = continuousVoiceLoop.value,
                    isMicMuted = isVoiceMicMuted.value,
                    onLanguageSelected = { tag ->
                        val next = tag?.trim()?.takeIf { it.isNotEmpty() } ?: ""
                        val changed = next != voiceLanguage.value
                        voiceLanguage.value = next
                        settings.speechLanguage = next
                        val current = currentState.value
                        if (changed && (current == AssistantState.LISTENING ||
                                current == AssistantState.PROCESSING)) {
                            startListening()
                        }
                    },
                    onToggleContinuousLoop = {
                        val next = !continuousVoiceLoop.value
                        continuousVoiceLoop.value = next
                        settings.continuousVoiceLoop = next
                    },
                    onToggleMic = {
                        if (!isVoiceMicMuted.value) {
                            if (currentState.value == AssistantState.SPEAKING ||
                                currentState.value == AssistantState.PREPARING_SPEECH) {
                                interruptAndListen()
                            } else {
                                isVoiceMicMuted.value = true
                                stopVoiceListening()
                            }
                        } else {
                            isVoiceMicMuted.value = false
                            when (currentState.value) {
                                AssistantState.SPEAKING, AssistantState.PREPARING_SPEECH -> interruptAndListen()
                                else -> startListening()
                            }
                        }
                    },
                    onStopSpeaking = { stopSpeaking() },
                    onClose = {
                        closeFromUser()
                    },
                    onRetry = { startListening() }
                )
            }
        }
        return composeView
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        sessionArgs = args

        // Recreate scope if it was cancelled by a previous onHide()
        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        }
        isUserDismissed = false
        isClosedByUser = false
        isVoiceMicMuted.value = false
        continuousVoiceLoop.value = settings.continuousVoiceLoop
        voiceLanguage.value = settings.speechLanguage
        voiceSession.open()

        // Ensure any existing SpeechRecognizerManager is cleaned up before creating a new one
        if (this::speechManager.isInitialized) {
            try {
                speechManager.destroy()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to destroy existing SpeechRecognizerManager before recreation", e)
            }
        }
        speechManager = SpeechRecognizerManager(context)

        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_RESUME)

        // Start foreground service to keep process alive during conversation (screen off)
        SessionForegroundService.start(context)

        Log.d(TAG, "Session shown with flags: $showFlags")

        // PAUSE Hotword Service to prevent microphone conflict
        sendPauseBroadcast()
        
        // SESSION MANAGEMENT
        if (isOpenClawVoiceTarget()) {
            // Gateway mode: manage session on the gateway side, not in local DB
            val nodeRuntime = (context.applicationContext as OpenClawApplication).nodeRuntime
            if (!settings.resumeLatestSession) {
                // Start a fresh gateway session with a human-readable label
                val newKey = java.util.UUID.randomUUID().toString()
                val timeStr = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                val label = String.format(context.getString(R.string.default_session_title_format), timeStr)
                nodeRuntime.switchChatSession(newKey)
                scope.launch { nodeRuntime.patchChatSession(newKey, label) }
            }
            // resumeLatestSession ON → keep the current active gateway session as-is
        } else {
            scope.launch {
                try {
                    val latestSession = if (settings.resumeLatestSession) chatRepository.getLatestSession() else null
                    if (latestSession != null) {
                        currentSessionId = latestSession.id
                        Log.d(TAG, "Resuming latest session: $currentSessionId")
                    } else {
                        currentSessionId = chatRepository.createSession(title = String.format(context.getString(R.string.default_session_title_format), java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())))
                        Log.d(TAG, "Created new session: $currentSessionId")
                    }

                    // Store this ID in settings so ChatActivity and API calls use it
                    currentSessionId?.let { settings.sessionId = it }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to handle session", e)
                    if (BuildConfig.FIREBASE_ENABLED) {
                        FirebaseCrashlytics.getInstance().recordException(e)
                    }
                }
            }
        }
        
        val backends = com.openclaw.assistant.backend.BackendRepository.getInstance(context).backends.value
        val target = effectiveVoiceTarget()
        val nodeRuntime = (context.applicationContext as OpenClawApplication).nodeRuntime
        val selectedBackendId = VoiceBackendSelector.selectBackendId(
            voiceTarget = target,
            backends = backends,
            gatewayHealthy = nodeRuntime.chatHealthOk.value,
        )
        val selectedBackend = backends.firstOrNull { it.id == selectedBackendId }

        // Check settings or configured backend repository
        if (selectedBackend == null && !settings.isConfigured()) {
            currentState.value = AssistantState.ERROR
            errorMessage.value = context.getString(R.string.error_config_required)
            displayText.value = context.getString(R.string.config_required)
            return
        }

        // Only fail fast on Gateway health when the active voice target actually uses OpenClaw Gateway
        if (target == SettingsRepository.VOICE_TARGET_OPENCLAW) {
            val needsGateway = selectedBackend?.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_GATEWAY ||
                (selectedBackend == null && settings.connectionType == SettingsRepository.CONNECTION_TYPE_GATEWAY)
            if (needsGateway && !nodeRuntime.chatHealthOk.value) {
                currentState.value = AssistantState.ERROR
                errorMessage.value = context.getString(R.string.error_gateway_not_connected)
                displayText.value = context.getString(R.string.config_required)
                return
            }
        }

        // Start speech recognition
        startListening()
    }
    
    /**
     * One close path for the X button and the system Back button/gesture.
     *
     * The default [VoiceInteractionSession.onBackPressed] calls `hide()`, which
     * only hides the UI. [onHide] keeps an active voice turn alive for the
     * screen-off case, so Back would leave the microphone and reply running.
     * Setting [isUserDismissed] first makes [onHide] run the full cleanup, and
     * [finish] ends the system session. A repeated request does nothing.
     */
    private fun closeFromUser() {
        if (isClosedByUser) return
        isClosedByUser = true
        isUserDismissed = true
        finish()
    }

    override fun onBackPressed() {
        // Do not call super: the platform default calls hide() only.
        closeFromUser()
    }

    override fun onHide() {
        super.onHide()

        // ユーザーが明示的に Close ボタンを押した場合は、音声状態に関わらず必ずクリーンアップ
        if (isUserDismissed) {
            isUserDismissed = false
            isVoiceMicMuted.value = false
            continuousVoiceLoop.value = settings.continuousVoiceLoop
            voiceSession.close()
            cleanupSession()
            return
        }

        // If a voice session is active (listening, thinking, or speaking),
        // keep resources alive so conversation continues with screen off.
        val state = currentState.value
        val isVoiceActive = state == AssistantState.LISTENING ||
                state == AssistantState.THINKING ||
                state == AssistantState.SPEAKING ||
                state == AssistantState.PREPARING_SPEECH ||
                state == AssistantState.PROCESSING
        
        if (isVoiceActive) {
            Log.d(TAG, "onHide: voice session active ($state), keeping resources alive")
            // Keep scope, speechManager, ttsManager alive
            // SessionForegroundService is already running
            return
        }

        cleanupSession()
    }

    private fun cleanupSession() {
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_STOP)

        // Close the session before the resources go, so no queued callback can
        // start the microphone again after this point.
        voiceSession.requestStop()
        voiceSession.close()
        listeningReadyFallbackJob?.cancel()
        listeningReadyFallbackJob = null
        listeningJob?.cancel()
        listeningJob = null
        speakingJob?.cancel()
        speakingJob = null

        // Clean up audio resources
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        stopAuxiliarySpeech()
        voiceCues.stop()
        abandonAudioFocus()
        SessionForegroundService.stop(context)
        scope.cancel()
        // cancel() + destroy() on the main thread; safe to repeat.
        speechManager.stopListening()
        ttsManager.stop()
        releaseWakeLock()

        // Resume Hotword
        sendResumeBroadcast()
    }
    
    override fun onDestroy() {
        super.onDestroy()
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_DESTROY)

        // The overlay is gone: end the session and release every audio owner,
        // even when onHide kept the capture alive for a screen-off turn.
        voiceSession.requestStop()
        voiceSession.close()
        listeningReadyFallbackJob?.cancel()
        listeningReadyFallbackJob = null
        listeningJob?.cancel()
        listeningJob = null
        speakingJob?.cancel()
        speakingJob = null
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        stopAuxiliarySpeech()
        if (this::speechManager.isInitialized) {
            runCatching { speechManager.stopListening() }
        }
        runCatching { ttsManager.stop() }
        abandonAudioFocus()

        // Resume Hotword (safety)
        sendResumeBroadcast()
        try {
            context.unregisterReceiver(interruptReceiver)
        } catch (_: Exception) {
        }

        SessionForegroundService.stop(context)
        ttsManager.shutdown()
        voiceCues.release()
        toneGeneratorReleased.set(true)
        toneGenerator.release()
        releaseWakeLock()
    }

    private fun sendPauseBroadcast() {
        val intent = Intent("com.openclaw.assistant.ACTION_PAUSE_HOTWORD")
        intent.setPackage(context.packageName)
        context.sendBroadcast(intent)
    }
    
    private fun sendResumeBroadcast() {
        val intent = Intent("com.openclaw.assistant.ACTION_RESUME_HOTWORD")
        intent.setPackage(context.packageName)
        context.sendBroadcast(intent)
    }

    // Must implement ViewModelStoreOwner for Compose
    override val viewModelStore: androidx.lifecycle.ViewModelStore = androidx.lifecycle.ViewModelStore()

    private val voiceSession = VoiceSessionGuard()
    private var listeningJob: Job? = null

    /**
     * S6: one owner for the listening resume of a hands-free turn, so a silence
     * report and the end of the reply cannot resume the microphone twice or
     * not at all. See [VoiceTurnResumeGate].
     */
    private val voiceTurnResumeGate = VoiceTurnResumeGate()
    @Volatile private var activeListeningTurnId: Long = 0L
    private var listeningReadyFallbackJob: Job? = null
    private var speakingJob: Job? = null
    @Volatile private var activeVoiceToken: VoiceSessionGuard.Token? = null
    private var isUserDismissed = false
    private var isClosedByUser = false
    private val isVoiceMicMuted = mutableStateOf(false)
    private val continuousVoiceLoop = mutableStateOf(settings.continuousVoiceLoop)
    @Volatile private var detectedInputLanguage: String? = null

    /**
     * S6: this turn claims its one listening resume. True only for the first
     * reply end of the turn, so a repeated TTS completion opens no second
     * capture. The microphone is only opened after the reply finished, so the
     * existing barge-in policy is unchanged.
     */
    private fun claimListeningResume(turnId: Long): Boolean = voiceTurnResumeGate.onReplyFinished(turnId)

    private fun startListening(initialDelayMs: Long = 50L) {
        Log.d(TAG, "startListening() called, currentState=${currentState.value}, listeningJob=${listeningJob}, speakingJob=${speakingJob}")
        // A closed session stays closed: only onShow() may reopen it.
        if (isUserDismissed || !scope.isActive) {
            Log.d(TAG, "Ignoring start request: the voice session is closed")
            return
        }
        if (voiceSession.state == VoiceSessionGuard.State.CLOSED && !voiceSession.isOpen) {
            Log.d(TAG, "Ignoring start request: no open voice session")
            return
        }
        val sessionToken = voiceSession.currentToken() ?: voiceSession.open()
        listeningReadyFallbackJob?.cancel()
        listeningReadyFallbackJob = null
        listeningJob?.cancel()
        acquireWakeLock()
        sendPauseBroadcast()

        detectedInputLanguage = null
        isVoiceMicMuted.value = false
        currentState.value = AssistantState.PROCESSING
        displayText.value = ""
        userQuery.value = ""
        partialText.value = ""
        errorMessage.value = null
        audioLevel.value = 0f

        // Fallback: if SpeechResult.Ready doesn't arrive within 2s, force LISTENING
        // so users don't see "Processing" indefinitely while the recognizer warms up
        listeningReadyFallbackJob = scope.launch {
            delay(2000L)
            if (voiceSession.isCurrent(sessionToken) && voiceSession.isOpen && currentState.value == AssistantState.PROCESSING) {
                Log.w(TAG, "SpeechResult.Ready timeout — forcing LISTENING state")
                currentState.value = AssistantState.LISTENING
            }
        }

        listeningJob = scope.launch {
            val startTime = android.os.SystemClock.elapsedRealtime()
            var hasActuallySpoken = false
            // S6: set when silence arrives while the assistant is busy. The
            // capture ends, the session stays open, and the TTS completion
            // path decides when the microphone may reopen.
            var pausedForReply = false
            // S6: identity of this listening turn. A late silence report of an
            // older capture carries an older id and changes nothing.
            val turnId = voiceTurnResumeGate.beginTurn()
            activeListeningTurnId = turnId
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "startListening: silenceTimeoutMs=${settings.speechSilenceTimeout} turnId=$turnId")
            }
            // S7: named, configurable watchdog; 120 s by default.
            val listenWatchdogMs = VoiceListenWatchdog.effective(settings.voiceListenWatchdogMs)
            var effectiveLanguage: String? = settings.speechLanguage.ifEmpty { null }

            // Play listening cue before opening the mic so it isn't captured in Loop mode
            voiceCues.play(com.openclaw.assistant.speech.VoiceCue.LISTENING)
            delay(maxOf(initialDelayMs, 120L))

            while (isActive && !hasActuallySpoken && !pausedForReply && voiceSession.isCurrent(sessionToken) && voiceSession.isOpen) {
                // Request audio focus
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    audioFocusRequest = android.media.AudioFocusRequest.Builder(
                        android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                    ).build()
                    audioManager.requestAudioFocus(audioFocusRequest!!)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.requestAudioFocus(null,
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                }

                val listenResult = withTimeoutOrNull(listenWatchdogMs) {
                    speechManager.startListening(effectiveLanguage, settings.speechSilenceTimeout).collect { result ->
                        if (!voiceSession.isCurrent(sessionToken) || !voiceSession.isOpen) return@collect
                        when (result) {
                            is SpeechResult.Ready -> {
                                if (BuildConfig.DEBUG) {
                                    Log.d(TAG, "SpeechResult.Ready (readiness): elapsed=${android.os.SystemClock.elapsedRealtime() - startTime}ms turnId=$turnId")
                                }
                                Log.d(TAG, "SpeechResult.Ready received, transitioning to LISTENING")
                                listeningReadyFallbackJob?.cancel()
                                listeningReadyFallbackJob = null
                                currentState.value = AssistantState.LISTENING
                            }
                            is SpeechResult.Processing -> {
                                // No sound here - thinking ACK sound will play when AI starts processing
                            }
                            is SpeechResult.Listening -> {
                                if (currentState.value != AssistantState.LISTENING) {
                                    currentState.value = AssistantState.LISTENING
                                }
                            }
                            is SpeechResult.RmsChanged -> {
                                audioLevel.value = result.rmsdB
                            }
                            is SpeechResult.DetectedLanguage -> {
                                detectedInputLanguage = result.languageTag
                            }
                            is SpeechResult.PartialResult -> {
                                partialText.value = result.text
                                // Ensure state is listening if we get partial results
                                if (currentState.value != AssistantState.LISTENING) {
                                    currentState.value = AssistantState.LISTENING
                                }
                            }
                            is SpeechResult.Result -> {
                                // Never log the spoken text itself.
                                if (BuildConfig.DEBUG) {
                                    Log.d(TAG, "SpeechResult.Result (final): elapsed=${android.os.SystemClock.elapsedRealtime() - startTime}ms turnId=$turnId")
                                }
                                Log.d(TAG, "SpeechResult.Result received")
                                hasActuallySpoken = true
                                userQuery.value = result.text
                                if (BuildConfig.DEBUG) {
                                    Log.d(TAG, "sending to OpenClaw (send): turnId=$turnId")
                                }
                                sendToOpenClaw(result.text)
                            }
                            is SpeechResult.Error -> {
                                val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
                                val isTimeout = result.code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                                              result.code == SpeechRecognizer.ERROR_NO_MATCH
                                val isLanguageUnsupported =
                                    result.code == 12 /* ERROR_LANGUAGE_NOT_SUPPORTED */ ||
                                    result.code == 13 /* ERROR_LANGUAGE_UNAVAILABLE */

                                // S6: ask the one owner of this turn what this
                                // silence report means. The policy answer is the
                                // existing one; the gate adds the turn identity
                                // and the exactly-once resume.
                                val silenceDecision = voiceTurnResumeGate.onSilenceWhileBusy(
                                    turnId = turnId,
                                    keepLoop = ContinuousVoicePolicy.shouldKeepContinuousLoopAfterSilence(
                                        errorCode = result.code,
                                        continuousVoiceLoop = settings.continuousVoiceLoop,
                                        isMuted = isVoiceMicMuted.value,
                                        sessionOpen = voiceSession.isOpen && !isUserDismissed,
                                        assistantBusy = currentState.value == AssistantState.THINKING ||
                                            currentState.value == AssistantState.SPEAKING,
                                    ),
                                )

                                if (isLanguageUnsupported && effectiveLanguage != null) {
                                    Log.w(TAG, "Speech language '$effectiveLanguage' unsupported, falling back to Auto")
                                    effectiveLanguage = null
                                    speechManager.destroy()
                                    delay(300)
                                } else if (silenceDecision == VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY) {
                                    // S6: the reply is still coming. Do not end the
                                    // loop and do not reopen the mic during TTS.
                                    Log.d(TAG, "Silence while AI is ${currentState.value}: keep the loop for the reply")
                                    if (voiceSession.isOpen) voiceSession.markProcessing()
                                    pausedForReply = true
                                } else if (silenceDecision == VoiceTurnResumeGate.SilenceDecision.IGNORED) {
                                    // S6: a duplicate or stale silence report. End
                                    // this capture and open nothing while the
                                    // assistant is busy.
                                    Log.d(TAG, "Duplicate or stale silence report: keeping the microphone closed")
                                    pausedForReply = true
                                } else if (ContinuousVoicePolicy.isGracefulSilenceTimeout(
                                        errorCode = result.code,
                                        continuousVoiceLoop = settings.continuousVoiceLoop,
                                        isMuted = isVoiceMicMuted.value,
                                        sessionOpen = voiceSession.isOpen && !isUserDismissed,
                                    )
                                ) {
                                    Log.d(TAG, "Graceful silence timeout in continuous loop (code=${result.code}), restarting listening...")
                                    speechManager.destroy()
                                    delay(300)
                                } else if (isTimeout && settings.continuousVoiceLoop && elapsed < 10000) {
                                    Log.d(TAG, "Speech timeout within 10s window ($elapsed ms), retrying...")
                                } else if (
                                    result.code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                                    result.code == SpeechRecognizer.ERROR_CLIENT
                                ) {
                                    speechManager.destroy()
                                    delay(500)
                                } else if (isTimeout) {
                                    // No reply is in flight (the busy case above kept
                                    // the loop), so nothing would reopen the mic.
                                    playTone(android.media.ToneGenerator.TONE_PROP_NACK, 100)
                                    finish() // Close the session
                                    hasActuallySpoken = true
                                } else {
                                    playTone(android.media.ToneGenerator.TONE_PROP_NACK, 100)
                                    currentState.value = AssistantState.ERROR
                                    errorMessage.value = result.message
                                    hasActuallySpoken = true
                                }
                            }
                            else -> {}
                        }
                    }
                }

                if (listenResult == null && !hasActuallySpoken) {
                    val state = currentState.value
                    if (ContinuousVoicePolicy.shouldKeepContinuousLoopAfterSilence(
                            errorCode = ContinuousVoicePolicy.ERROR_SPEECH_TIMEOUT,
                            continuousVoiceLoop = settings.continuousVoiceLoop,
                            isMuted = isVoiceMicMuted.value,
                            sessionOpen = voiceSession.isOpen && !isUserDismissed,
                            assistantBusy = state == AssistantState.THINKING || state == AssistantState.SPEAKING,
                        )
                    ) {
                        Log.d(TAG, "Listening watchdog (${listenWatchdogMs}ms) while AI is $state: keep the loop for the reply")
                        pausedForReply = true
                    } else {
                        Log.w(TAG, "Speech recognition timed out (${listenWatchdogMs}ms). Device may be locked.")
                        finish() // Close the session
                        hasActuallySpoken = true
                    }
                }
                
                if (!hasActuallySpoken) {
                    delay(300)
                }
            }
        }
    }

    private var thinkingSoundJob: Job? = null

    private fun startThinkingSound() {
        // One short cue only. A repeating loop is confusing and annoying.
        voiceCues.play(com.openclaw.assistant.speech.VoiceCue.PROCESSING)
    }

    private fun stopThinkingSound() {
        voiceCues.stop()
    }

    private fun sendToOpenClaw(message: String) {
        Log.d(TAG, "sendToOpenClaw() called, transitioning to THINKING")
        val requestToken = voiceSession.beginRequest(fromVoiceMode = true)
        // Capture the listening turn that owns this request now, so a delayed
        // response cannot bind itself to a turn that starts later.
        val requestVoiceTurnId = activeListeningTurnId
        activeVoiceToken = requestToken
        currentState.value = AssistantState.THINKING
        // The microphone is closed now, so do not keep exclusive audio focus
        // while the model is thinking.
        abandonAudioFocus()
        displayText.value = ""

        scope.launch {
            // A short on-device command answers here, before any network call.
            if (runLocalVoiceFastPath(message, requestVoiceTurnId)) return@launch
            sendToVoiceBackend(message, requestToken, requestVoiceTurnId)
        }
    }

    /**
     * Runs one spoken turn through the on-device command fast path. A matched
     * command is saved, shown and spoken like a normal reply; the continuous
     * voice loop and the session guard still decide what happens next.
     *
     * @return true when the bridge ran the command, so the caller skips the LLM.
     */
    private suspend fun runLocalVoiceFastPath(message: String, voiceTurnId: Long): Boolean {
        val outcome = buildLocalVoiceFastPath(voiceTurnId).handle(message)
        if (BuildConfig.DEBUG) {
            // Never log the spoken text itself.
            Log.d(TAG, "Voice fast path outcome=$outcome")
        }
        return outcome == LocalFastPathOutcome.HANDLED
    }

    private fun buildLocalVoiceFastPath(voiceTurnId: Long = 0L): LocalVoiceIntentDispatcher {
        val registry = com.openclaw.assistant.bridge.BridgeRegistry()
        val config = com.openclaw.assistant.bridge.MobileBridgeConfig.getInstance(context)
        return LocalVoiceIntentDispatcher(
            availableCapabilities = {
                runCatching {
                    LocalVoiceAvailability.resolve(
                        registry.visible(context, config.allowedCapabilityGroups.value)
                            .map { capability -> capability.name }
                            .toSet(),
                    )
                }.getOrDefault(LocalVoiceAvailability.ALWAYS_LOCAL)
            },
            executeCapability = { name, arguments ->
                withContext(Dispatchers.IO) {
                    registry.byName(name)?.execute(context, arguments)
                }
            },
            persistTurn = { turn, isUser ->
                currentSessionId?.let { sessionId -> chatRepository.addMessage(sessionId, turn, isUser) }
            },
            deliverReply = { reply ->
                displayText.value = reply
                // The dispatcher already saved both turns.
                handleResponseReceived(reply, alreadyPersisted = true, voiceTurnId = voiceTurnId)
            },
            // This caller sends the utterance to the LLM when nothing matched.
            fallbackToLlm = {},
        )
    }

    private suspend fun sendToVoiceBackend(message: String, requestToken: VoiceSessionGuard.Token, voiceTurnId: Long = 0L) {
        startThinkingSound()

        // 相槌フレーズの再生（LLMへのリクエストと並行して実行）
        if (settings.fillerPhrasesEnabled) {
            scheduleInitialFillerPhrase()
        }

        run {
            val agentId = settings.defaultAgentId.takeIf { it.isNotBlank() && it != "main" }
            val openClawTarget = isOpenClawVoiceTarget()
            val voiceBackendId = resolveVoiceSessionBackendId()
            if (!openClawTarget && voiceBackendId == null) {
                cancelInitialFillerPhrase()
                cancelWaitPhraseTimer()
                stopThinkingSound()
                if (voiceSession.isCurrent(requestToken)) {
                    currentState.value = AssistantState.ERROR
                    errorMessage.value = context.getString(R.string.av_settings_no_hermes)
                }
                return@run
            }

            // Fix the session id for this actual request instead of reading the
            // mutable settings value later.
            val requestSessionId = currentSessionId ?: settings.sessionId
            // Load prior completed turns for this session before persisting the
            // current user turn, so the same conversation continues.
            val historyEntities = if (!openClawTarget && requestSessionId.isNotBlank()) {
                runCatching { chatRepository.getRecentContextMessages(requestSessionId) }.getOrDefault(emptyList())
            } else emptyList()
            val history = historyEntities.map { m ->
                if (m.isUser) com.openclaw.assistant.backend.AgentMessage.user(m.content)
                else com.openclaw.assistant.backend.AgentMessage.assistant(m.content)
            }

            // Save user message to local DB for non-Gateway (Hermes / HTTP) mode before network call
            if (!openClawTarget) {
                requestSessionId.takeIf { it.isNotBlank() }?.let { sessionId ->
                    chatRepository.addMessage(sessionId, message, isUser = true)
                }
            }

            val primaryReply = try {
                if (voiceBackendId != null) {
                    com.openclaw.assistant.backend.PrimaryBackendDispatcher.send(
                        context = context,
                        userText = message,
                        backendId = voiceBackendId,
                        sessionId = requestSessionId,
                        agentId = agentId,
                        systemContext = com.openclaw.assistant.bridge.BridgeContextSummary.buildForVoiceSession(context),
                        history = history,
                    )
                } else {
                    null
                }
            } catch (e: Throwable) {
                cancelInitialFillerPhrase()
                cancelWaitPhraseTimer()
                stopThinkingSound()
                voiceSession.endRequest()
                if (voiceSession.canSpeak(requestToken)) {
                    currentState.value = AssistantState.ERROR
                    errorMessage.value = e.message ?: context.getString(R.string.error_network)
                }
                return@run
            }
            if (!voiceSession.canSpeak(requestToken)) {
                cancelInitialFillerPhrase()
                cancelWaitPhraseTimer()
                stopThinkingSound()
                voiceSession.endRequest()
                return@run
            }
            if (primaryReply != null) {
                val text = primaryReply.text
                if (text.isNotBlank()) {
                    displayText.value = text
                    handleResponseReceived(text, voiceTurnId = voiceTurnId)
                } else {
                    cancelInitialFillerPhrase()
                    stopThinkingSound()
                    currentState.value = AssistantState.ERROR
                    errorMessage.value = context.getString(R.string.error_no_response)
                }
                return@run
            }

            if (openClawTarget) {
                sendViaGateway(message, voiceTurnId)
            } else {
                sendViaHttp(message, voiceBackendId, voiceTurnId)
            }
        }
    }

    private suspend fun resolveVoiceSessionBackendId(): String? {
        val backends = com.openclaw.assistant.backend.BackendRepository.getInstance(context).backends.first()
        return VoiceBackendSelector.selectBackendId(
            voiceTarget = effectiveVoiceTarget(),
            backends = backends,
            gatewayHealthy = (context.applicationContext as OpenClawApplication).nodeRuntime.chatHealthOk.value,
        )
    }

    private suspend fun resolveOpenClawGatewayModel(): String? {
        val backends = com.openclaw.assistant.backend.BackendRepository.getInstance(context).backends.first()
            .filter { it.enabled }
        return backends.firstOrNull {
            it.isPrimary && it.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_GATEWAY
        }?.modelName?.takeIf { it.isNotBlank() }
            ?: backends.firstOrNull {
                it.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_GATEWAY
            }?.modelName?.takeIf { it.isNotBlank() }
    }

    private suspend fun resolveLegacyOpenClawModel(): String? {
        val backends = com.openclaw.assistant.backend.BackendRepository.getInstance(context).backends.first()
            .filter { it.enabled }
        return backends.firstOrNull {
            it.isPrimary && it.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_HTTP
        }?.modelName?.takeIf { it.isNotBlank() }
            ?: backends.firstOrNull {
                it.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_HTTP
            }?.modelName?.takeIf { it.isNotBlank() }
    }

    private var waitPhraseJob: Job? = null

    private fun scheduleInitialFillerPhrase() {
        cancelInitialFillerPhrase()
        if (!settings.fillerPhrasesEnabled || !settings.ttsEnabled) return
        initialFillerPhraseJob = scope.launch {
            delay(INITIAL_FILLER_DELAY_MS)
            if (currentState.value == AssistantState.THINKING && isActive) {
                playFillerPhrase()
            }
        }
    }

    private fun cancelInitialFillerPhrase() {
        initialFillerPhraseJob?.cancel()
        initialFillerPhraseJob = null
    }

    private fun startWaitPhraseTimer() {
        waitPhraseJob?.cancel()
        if (!settings.fillerPhrasesEnabled || !settings.ttsEnabled) return
        waitPhraseJob = scope.launch {
            delay(5000) // 5秒待機
            if (currentState.value == AssistantState.THINKING && isActive) {
                Log.d(TAG, "Wait phrase timer triggered (> 5s). Playing wait phrase.")
                playWaitPhrase()
            }
        }
    }

    private fun cancelWaitPhraseTimer() {
        waitPhraseJob?.cancel()
        waitPhraseJob = null
    }

    private fun playFillerPhrase() {
        val phrase = context.getString(R.string.filler_ok)
        
        stopAuxiliarySpeech()
        var playbackJob: Job? = null
        playbackJob = scope.launch {
            try {
                // 相槌は progress 監視せずに即座に発話だけさせる
                ttsManager.speakWithProgress(phrase).collect {} 
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Log.w(TAG, "Failed to play filler phrase", e)
            } finally {
                if (auxiliarySpeechJob === playbackJob) {
                    auxiliarySpeechJob = null
                }
            }
        }
        auxiliarySpeechJob = playbackJob
    }

    private fun playWaitPhrase() {
        val waitPhrases = listOf(
            context.getString(R.string.wait_phrase_let_me_think),
            context.getString(R.string.wait_phrase_one_moment),
            context.getString(R.string.wait_phrase_checking)
        )
        val phrase = waitPhrases.random()
        
        stopAuxiliarySpeech()
        var playbackJob: Job? = null
        playbackJob = scope.launch {
            try {
                ttsManager.speakWithProgress(phrase).collect {}
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Log.w(TAG, "Failed to play wait phrase", e)
            } finally {
                if (auxiliarySpeechJob === playbackJob) {
                    auxiliarySpeechJob = null
                }
            }
        }
        auxiliarySpeechJob = playbackJob
    }

    private suspend fun sendViaGateway(message: String, voiceTurnId: Long = 0L) {
        val nodeRuntime = (context.applicationContext as OpenClawApplication).nodeRuntime
        if (!nodeRuntime.chatHealthOk.value) {
            cancelInitialFillerPhrase()
            stopThinkingSound()
            currentState.value = AssistantState.ERROR
            errorMessage.value = context.getString(R.string.error_gateway_not_connected)
            return
        }

        try {
            val assistantCountBefore = nodeRuntime.chatMessages.value.count { it.role == "assistant" }

            startWaitPhraseTimer() // 待ちフレーズのタイマー開始

            nodeRuntime.sendChat(
                message = message,
                thinking = "low",
                attachments = emptyList(),
                modelName = resolveOpenClawGatewayModel(),
            )

            // Wait for a new complete assistant response (timeout 60s).
            // chatMessages only adds a message when the full response is committed,
            // so watching it avoids both the pendingRunCount==0 early-fire issue
            // and streaming partial-text races.
            val responseText = withTimeoutOrNull(60_000L) {
                nodeRuntime.chatMessages
                    .first { messages -> messages.count { it.role == "assistant" } > assistantCountBefore }
                    .lastOrNull { it.role == "assistant" }
                    ?.content?.firstOrNull { it.type == "text" }?.text
            }

            cancelWaitPhraseTimer()

            if (responseText != null) {
                displayText.value = responseText
                handleResponseReceived(responseText, voiceTurnId = voiceTurnId)
            } else {
                cancelInitialFillerPhrase()
                stopThinkingSound()
                currentState.value = AssistantState.ERROR
                errorMessage.value = context.getString(R.string.error_no_response)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gateway error", e)
            cancelInitialFillerPhrase()
            cancelWaitPhraseTimer()
            stopThinkingSound()
            currentState.value = AssistantState.ERROR
            errorMessage.value = e.message ?: context.getString(R.string.error_network)
        }
    }

    private suspend fun sendViaHttp(message: String, backendId: String? = null, voiceTurnId: Long = 0L) {
        val agentId = settings.defaultAgentId.takeIf { it.isNotBlank() && it != "main" }

        startWaitPhraseTimer()

        // Route through the backend VoiceBackendSelector picked (Hermes vs
        // OpenClaw voice target). Falling back to Primary only when no target
        // was resolved. Older installs without migrated backend records fall
        // through to the legacy HTTP path.
        val requestSessionId = currentSessionId ?: settings.sessionId
        val historyEntities = if (requestSessionId.isNotBlank()) {
            runCatching { chatRepository.getRecentContextMessages(requestSessionId) }.getOrDefault(emptyList())
        } else emptyList()
        val history = historyEntities.map { m ->
            if (m.isUser) com.openclaw.assistant.backend.AgentMessage.user(m.content)
            else com.openclaw.assistant.backend.AgentMessage.assistant(m.content)
        }
        val primaryReply = try {
            com.openclaw.assistant.backend.PrimaryBackendDispatcher.send(
                context = context,
                userText = message,
                backendId = backendId,
                sessionId = requestSessionId,
                agentId = agentId,
                systemContext = com.openclaw.assistant.bridge.BridgeContextSummary.buildForVoiceSession(context),
                history = history,
            )
        } catch (e: Throwable) {
            cancelWaitPhraseTimer(); cancelInitialFillerPhrase(); stopThinkingSound()
            currentState.value = AssistantState.ERROR
            errorMessage.value = e.message ?: context.getString(R.string.error_network)
            return
        }
        if (primaryReply != null) {
            cancelWaitPhraseTimer()
            val text = primaryReply.text
            if (text.isNotBlank()) {
                displayText.value = text
                handleResponseReceived(text, voiceTurnId = voiceTurnId)
            } else {
                cancelInitialFillerPhrase(); stopThinkingSound()
                currentState.value = AssistantState.ERROR
                errorMessage.value = context.getString(R.string.error_no_response)
            }
            return
        }

        val result = apiClient.sendMessage(
            httpUrl = settings.getChatCompletionsUrl(),
            message = message,
            sessionId = requestSessionId,
            authToken = settings.authToken.takeIf { it.isNotBlank() },
            agentId = agentId,
            modelName = resolveLegacyOpenClawModel(),
        )

        cancelWaitPhraseTimer()

        result.fold(
            onSuccess = { response ->
                val responseText = response.getResponseText()
                if (responseText != null) {
                    displayText.value = responseText
                    handleResponseReceived(responseText, voiceTurnId = voiceTurnId)
                } else if (response.error != null) {
                    cancelInitialFillerPhrase()
                    stopThinkingSound()
                    currentState.value = AssistantState.ERROR
                    errorMessage.value = response.error
                } else {
                    cancelInitialFillerPhrase()
                    stopThinkingSound()
                    currentState.value = AssistantState.ERROR
                    errorMessage.value = context.getString(R.string.error_no_response)
                }
            },
            onFailure = { error ->
                Log.e(TAG, "API error", error)
                cancelInitialFillerPhrase()
                stopThinkingSound()
                currentState.value = AssistantState.ERROR
                errorMessage.value = error.message ?: context.getString(R.string.error_network)
            }
        )
    }

    private suspend fun handleResponseReceived(responseText: String, alreadyPersisted: Boolean = false, voiceTurnId: Long = 0L) {
        // Ownership validation: reject stale voice responses before any side effect.
        if (voiceTurnId != 0L && voiceTurnId != activeListeningTurnId) {
            Log.d(TAG, "Ignoring stale voice response (turnId=$voiceTurnId, active=$activeListeningTurnId)")
            return
        }
        voiceSession.endRequest()
        val replyTurnId = voiceTurnId
        val sessionToken = activeVoiceToken ?: voiceSession.currentToken()
        if (!voiceSession.canSpeak(sessionToken)) {
            cancelInitialFillerPhrase()
            cancelWaitPhraseTimer()
            stopThinkingSound()
            stopAuxiliarySpeech()
            return
        }
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopAuxiliarySpeech()

        // Save AI response to local DB only for HTTP mode
        if (!alreadyPersisted && !isOpenClawVoiceTarget()) {
            currentSessionId?.let { sessionId ->
                chatRepository.addMessage(sessionId, responseText, isUser = false)
            }
        }

        if (settings.ttsEnabled) {
            // Thinking sound continues until actual audio playback starts
            speakResponse(responseText, replyTurnId)
        } else if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                continuousVoiceLoop = settings.continuousVoiceLoop,
                isMuted = isVoiceMicMuted.value,
                sessionOpen = voiceSession.isOpen && !isUserDismissed,
                isCurrentToken = voiceSession.isCurrent(sessionToken),
                lastInputWasVoice = true,
            )
        ) {
            stopThinkingSound()
            delay(ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS)
            if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                    continuousVoiceLoop = settings.continuousVoiceLoop,
                    isMuted = isVoiceMicMuted.value,
                    sessionOpen = voiceSession.isOpen && !isUserDismissed,
                    isCurrentToken = voiceSession.isCurrent(sessionToken),
                    lastInputWasVoice = true,
                ) && claimListeningResume(replyTurnId)
            ) {
                startListening(initialDelayMs = 0L)
            }
        } else {
            stopThinkingSound()
            // TTS disabled & continuous conversation OFF: Return to IDLE
            currentState.value = AssistantState.IDLE
            SessionForegroundService.stop(context)
        }
    }

    private fun interruptAndListen() {
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        stopAuxiliarySpeech()
        listeningReadyFallbackJob?.cancel()
        listeningReadyFallbackJob = null
        listeningJob?.cancel()
        sendPauseBroadcast()
        voiceCues.stop()
        ignoreNextTtsStop = true
        ttsManager.stop()
        speakingJob?.cancel()
        speakingJob = null
        speechManager.stopListening()
        abandonAudioFocus()
        currentState.value = AssistantState.PROCESSING
        partialText.value = ""
        errorMessage.value = null
        scope.launch {
            delay(INTERRUPT_LISTEN_DELAY_MS)
            startListening()
        }
    }

    /** Stops the microphone and returns to idle without closing the session. */
    private fun stopVoiceListening() {
        listeningReadyFallbackJob?.cancel()
        listeningReadyFallbackJob = null
        listeningJob?.cancel()
        listeningJob = null
        speechManager.stopListening()
        if (currentState.value == AssistantState.LISTENING ||
            currentState.value == AssistantState.PROCESSING) {
            currentState.value = AssistantState.IDLE
        }
        releaseWakeLock()
    }

    /** Stops the reply voice and resumes listening if continuous loop is active. */
    private fun stopSpeaking() {
        val resumeLoop = ContinuousVoicePolicy.shouldResumeListeningAfterStopSpeaking(
            continuousVoiceLoop = settings.continuousVoiceLoop,
            isMuted = isVoiceMicMuted.value,
            sessionOpen = voiceSession.isOpen && !isUserDismissed,
        )
        ignoreNextTtsStop = true
        speakingJob?.cancel()
        speakingJob = null
        stopAuxiliarySpeech()
        ttsManager.stop()
        if (resumeLoop) {
            interruptAndListen()
        } else if (currentState.value == AssistantState.SPEAKING ||
            currentState.value == AssistantState.PREPARING_SPEECH) {
            currentState.value = AssistantState.IDLE
        }
    }

    private fun speakResponse(text: String, listeningTurnId: Long = activeListeningTurnId) {
        Log.d(TAG, "speakResponse() called, text length=${text.length}")
        // Reject stale responses before any TTS init/playback.
        if (listeningTurnId != 0L && listeningTurnId != activeListeningTurnId) {
            Log.d(TAG, "Ignoring stale speakResponse (turnId=$listeningTurnId, active=$activeListeningTurnId)")
            return
        }
        val sessionToken = activeVoiceToken ?: voiceSession.currentToken()
        val replyTurnId = listeningTurnId
        if (!voiceSession.canSpeak(sessionToken)) return
        // Thinking sound continues until TTSState.Speaking is received
        currentState.value = AssistantState.PREPARING_SPEECH
        ttsManager.setLanguageHint(detectedInputLanguage)
        val cleanText = TTSUtils.stripMarkdownForSpeech(text)

        speakingJob = scope.launch {
            ignoreNextTtsStop = false
            try {
                val maxLen = minOf(TTSUtils.getMaxInputLength(null), 1000)
                val chunks = TTSUtils.splitTextForTTS(cleanText, maxLen)
                var success = chunks.isNotEmpty()
                for (chunk in chunks) {
                    var chunkSuccess = false
                    ttsManager.speakWithProgress(chunk).collect { state ->
                        when (state) {
                            is TTSState.Preparing -> {
                                Log.d(TAG, "TTS Preparing")
                                // Keep PREPARING_SPEECH state
                            }
                            is TTSState.Speaking -> {
                                Log.d(TAG, "TTS Speaking")
                                stopThinkingSound()
                                if (currentState.value != AssistantState.SPEAKING) {
                                    voiceCues.play(com.openclaw.assistant.speech.VoiceCue.RESPONSE)
                                }
                                currentState.value = AssistantState.SPEAKING
                                // Barge-inが有効な場合、読み上げ開始時にHotwordServiceを再開する
                                if (settings.ttsBargeInEnabled) {
                                    sendResumeBroadcast()
                                }
                            }
                            is TTSState.Done -> {
                                Log.d(TAG, "TTS Done")
                                chunkSuccess = true
                            }
                            is TTSState.Error -> {
                                if (ignoreNextTtsStop) {
                                    Log.d(TAG, "Ignoring TTS stop during controlled interruption")
                                    return@collect
                                }
                                Log.e(TAG, "TTS Error: ${state.message}")
                                chunkSuccess = false
                            }
                        }
                    }
                    if (!chunkSuccess) {
                        success = false
                        break
                    }
                }

                // abandonAudioFocus() : 連続対話やBarge-in対応のため、ここでは即座にfocusを捨てない運用にするか、
                // 次のアクション(マイクの起動等)まで保持しておく選択もある。
                // 既存の挙動を尊重し一旦残す
                abandonAudioFocus()

                // 読み上げ終了時にBarge-inのために再開していたHotwordServiceを再度一時停止させる
                // (この後すぐにlisteningに入る場合はそちらでpauseされるが念のため)
                if (settings.ttsBargeInEnabled && !settings.continuousMode) {
                    sendPauseBroadcast()
                }

                if (ignoreNextTtsStop) {
                    return@launch
                }

                if (success) {
                    // After speech completion, if continuous voice loop is enabled and unmuted, start listening again
                    if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                            continuousVoiceLoop = settings.continuousVoiceLoop,
                            isMuted = isVoiceMicMuted.value,
                            sessionOpen = voiceSession.isOpen && !isUserDismissed,
                            isCurrentToken = voiceSession.isCurrent(sessionToken),
                            lastInputWasVoice = true,
                        )
                    ) {
                        Log.d(TAG, "TTS complete, continuous loop ON. Starting listening in ${ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS}ms")
                        delay(ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS)
                        if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                                continuousVoiceLoop = settings.continuousVoiceLoop,
                                isMuted = isVoiceMicMuted.value,
                                sessionOpen = voiceSession.isOpen && !isUserDismissed,
                                isCurrentToken = voiceSession.isCurrent(sessionToken),
                                lastInputWasVoice = true,
                            ) && claimListeningResume(replyTurnId)
                        ) {
                            startListening(initialDelayMs = 0L)
                        }
                    } else {
                        // If continuous conversation is OFF, end the session
                        currentState.value = AssistantState.IDLE
                        releaseWakeLock()
                        SessionForegroundService.stop(context)
                    }
                } else {
                    val policyAllowsResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                            continuousVoiceLoop = settings.continuousVoiceLoop,
                            isMuted = isVoiceMicMuted.value,
                            sessionOpen = voiceSession.isOpen && !isUserDismissed,
                            isCurrentToken = voiceSession.isCurrent(sessionToken),
                            lastInputWasVoice = true,
                        )
                    if (policyAllowsResume) {
                        claimListeningResume(replyTurnId)
                    }
                    currentState.value = AssistantState.ERROR
                    errorMessage.value = context.getString(R.string.error_speech_general)
                }
            } catch (e: CancellationException) {
                if (!ignoreNextTtsStop) {
                    throw e
                }
            } catch (e: Exception) {
                if (ignoreNextTtsStop) {
                    return@launch
                }
                Log.e(TAG, "TTS speak error", e)
                abandonAudioFocus()
                releaseWakeLock()
                val policyAllowsResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                        continuousVoiceLoop = settings.continuousVoiceLoop,
                        isMuted = isVoiceMicMuted.value,
                        sessionOpen = voiceSession.isOpen && !isUserDismissed,
                        isCurrentToken = voiceSession.isCurrent(sessionToken),
                        lastInputWasVoice = true,
                    )
                if (policyAllowsResume) {
                    claimListeningResume(replyTurnId)
                }
                currentState.value = AssistantState.ERROR
                errorMessage.value = context.getString(R.string.error_speech_general)
            }
        }
    }

    private fun stopAuxiliarySpeech() {
        val hadActiveAuxSpeech = auxiliarySpeechJob?.isActive == true
        auxiliarySpeechJob?.cancel()
        auxiliarySpeechJob = null
        if (hadActiveAuxSpeech) {
            ttsManager.stop()
        }
    }



    private fun abandonAudioFocus() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }
        audioFocusRequest = null
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "OpenClawAssistant::SessionWakeLock"
        ).apply {
            acquire(10 * 60 * 1000L) // 10 min max to prevent leak
        }
        Log.d(TAG, "WakeLock acquired")
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
                Log.d(TAG, "WakeLock released")
            }
        }
        wakeLock = null
    }
}

/**
 * Assistant state
 */
enum class AssistantState {
    IDLE,
    LISTENING,
    PROCESSING,
    THINKING,
    PREPARING_SPEECH,
    SPEAKING,
    ERROR
}

/**
 * Assistant UI (Compose)
 *
 * The dark Voice Mode card above the home screen. It uses the same card as
 * the in-app Voice Mode, so the look does not change between the two.
 */
@Composable
fun AssistantUI(
    state: AssistantState,
    displayText: String,
    userQuery: String,
    partialText: String,
    errorMessage: String?,
    audioLevel: Float,
    languageTag: String,
    continuousVoiceLoop: Boolean = true,
    isMicMuted: Boolean = false,
    onLanguageSelected: (String?) -> Unit,
    onToggleContinuousLoop: () -> Unit = {},
    onToggleMic: () -> Unit,
    onStopSpeaking: () -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val phase = when (state) {
        AssistantState.LISTENING -> VoicePhase.LISTENING
        AssistantState.PROCESSING, AssistantState.THINKING -> VoicePhase.THINKING
        AssistantState.PREPARING_SPEECH, AssistantState.SPEAKING -> VoicePhase.SPEAKING
        AssistantState.ERROR -> VoicePhase.ERROR
        AssistantState.IDLE -> VoicePhase.IDLE
    }
    val level = ((audioLevel + 2f) / 10f).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        VoiceModeCard(
            phase = phase,
            languageTag = languageTag,
            continuousVoiceLoop = continuousVoiceLoop,
            partialText = partialText,
            userText = userQuery,
            assistantText = displayText,
            errorMessage = errorMessage,
            audioLevel = level,
            micActive = !isMicMuted,
            onLanguageSelected = onLanguageSelected,
            onToggleContinuousLoop = onToggleContinuousLoop,
            onToggleMic = onToggleMic,
            onStopSpeaking = onStopSpeaking,
            onRetry = onRetry,
            onClose = onClose,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
        )
    }
}
