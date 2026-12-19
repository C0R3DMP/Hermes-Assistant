package com.openclaw.assistant.ui.chat

import android.app.Application
import android.content.Context
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.R
import com.openclaw.assistant.api.OpenClawClient
import com.openclaw.assistant.backend.AgentBackendConfig
import com.openclaw.assistant.backend.AgentClient
import com.openclaw.assistant.backend.AgentClientFactory
import com.openclaw.assistant.backend.AgentDiagnostics
import com.openclaw.assistant.backend.AgentEvent
import com.openclaw.assistant.backend.AgentMessage
import com.openclaw.assistant.backend.AgentSendOptions
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.backend.BackendType
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.chat.ChatMarkdownPreprocessor
import com.openclaw.assistant.gateway.AgentInfo
import com.openclaw.assistant.speech.SpeechRecognizerManager
import com.openclaw.assistant.speech.SpeechResult
import com.openclaw.assistant.speech.TTSManager
import com.openclaw.assistant.speech.TTSState
import com.openclaw.assistant.speech.VoiceCue
import com.openclaw.assistant.speech.VoiceCuePlayer
import com.openclaw.assistant.speech.StreamingSpeechCoordinator
import com.openclaw.assistant.ui.voice.ContinuousVoicePolicy
import com.openclaw.assistant.ui.voice.LocalFastPathOutcome
import com.openclaw.assistant.ui.voice.LocalVoiceIntentDispatcher
import com.openclaw.assistant.ui.voice.VoiceSessionGuard
import com.openclaw.assistant.ui.voice.VoiceTurnResumeGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

private const val TAG = "ChatViewModel"
private const val INITIAL_FILLER_DELAY_MS = 750L
private const val INTERRUPT_LISTEN_DELAY_MS = 350L
private const val VOICE_SUBMIT_DEDUPE_MS = 1_500L
private const val STREAM_SPEECH_END = "\u0000__end__"

data class PendingFileAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val base64: String,
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val isUser: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val attachments: List<com.openclaw.assistant.chat.ChatMessageContent> = emptyList()
)

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isListening: Boolean = false,
    val isThinking: Boolean = false,
    val isSpeaking: Boolean = false,
    val isPreparingSpeech: Boolean = false,
    val error: String? = null,
    val partialText: String = "", // For real-time speech transcription
    val availableAgents: List<AgentInfo> = emptyList(),
    val selectedAgentId: String? = null, // null = use default from settings
    val defaultAgentId: String = "main", // From settings, for display when agent list unavailable
    val isPairingRequired: Boolean = false,
    val deviceId: String? = null,
    val pendingToolCalls: List<String> = emptyList(),
    val isNodeChatMode: Boolean = false,
    val pendingGatewayTrust: com.openclaw.assistant.node.NodeRuntime.GatewayTrustPrompt? = null,
    val displayName: String = "",
    val attachments: List<PendingFileAttachment> = emptyList(),
    /** Normalised microphone loudness (0..1) for the voice screen. */
    val voiceInputLevel: Float = 0f,
    /** True while Voice Mode is open, so the activity keeps the session alive. */
    val voiceModeActive: Boolean = false,
    /** Listening language tag for Voice Mode. Empty means Auto. */
    val voiceLanguage: String = "",
    /** Hands-free continuous voice loop enabled for Voice Mode. */
    val continuousVoiceLoop: Boolean = true,
    /** True when the user muted the microphone inside Voice Mode. */
    val isVoiceMicMuted: Boolean = false,
    /** True while a matched on-device command runs, before any LLM call. */
    val isLocalFastPathRunning: Boolean = false,
    /** Recent replies the device produced itself, newest last. */
    val recentLocalReplies: List<String> = emptyList(),
    /** Capabilities the Mobile Bridge offers now, for the quick-action chips. */
    val availableBridgeCapabilities: Set<String> = emptySet(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val settings = SettingsRepository.getInstance(application)
    private val chatRepository = com.openclaw.assistant.data.repository.ChatRepository.getInstance(application)
    private val apiClient = OpenClawClient()
    private val nodeRuntime = (application as OpenClawApplication).nodeRuntime
    private val speechManager = SpeechRecognizerManager(application)
    private val voiceCues = com.openclaw.assistant.speech.VoiceCuePlayer(application)
    private val voiceSession = VoiceSessionGuard()
    /**
     * Session that owns the reply that is streaming or speaking now.
     * Null for text chat, which Voice Mode never owns.
     */
    @Volatile
    private var activeVoiceToken: VoiceSessionGuard.Token? = null
    private val useNodeChat: Boolean
        get() = settings.useNodeChat

    private var initialFillerPhraseJob: Job? = null
    private var auxiliarySpeechJob: Job? = null
    @Volatile private var ignoreNextTtsStop = false
    private val interruptReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (intent?.action != "com.openclaw.assistant.ACTION_INTERRUPT_TTS") return
            if (!_uiState.value.isSpeaking && !_uiState.value.isPreparingSpeech) return
            Log.d(TAG, "Barge-in interrupt received in ChatViewModel")
            interruptAndListen()
        }
    }

    // WakeLock to keep CPU alive during voice interaction with screen off
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    
    // Session Management
    private val _allSessions = MutableStateFlow<List<com.openclaw.assistant.data.local.entity.SessionEntity>>(emptyList())
    val allSessions: StateFlow<List<com.openclaw.assistant.data.local.entity.SessionEntity>> = _allSessions.asStateFlow()
    
    // Current Session
    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

    // Initial title passed via Intent (used before allSessions is loaded)
    private val _initialSessionTitle = MutableStateFlow<String?>(null)
    val initialSessionTitle: StateFlow<String?> = _initialSessionTitle.asStateFlow()

    // Whether selectSessionOnStart() was called (session set via Intent before init completes)
    private var sessionSelectedViaIntent = false

    // Set when user sends a message in nodeChat mode; cleared after TTS is triggered.
    // Avoids race condition between pendingRunCount→0 and chatMessages emitting.
    // Per-request ownership: a generation counter plus the originating voice turn id,
    // so overlapping requests cannot overwrite one another's pending state.
    private data class PendingNodeChat(val generation: Long, val voiceTurnId: Long, val startedAtMs: Long)
    private var pendingNodeChat: PendingNodeChat? = null
    private var nodeChatGenerationCounter: Long = 0L
    
    // Sync current session with Settings if needed, or just let UI drive it?
    // Let's load the last one if available, or create new.
    
    // Messages Flow - mapped from current Session ID
    private val _messagesFlow = _currentSessionId.flatMapLatest { sessionId ->
         if (sessionId != null) {
             chatRepository.getMessages(sessionId).map { entities ->
                 entities.map { entity ->
                     ChatMessage(
                         id = entity.id,
                         text = entity.content,
                         isUser = entity.isUser,
                         timestamp = entity.timestamp
                     )
                 }
             }
         } else {
             flowOf(emptyList())
         }
    }
    
    // We combine local/remote message streams into uiState
    init {
        val app = getApplication<Application>()
        androidx.core.content.ContextCompat.registerReceiver(
            app,
            interruptReceiver,
            android.content.IntentFilter("com.openclaw.assistant.ACTION_INTERRUPT_TTS"),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        _uiState.update {
            it.copy(
                isNodeChatMode = shouldUseNodeChatForCurrentTarget(),
                voiceLanguage = settings.speechLanguage,
                continuousVoiceLoop = settings.continuousVoiceLoop,
                availableBridgeCapabilities = readAvailableCapabilities(app),
            )
        }
        viewModelScope.launch {
            combine(
                com.openclaw.assistant.backend.BackendRepository.getInstance(app).backends,
                com.openclaw.assistant.ui.backend.ChatBackendTarget.selectedId,
            ) { _, _ -> shouldUseNodeChatForCurrentTarget() }
                .distinctUntilChanged()
                .collect { isNodeTarget ->
                    _uiState.update { it.copy(isNodeChatMode = isNodeTarget) }
                }
        }
        if (useNodeChat) {
            // Remote sessions/messages via NodeRuntime
            viewModelScope.launch {
                nodeRuntime.chatSessions.collect { sessions ->
                    val mapped = sessions.map { session ->
                        com.openclaw.assistant.data.local.entity.SessionEntity(
                            id = session.key,
                            title = session.displayName ?: session.key,
                            createdAt = session.updatedAtMs ?: System.currentTimeMillis()
                        )
                    }
                    _allSessions.value = mapped
                }
            }
            viewModelScope.launch {
                nodeRuntime.chatSessionKey.collect { key ->
                    _currentSessionId.value = key
                    // Extract agentId from session key format: "agent:<agentId>:<sessionName>"
                    val agentId = if (key.startsWith("agent:")) {
                        key.removePrefix("agent:").substringBefore(":")
                    } else null
                    _uiState.update { it.copy(selectedAgentId = agentId) }
                }
            }
            viewModelScope.launch {
                var previousCount = 0
                nodeRuntime.chatMessages.collect { messages ->
                    val uiMessages = messages.map { it.toUiChatMessage() }
                    _uiState.update { state ->
                        state.copy(messages = uiMessages)
                    }
                    // Trigger TTS when a new assistant message arrives after user sent a message
                    val pending = pendingNodeChat
                    if (uiMessages.size > previousCount && pending != null) {
                        val lastMessage = uiMessages.lastOrNull()
                        if (lastMessage != null && !lastMessage.isUser) {
                            val responseGeneration = pending.generation
                            val responseTurnId = pending.voiceTurnId
                            // Invalidate this pending request immediately so a later
                            // arrival cannot reuse it.
                            pendingNodeChat = null
                            // Ownership validation: reject stale/overwritten requests
                            // before any side effect (TTS, state, timers, sounds).
                            val stale = responseGeneration != nodeChatGenerationCounter ||
                                (responseTurnId != 0L && responseTurnId != activeListeningTurnId)
                            if (!stale) {
                                stopThinkingSound()
                                _uiState.update { it.copy(isThinking = false) }
                                afterResponseReceived(lastMessage.text, voiceTurnId = responseTurnId)
                            }
                        }
                    }
                    previousCount = uiMessages.size
                }
            }
            // Use pendingRunCount as the authoritative source for isThinking,
            // but only while we are still waiting for a response (pendingNodeChatTts=true).
            // Once the response message arrives (pendingNodeChatTts=false), do not
            // re-set isThinking=true even if runId cleanup is delayed.
            // NOTE: pendingNodeChatTts is intentionally NOT cleared here to avoid a race where
            // count drops to 0 before the async chat.history fetch completes, which would
            // prevent TTS from firing in chatMessages.collect.
            viewModelScope.launch {
                nodeRuntime.pendingRunCount.collect { count ->
                    if (count == 0) {
                        // Run finished: clear thinking state only.
                        // pendingNodeChatTts is managed by chatMessages.collect.
                        stopThinkingSound()
                        _uiState.update { it.copy(isThinking = false) }
                    } else if (pendingNodeChat != null) {
                        // Still waiting for response: set thinking
                        _uiState.update { it.copy(isThinking = true) }
                    }
                    // if count > 0 but pendingNodeChatTts=false: response already received,
                    // do NOT flip isThinking back to true
                }
            }
            viewModelScope.launch {
                nodeRuntime.chatError.collect { error ->
                    if (!error.isNullOrBlank()) {
                        stopThinkingSound()
                    }
                    _uiState.update { it.copy(error = error, isThinking = false) }
                }
            }
            viewModelScope.launch {
                nodeRuntime.chatPendingToolCalls.collect { calls ->
                    _uiState.update { state ->
                        state.copy(
                            pendingToolCalls = calls.map { call ->
                                val args = call.args?.toString()?.take(80)?.let { " $it" } ?: ""
                                "${call.name}$args"
                            }
                        )
                    }
                }
            }
            viewModelScope.launch {
                nodeRuntime.pendingGatewayTrust.collect { prompt ->
                    _uiState.update { it.copy(pendingGatewayTrust = prompt) }
                }
            }
            viewModelScope.launch {
                nodeRuntime.displayName.collect { name ->
                    _uiState.update { it.copy(displayName = name) }
                }
            }
            viewModelScope.launch {
                // If selectSessionOnStart was already called (from Intent), skip loadChat
                // to avoid a second bootstrap() that would clear in-flight pendingRuns.
                if (!sessionSelectedViaIntent) {
                    val key = nodeRuntime.chatSessionKey.value
                    nodeRuntime.loadChat(key)
                }
                nodeRuntime.refreshChatSessions()
            }
        } else {
            // Local DB sessions/messages (existing behavior)
            viewModelScope.launch {
                chatRepository.allSessions.collect { sessions ->
                    _allSessions.value = sessions
                }
            }
            viewModelScope.launch {
                _messagesFlow.collect { messages ->
                    _uiState.update { it.copy(messages = messages) }
                }
            }
            // Initial session setup (skip if already set via Intent)
            viewModelScope.launch {
                if (_currentSessionId.value != null) return@launch
                val latest = chatRepository.getLatestSession()
                if (latest != null) {
                    _currentSessionId.value = latest.id
                    settings.sessionId = latest.id
                } else {
                    createNewSession()
                }
            }
        }

        // Shared observation
        viewModelScope.launch {
            if (useNodeChat) {
                // Skip the initial disconnected state to avoid showing error on startup
                nodeRuntime.isConnected.drop(1).collect { connected ->
                    if (!connected) {
                        _uiState.update { it.copy(error = "Node gateway offline") }
                    } else {
                        _uiState.update { it.copy(error = null) }
                    }
                }
            }
        }

        // Observe agent list from NodeRuntime
        viewModelScope.launch {
            nodeRuntime.agentList.collect { agentListResult ->
                val apiDefaultId = agentListResult?.defaultId
                _uiState.update { state ->
                    // If user hasn't overridden the default agent, resolve it from the API's defaultId
                    val resolvedDefaultId = if (state.defaultAgentId == "main" && !apiDefaultId.isNullOrBlank()) {
                        apiDefaultId
                    } else {
                        state.defaultAgentId
                    }
                    state.copy(
                        availableAgents = agentListResult?.agents ?: emptyList(),
                        defaultAgentId = resolvedDefaultId
                    )
                }
            }
        }

        // Initialize default agent from settings (HTTP mode only; in Gateway mode,
        // the agent is resolved from the session key in chatSessionKey.collect above)
        val savedAgentId = settings.defaultAgentId
        if (savedAgentId.isNotBlank() && savedAgentId != "main") {
            if (useNodeChat) {
                _uiState.update { it.copy(defaultAgentId = savedAgentId) }
            } else {
                _uiState.update { it.copy(defaultAgentId = savedAgentId, selectedAgentId = savedAgentId) }
            }
        }

    }

    fun createNewSession() {
        if (useNodeChat) {
            val agentId = _uiState.value.selectedAgentId
            val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(java.util.Date())
            val key = if (!agentId.isNullOrBlank()) "agent:$agentId:chat-$ts" else "chat-$ts"
            Log.d("AgentDbg", "createNewSession: selectedAgentId=$agentId key=$key")
            nodeRuntime.switchChatSession(key)
            nodeRuntime.loadChat(key)
            nodeRuntime.refreshChatSessions()
            return
        }
        viewModelScope.launch {
            val simpleDateFormat = java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
            val app = getApplication<Application>()
            val newId = chatRepository.createSession(String.format(app.getString(com.openclaw.assistant.R.string.chat_session_title_format), simpleDateFormat.format(java.util.Date())))
            _currentSessionId.value = newId
            settings.sessionId = newId // Sync for API use
        }
    }

    fun selectSession(sessionId: String) {
        if (useNodeChat) {
            nodeRuntime.switchChatSession(sessionId)
            nodeRuntime.loadChat(sessionId)
        } else {
            _currentSessionId.value = sessionId
            settings.sessionId = sessionId
        }
    }

    // Called from ChatActivity.onCreate when a specific session ID is provided via Intent.
    // Must be called before the init coroutine runs (i.e., synchronously after ViewModel creation).
    fun selectSessionOnStart(sessionId: String, initialTitle: String? = null) {
        if (useNodeChat) {
            sessionSelectedViaIntent = true
            _currentSessionId.value = sessionId
            if (!initialTitle.isNullOrBlank()) {
                _initialSessionTitle.value = initialTitle
            }
            nodeRuntime.switchChatSession(sessionId)
            nodeRuntime.loadChat(sessionId)
            // After bootstrap (chat.history), re-apply the session label.
            // The gateway creates new sessions with the device name as default label,
            // so we patch after the session actually exists on the gateway.
            if (!initialTitle.isNullOrBlank()) {
                val label = initialTitle
                viewModelScope.launch {
                    withTimeoutOrNull(10_000L) {
                        nodeRuntime.chatSessions.first { sessions ->
                            sessions.any { it.key == sessionId }
                        }
                    }
                    nodeRuntime.patchChatSession(sessionId, label)
                    nodeRuntime.refreshChatSessions()
                }
            }
        } else {
            _currentSessionId.value = sessionId
            settings.sessionId = sessionId
        }
    }

    fun deleteSession(sessionId: String) {
        if (useNodeChat) {
            _uiState.update {
                it.copy(error = "Gateway session deletion is not supported yet. Please keep using session switch.")
            }
            return
        }
        // Immediate UI update if deleting current session
        val isCurrent = _currentSessionId.value == sessionId
        if (isCurrent) {
            _currentSessionId.value = null
        }

        viewModelScope.launch {
            chatRepository.deleteSession(sessionId)
            if (isCurrent) {
                // Determine if we should switch to another or create new
                val nextSession = chatRepository.getLatestSession()
                if (nextSession != null) {
                    _currentSessionId.value = nextSession.id
                    settings.sessionId = nextSession.id
                } else {
                    createNewSession()
                }
            }
        }
    }

    // TTSManager will be initialized from Activity
    private var ttsManager: TTSManager? = null
    private var initializedTtsType: String? = null

    /**
     * Initialize TTSManager from Activity, reusing it across recreation
     * unless the configured ttsType changed.
     */
    fun initializeTTS() {
        val desiredType = settings.ttsType
        if (ttsManager != null && initializedTtsType == desiredType) {
            Log.d(TAG, "initializeTTS skipped: reusing existing TTSManager (ttsType=$desiredType)")
            return
        }
        Log.d(TAG, "initializeTTS called (ttsType=$desiredType, prev=$initializedTtsType)")
        if (ttsManager != null) {
            runCatching { ttsManager?.shutdown() }
            ttsManager = null
            initializedTtsType = null
        }
        try {
            ttsManager = TTSManager(getApplication())
            val initialized = ttsManager?.initializeCurrentProvider() ?: false
            initializedTtsType = desiredType
            Log.d(TAG, "TTS initialized: $initialized, ready=${ttsManager?.isReady()}, error=${ttsManager?.getErrorMessage()}")
        } catch (e: Exception) {
            Log.e(TAG, "initializeTTS failed", e)
            ttsManager = null
            initializedTtsType = null
        }
    }

    /**
     * Called from ChatActivity.onResume() to refresh chat history in NodeChat mode.
     * Only refreshes when not currently thinking (i.e., no in-flight request).
     */
    fun refreshChatIfNeeded() {
        if (!useNodeChat) return
        if (_uiState.value.isThinking) return
        nodeRuntime.refreshChat()
    }

    fun acceptGatewayTrust() {
        nodeRuntime.acceptGatewayTrustPrompt()
    }

    fun declineGatewayTrust() {
        nodeRuntime.declineGatewayTrustPrompt()
    }



    fun setAgent(agentId: String?) {
        Log.d("AgentDbg", "setAgent: agentId=$agentId useNodeChat=$useNodeChat")
        _uiState.update { it.copy(selectedAgentId = agentId) }
        if (agentId.isNullOrBlank()) return
        if (useNodeChat) {
            // Gateway mode: agent is fixed per session key, do not switch sessions.
            // Agent selection is only available at session creation time.
            return
        }
        // HTTP mode: agentId is sent via x-openclaw-agent-id header in sendViaHttp
    }

    fun addAttachments(newAttachments: List<PendingFileAttachment>) {
        _uiState.update { it.copy(attachments = it.attachments + newAttachments) }
    }

    fun removeAttachment(id: String) {
        _uiState.update { it.copy(attachments = it.attachments.filterNot { att -> att.id == id }) }
    }

    private fun getEffectiveAgentId(): String? {
        val selected = _uiState.value.selectedAgentId
        if (selected != null) return selected
        val default = settings.defaultAgentId
        return if (default.isNotBlank() && default != "main") default else null
    }

    private fun shouldUseNodeChatForCurrentTarget(): Boolean {
        if (!useNodeChat) return false
        val app = getApplication<Application>()
        val backends = com.openclaw.assistant.backend.BackendRepository.getInstance(app).backends.value
        if (backends.isEmpty()) return true
        val selectedId = com.openclaw.assistant.ui.backend.ChatBackendTarget.selectedId.value
        val target = selectedId?.let { id -> backends.firstOrNull { it.id == id && it.enabled } }
            ?: backends.firstOrNull { it.isPrimary && it.enabled }
        return target?.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_GATEWAY
    }

    fun sendMessage(text: String) {
        if (text.isBlank() && _uiState.value.attachments.isEmpty()) return

        // A voice message belongs to the open Voice Mode session. Its token
        // makes late speech from this reply invalid after the screen closes.
        val fromVoiceMode = voiceSession.isOpen && lastInputWasVoice
        // Capture the listening turn that owns this request now. The response
        // may arrive after another turn starts, so it must not re-read the
        // mutable activeListeningTurnId later.
        val requestVoiceTurnId = if (fromVoiceMode) activeListeningTurnId else 0L
        activeVoiceToken = if (fromVoiceMode) voiceSession.beginRequest(fromVoiceMode = true) else {
            voiceSession.beginRequest(fromVoiceMode = false)
            null
        }
        if (fromVoiceMode) voiceSession.markProcessing()

        // A short on-device command must answer without network or LLM credit.
        // Anything that is not a clear command goes down the normal LLM path.
        if (lastInputWasVoice && _uiState.value.attachments.isEmpty()) {
            val app = getApplication<Application>()
            val dispatcher = buildLocalVoiceFastPath(app, requestVoiceTurnId)
            viewModelScope.launch {
                _uiState.update { it.copy(isLocalFastPathRunning = true) }
                try {
                    val outcome = dispatcher.handle(text)
                    if (com.openclaw.assistant.BuildConfig.DEBUG) {
                        // Never log the spoken text itself.
                        Log.d(TAG, "Voice fast path outcome=$outcome")
                    }
                } finally {
                    _uiState.update { it.copy(isLocalFastPathRunning = false) }
                }
            }
            return
        }

        sendToBackend(text, requestVoiceTurnId)
    }

    /**
     * One final speech result from Voice Mode.
     *
     * It always marks the turn as voice and goes through [sendMessage], which
     * calls [LocalVoiceIntentDispatcher] before any network or LLM call. A
     * device command therefore never leaves the phone, even when another voice
     * flag was reset while the recognizer was open.
     */
    fun sendVoiceUtterance(text: String) {
        if (text.isBlank()) return
        lastInputWasVoice = true
        sendMessage(text)
    }

    /**
     * Runs a quick-action chip from the chat screen.
     *
     * The chip text is a full command that [LocalVoiceIntentRouter] matches, so
     * the device answers it. A miss still goes to the LLM through the dispatcher.
     */
    fun sendQuickAction(utterance: String) {
        if (utterance.isBlank()) return
        val app = getApplication<Application>()
        val fromVoiceMode = voiceSession.isOpen && lastInputWasVoice
        val requestVoiceTurnId = if (fromVoiceMode) activeListeningTurnId else 0L
        viewModelScope.launch {
            _uiState.update { it.copy(isLocalFastPathRunning = true, error = null) }
            try {
                buildLocalVoiceFastPath(app, requestVoiceTurnId).handle(utterance)
            } finally {
                _uiState.update { it.copy(isLocalFastPathRunning = false) }
            }
        }
    }

    /**
     * Capability names the local voice path can run now.
     *
     * Bridge-visible capabilities plus the permission-free readers, so a
     * spoken volume or brightness question never leaves the phone.
     */
    private fun readAvailableCapabilities(app: Application): Set<String> = runCatching {
        val bridgeVisible = com.openclaw.assistant.bridge.BridgeRegistry()
            .visible(app, com.openclaw.assistant.bridge.MobileBridgeConfig.getInstance(app).allowedCapabilityGroups.value)
            .map { capability -> capability.name }
            .toSet()
        com.openclaw.assistant.ui.voice.LocalVoiceAvailability.resolve(bridgeVisible)
    }.getOrDefault(com.openclaw.assistant.ui.voice.LocalVoiceAvailability.ALWAYS_LOCAL)

    /**
     * Runs the local fast path for one utterance. The reply is delivered through
     * [afterResponseReceived] so VoiceSessionGuard, the continuous voice loop and
     * the speech provider behave exactly like a backend reply.
     */
    private fun buildLocalVoiceFastPath(app: Application, voiceTurnId: Long = 0L): LocalVoiceIntentDispatcher {
        val registry = com.openclaw.assistant.bridge.BridgeRegistry()
        val config = com.openclaw.assistant.bridge.MobileBridgeConfig.getInstance(app)
        return LocalVoiceIntentDispatcher(
            availableCapabilities = {
                runCatching {
                    com.openclaw.assistant.ui.voice.LocalVoiceAvailability.resolve(
                        registry.visible(app, config.allowedCapabilityGroups.value)
                            .map { capability -> capability.name }
                            .toSet(),
                    )
                }.getOrDefault(com.openclaw.assistant.ui.voice.LocalVoiceAvailability.ALWAYS_LOCAL)
            },  // chip row and dispatcher share the same gate
            executeCapability = { name, arguments ->
                withContext(Dispatchers.IO) {
                    registry.byName(name)?.execute(app, arguments)
                }
            },
            persistTurn = { turn, isUser -> chatRepository.addMessage(currentChatSessionId(), turn, isUser) },
            deliverReply = { reply ->
                _uiState.update { state ->
                    state.copy(
                        recentLocalReplies = MessageOriginResolver.recordLocalReply(
                            state.recentLocalReplies,
                            reply,
                        ),
                    )
                }
                afterResponseReceived(reply, voiceTurnId = voiceTurnId)
            },
            fallbackToLlm = { utterance -> sendToBackend(utterance, voiceTurnId) },
        )
    }

    private fun currentChatSessionId(): String =
        _currentSessionId.value ?: settings.sessionId.ifBlank { "agentvoice-chat" }

    private fun sendToBackend(text: String, voiceTurnId: Long = 0L) {
        if (isCleared) return
        if (shouldUseNodeChatForCurrentTarget()) {
            // Check gateway health before sending; if not ready, show a clear error
            // instead of letting the message silently fail inside ChatController.
            if (!nodeRuntime.chatHealthOk.value) {
                Log.w(TAG, "sendMessage: chatHealthOk is false. useNodeChat=true")
                val app = getApplication<Application>()
                val errorMsg = app.getString(com.openclaw.assistant.R.string.error_gateway_not_connected)
                _uiState.update { it.copy(error = errorMsg) }
                return
            }
            val attachmentsToProcess = _uiState.value.attachments
            _uiState.update { it.copy(error = null, attachments = emptyList(), isThinking = true) }
            // Invalidate any older pending voice response before starting this one.
            val oldPending = pendingNodeChat
            if (oldPending != null && oldPending.voiceTurnId != 0L) {
                runCatching { nodeRuntime.abortChat() }
            }
            nodeChatGenerationCounter++
            pendingNodeChat = PendingNodeChat(
                generation = nodeChatGenerationCounter,
                voiceTurnId = voiceTurnId,
                startedAtMs = System.currentTimeMillis(),
            )
            startThinkingSound()
            scheduleInitialFillerPhrase()
            startWaitPhraseTimer() // Gateway 経由送信の待ちフレーズタイマー開始

            viewModelScope.launch {
                try {
                    val outgoing = attachmentsToProcess.map { att ->
                        val attachType = if (att.mimeType.startsWith("image/")) "image" else "image" // Gateway only supports image attachments
                        com.openclaw.assistant.chat.OutgoingAttachment(
                            type = attachType,
                            mimeType = att.mimeType,
                            fileName = att.fileName,
                            base64 = att.base64
                        )
                    }
                    nodeRuntime.sendChat(
                        message = text,
                        thinking = "low",
                        attachments = outgoing,
                        modelName = resolveSelectedOpenClawModel(),
                    )
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    pendingNodeChat = null
                    cancelInitialFillerPhrase()
                    cancelWaitPhraseTimer()
                    stopThinkingSound()
                    _uiState.update { it.copy(isThinking = false, error = e.message) }
                }
            }
            return
        }

        // Ensure we have a session
        val sessionId = _currentSessionId.value ?: settings.sessionId.ifBlank { "agentvoice-chat" }

        val httpAttachments = _uiState.value.attachments
        _uiState.update { it.copy(isThinking = true, attachments = emptyList()) }
        startThinkingSound()
        scheduleInitialFillerPhrase()
        startWaitPhraseTimer() // HTTP 経由送信の待ちフレーズタイマー開始

        viewModelScope.launch {
            try {
                if (useNodeChat) {
                    sendViaSelectedBackendInline(sessionId, text, httpAttachments, voiceTurnId)
                    return@launch
                }
                // The user turn is persisted inside sendViaHttp before any
                // network call so every backend path keeps history.
                sendViaHttp(sessionId, text, httpAttachments, voiceTurnId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                cancelInitialFillerPhrase()
                cancelWaitPhraseTimer()
                stopThinkingSound()
                _uiState.update { it.copy(isThinking = false, error = e.message) }
            }
        }
    }

    private suspend fun sendViaSelectedBackendInline(
        sessionId: String,
        text: String,
        attachments: List<PendingFileAttachment>,
        voiceTurnId: Long = 0L,
    ) {
        if (isCleared) return
        if (attachments.isNotEmpty()) {
            throw IllegalStateException("Attachments are only supported with OpenClaw chat in this build.")
        }
        val history = chatRepository.getRecentContextMessages(sessionId)
        chatRepository.addMessage(sessionId, text, isUser = true)
        val effectiveAgentId = getEffectiveAgentId()
        val target = resolveBackendTarget()
        val backendText = if (target != null && target.type != BackendType.OPENCLAW_GATEWAY) {
            streamViaAgentClient(target, sessionId, text, effectiveAgentId, history)
        } else {
            val legacy = trySendViaSelectedBackend(sessionId, text, effectiveAgentId)
                ?: throw IllegalStateException("No backend selected")
            chatRepository.addMessage(sessionId, legacy, isUser = false)
            legacy
        }
        if (isCleared) return
        stopThinkingSound()
        _uiState.update { state -> state.copy(isThinking = false) }
        afterResponseReceived(backendText, alreadySpoken = consumeStreamedSpeechFlag(), voiceTurnId = voiceTurnId)
    }

    private fun sendViaHttp(sessionId: String, text: String, attachments: List<PendingFileAttachment> = emptyList(), voiceTurnId: Long = 0L) {
        if (isCleared) return
        val httpUrl = settings.getChatCompletionsUrl()
        val authToken = settings.authToken.takeIf { it.isNotBlank() }
        val effectiveAgentId = getEffectiveAgentId()

        // Cancel any prior in-flight request before starting a new one so
        // overlapping sends cannot orphan an earlier job or its server run.
        val priorJob = activeChatJob
        val priorClient = activeClient
        priorJob?.cancel()
        if (activeChatJob === priorJob) activeChatJob = null
        if (priorClient != null && activeClient === priorClient) {
            activeClient = null
            chatRepository.applicationScope.launch { runCatching { priorClient.stopCurrentRun() } }
        }

        val job = chatRepository.applicationScope.launch {
            var invocationClient: AgentClient? = null
            try {
                if (isCleared) return@launch
                // Load prior completed turns for this session before persisting
                // the current user turn, so the same conversation continues.
                val history = chatRepository.getRecentContextMessages(sessionId)
                // Persist the user turn before the network call so no backend
                // path loses conversation history.
                chatRepository.addMessage(sessionId, text, isUser = true)

                // Hermes / OpenClaw HTTP stream through AgentClient so the reply
                // renders token by token instead of appearing all at once.
                // Attachments stay on the legacy OpenClaw HTTP path.
                val target = resolveBackendTarget()
                if (target != null &&
                    target.type != BackendType.OPENCLAW_GATEWAY &&
                    attachments.isEmpty()
                ) {
                    val streamed = streamViaAgentClient(target, sessionId, text, effectiveAgentId, history) { client ->
                        invocationClient = client
                    }
                    if (isCleared) return@launch
                    stopThinkingSound()
                    _uiState.update { it.copy(isThinking = false) }
                    afterResponseReceived(streamed, alreadySpoken = consumeStreamedSpeechFlag(), voiceTurnId = voiceTurnId)
                    return@launch
                }

                // Route through the selected backend when Chat has an explicit
                // override, otherwise through the Primary backend. If no
                // multi-backend config exists yet, fall back to the legacy
                // OpenClaw HTTP settings below.
                val backendText = trySendViaSelectedBackend(sessionId, text, effectiveAgentId)
                if (backendText != null) {
                    chatRepository.addMessage(sessionId, backendText, isUser = false)
                    viewModelScope.launch {
                        if (isCleared) return@launch
                        stopThinkingSound()
                        _uiState.update { it.copy(isThinking = false) }
                        afterResponseReceived(backendText, voiceTurnId = voiceTurnId)
                    }
                    return@launch
                }

                val result = apiClient.sendMessage(
                    httpUrl = httpUrl,
                    message = text,
                    sessionId = sessionId,
                    authToken = authToken,
                    agentId = effectiveAgentId,
                    modelName = resolveSelectedOpenClawModel(),
                    attachments = attachments.map { Pair(it.mimeType, it.base64) }
                )

                result.fold(
                    onSuccess = { response ->
                        val responseText = response.getResponseText() ?: "No response"
                        chatRepository.addMessage(sessionId, responseText, isUser = false)

                        viewModelScope.launch {
                            if (isCleared) return@launch
                            stopThinkingSound()
                            _uiState.update { it.copy(isThinking = false) }
                            afterResponseReceived(responseText, voiceTurnId = voiceTurnId)
                        }
                    },
                    onFailure = { error ->
                        viewModelScope.launch {
                            if (isCleared) return@launch
                            cancelInitialFillerPhrase()
                            stopThinkingSound()
                            _uiState.update { it.copy(isThinking = false, error = error.message) }
                        }
                    }
                )
            } catch (e: CancellationException) {
                // User cancelled: keep whatever already arrived, no error banner.
                if (!isCleared) {
                    cancelInitialFillerPhrase()
                    cancelWaitPhraseTimer()
                    stopThinkingSound()
                    _uiState.update { it.copy(isThinking = false) }
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    if (isCleared) return@launch
                    cancelInitialFillerPhrase()
                    stopThinkingSound()
                    _uiState.update { it.copy(isThinking = false, error = e.message) }
                }
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                if (activeChatJob === currentJob) activeChatJob = null
                val ic = invocationClient
                if (ic != null && activeClient === ic) activeClient = null
            }
        }
        activeChatJob = job
    }

    /**
     * Cancels the in-flight chat request (streaming or not) and best-effort
     * stops the run on the Hermes server. Safe to call when idle.
     */
    fun cancelActiveRequest() {
        val client = activeClient
        voiceSession.endRequest()
        activeChatJob?.cancel()
        activeChatJob = null
        activeClient = null
        pendingNodeChat = null
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        _uiState.update { it.copy(isThinking = false) }
        if (client != null) {
            if (isCleared) {
                chatRepository.applicationScope.launch { runCatching { client.stopCurrentRun() } }
            } else {
                viewModelScope.launch { runCatching { client.stopCurrentRun() } }
            }
        }
    }

    private fun afterResponseReceived(responseText: String, alreadySpoken: Boolean = false, voiceTurnId: Long = 0L) {
        // A cleared ViewModel must not speak, listen or update its state.
        if (isCleared) return
        // Ownership validation: reject stale voice responses before any side effect.
        if (voiceTurnId != 0L && voiceTurnId != activeListeningTurnId) {
            Log.d(TAG, "Ignoring stale voice response (turnId=$voiceTurnId, active=$activeListeningTurnId)")
            return
        }
        voiceSession.endRequest()
        val replyTurnId = voiceTurnId
        if (!voiceSession.canSpeak(activeVoiceToken)) {
            // The Voice Mode session that asked for this reply is closed.
            // Keep the text, but do not speak it and do not listen again.
            pendingNodeChat = null
            releaseWakeLock()
            sendResumeBroadcast()
            return
        }
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopAuxiliarySpeech()
        val sessionToken = activeVoiceToken ?: voiceSession.currentToken()
        if (settings.ttsEnabled) {
            if (alreadySpoken) {
                // The reply was read while it streamed; do not play it again.
                if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                        continuousVoiceLoop = settings.continuousVoiceLoop,
                        isMuted = _uiState.value.isVoiceMicMuted,
                        sessionOpen = voiceSession.isOpen,
                        isCurrentToken = voiceSession.isCurrent(sessionToken),
                        lastInputWasVoice = lastInputWasVoice,
                    )
                ) {
                    viewModelScope.launch {
                        delay(ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS)
                        if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                                continuousVoiceLoop = settings.continuousVoiceLoop,
                                isMuted = _uiState.value.isVoiceMicMuted,
                                sessionOpen = voiceSession.isOpen,
                                isCurrentToken = voiceSession.isCurrent(sessionToken),
                                lastInputWasVoice = lastInputWasVoice,
                            ) && claimListeningResume(replyTurnId)
                        ) {
                            startListeningInternal(
                                initialDelayMs = 0L,
                                forceRestart = true,
                                requireOpenSession = voiceSession.isOpen,
                            )
                        }
                    }
                } else {
                    releaseWakeLock()
                    sendResumeBroadcast()
                }
            } else {
                speak(responseText, replyTurnId)
            }
        } else if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                continuousVoiceLoop = settings.continuousVoiceLoop,
                isMuted = _uiState.value.isVoiceMicMuted,
                sessionOpen = voiceSession.isOpen,
                isCurrentToken = voiceSession.isCurrent(sessionToken),
                lastInputWasVoice = lastInputWasVoice,
            )
        ) {
            viewModelScope.launch {
                delay(ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS)
                if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                        continuousVoiceLoop = settings.continuousVoiceLoop,
                        isMuted = _uiState.value.isVoiceMicMuted,
                        sessionOpen = voiceSession.isOpen,
                        isCurrentToken = voiceSession.isCurrent(sessionToken),
                        lastInputWasVoice = lastInputWasVoice,
                    ) && claimListeningResume(replyTurnId)
                ) {
                    startListeningInternal(
                        initialDelayMs = 0L,
                        forceRestart = true,
                        requireOpenSession = voiceSession.isOpen,
                    )
                }
            }
        }
    }

    /**
     * S6: this turn claims its one listening resume. True only for the first
     * reply end of the turn, so a repeated TTS completion opens no second
     * capture. The microphone is only opened after the reply finished, so the
     * existing barge-in policy is unchanged.
     */
    private fun claimListeningResume(turnId: Long): Boolean = voiceTurnResumeGate.onReplyFinished(turnId)

    /**
     * A14: a failed or aborted reply must release the pending pause of the
     * current voice turn only when the resume policy still allows it now.
     * The policy is evaluated at call time so an exception before the normal
     * policy assignment cannot leave the pause stuck. This path never starts
     * the microphone.
     */
    private fun claimPendingResumeOnFailure(turnId: Long): Boolean {
        if (turnId != activeListeningTurnId) return false
        val sessionToken = activeVoiceToken ?: voiceSession.currentToken()
        val policyAllowsResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
            continuousVoiceLoop = settings.continuousVoiceLoop,
            isMuted = _uiState.value.isVoiceMicMuted,
            sessionOpen = voiceSession.isOpen,
            isCurrentToken = voiceSession.isCurrent(sessionToken),
            lastInputWasVoice = lastInputWasVoice,
        )
        return policyAllowsResume && claimListeningResume(turnId)
    }

    private var lastInputWasVoice = false
    private var lastVoiceSubmissionText: String? = null
    private var lastVoiceSubmissionAtMs = 0L

    /** True when the recognizer repeats the same final result quickly. */
    private fun isDuplicateVoiceSubmission(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        val now = android.os.SystemClock.elapsedRealtime()
        val duplicate = trimmed == lastVoiceSubmissionText &&
            now - lastVoiceSubmissionAtMs < VOICE_SUBMIT_DEDUPE_MS
        if (!duplicate) {
            lastVoiceSubmissionText = trimmed
            lastVoiceSubmissionAtMs = now
        }
        return duplicate
    }

    // Sequential speech for a streaming reply: one worker, one audio pipeline.
    private val speechSegments = Channel<String>(Channel.UNLIMITED)
    private var streamingSpeechJob: Job? = null
    private var streamingSpeechRequestId = 0L
    private var lastReplySpokenByStream = false
    private var listeningJob: kotlinx.coroutines.Job? = null

    /**
     * S6: one owner for the listening resume of a hands-free turn, so a silence
     * report and the end of the reply cannot resume the microphone twice or
     * not at all. See [VoiceTurnResumeGate].
     */
    private val voiceTurnResumeGate = VoiceTurnResumeGate()
    @Volatile private var activeListeningTurnId: Long = 0L

    /** Language the recognizer detected for the last utterance, used as a TTS hint. */
    @Volatile private var detectedInputLanguage: String? = null

    /** Chat request currently in flight, used by [cancelActiveRequest]. */
    @Volatile private var activeChatJob: Job? = null
    @Volatile private var activeClient: AgentClient? = null
    @Volatile private var isCleared = false

    fun attachSpeechContext(context: Context) {
        speechManager.attachForegroundContext(context)
    }

    fun detachSpeechContext(context: Context? = null) {
        speechManager.clearForegroundContext(context)
    }

    fun startListening() {
        startListeningInternal(initialDelayMs = 500L, forceRestart = false)
    }

    /**
     * Restarts the microphone for the open Voice Mode session only.
     *
     * A queued restart that runs after the screen closed sees a closed session
     * and returns, so a late callback can never wake a closed session.
     */
    fun restartVoiceListening() {
        startListeningInternal(initialDelayMs = 0L, forceRestart = true, requireOpenSession = true)
    }

    private fun startListeningInternal(
        initialDelayMs: Long,
        forceRestart: Boolean,
        requireOpenSession: Boolean = false,
    ) {
        Log.e(TAG, "startListening() called, isListening=${_uiState.value.isListening}")
        if (requireOpenSession && !voiceSession.isOpen) {
            Log.d(TAG, "Ignoring voice restart: the Voice Mode session is closed")
            return
        }
        if (voiceSession.state == VoiceSessionGuard.State.STOPPING) {
            Log.d(TAG, "Ignoring start: the Voice Mode session is stopping")
            return
        }
        if (_uiState.value.isListening && !forceRestart) return

        // Pause Hotword Service to prevent microphone conflict
        sendPauseBroadcast()

        // Keep CPU alive during voice interaction (screen off)
        acquireWakeLock()

        lastInputWasVoice = true // Mark as voice input
        detectedInputLanguage = null
        listeningJob?.cancel()
        _uiState.update { it.copy(isListening = false, isVoiceMicMuted = false, partialText = "", error = null) }

        // Stop TTS if speaking
        ttsManager?.stop()
        speechManager.stopListening()

        val startedForVoiceSession = requireOpenSession && voiceSession.isOpen
        // S6: open the listening turn synchronously so invalidation of older
        // pending responses happens before any coroutine is scheduled.
        val turnId = voiceTurnResumeGate.beginTurn()
        activeListeningTurnId = turnId
        if (com.openclaw.assistant.BuildConfig.DEBUG) {
            Log.d(TAG, "startListening: silenceTimeoutMs=${settings.speechSilenceTimeout} turnId=$turnId")
        }
        // Invalidate older pending node-chat voice responses so they cannot
        // trigger TTS or mutate the new turn's state.
        pendingNodeChat = null
        listeningJob = viewModelScope.launch {
            val startTime = android.os.SystemClock.elapsedRealtime()
            var hasActuallySpoken = false
            // S6: set when a silence error arrives while the assistant is
            // still busy. The microphone stays closed until the reply finishes.
            var pausedForReply = false

            // Play listening cue before opening the mic so it does not trigger STT in Loop mode
            if (lastInputWasVoice) {
                voiceCues.play(VoiceCue.LISTENING)
                delay(maxOf(initialDelayMs, 120L))
            } else {
                delay(initialDelayMs)
            }

            var effectiveLanguage: String? = settings.speechLanguage.ifEmpty { null }

            try {
                while (isActive && !hasActuallySpoken && !pausedForReply) {
                    // A closed Voice Mode session stops the loop before a new
                    // recognizer is created.
                    if (startedForVoiceSession && !voiceSession.isOpen) break
                    if (com.openclaw.assistant.BuildConfig.DEBUG) {
                        Log.d(TAG, "Starting speechManager.startListening()")
                    }
                    _uiState.update { it.copy(isListening = false, partialText = "") }

                    speechManager.startListening(effectiveLanguage, settings.speechSilenceTimeout).collect { result ->
                        if (com.openclaw.assistant.BuildConfig.DEBUG && result !is SpeechResult.RmsChanged) {
                            Log.d(TAG, "SpeechEvent: ${result::class.simpleName}")
                        }
                        when (result) {
                            is SpeechResult.Ready -> {
                                if (com.openclaw.assistant.BuildConfig.DEBUG) {
                                    Log.d(TAG, "SpeechResult.Ready (readiness): elapsed=${android.os.SystemClock.elapsedRealtime() - startTime}ms turnId=$turnId")
                                }
                                if (startedForVoiceSession && voiceSession.isOpen) {
                                    voiceSession.markListening()
                                }
                                _uiState.update {
                                    it.copy(
                                        isListening = true,
                                        partialText = "",
                                        error = null,
                                        voiceInputLevel = 0f,
                                    )
                                }
                            }
                            is SpeechResult.Listening -> {
                                _uiState.update { it.copy(isListening = true, error = null) }
                            }
                            is SpeechResult.RmsChanged -> {
                                val level = ((result.rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                                _uiState.update { it.copy(voiceInputLevel = level) }
                            }
                            is SpeechResult.DetectedLanguage -> {
                                // Use the spoken language as a hint for the reply voice.
                                detectedInputLanguage = result.languageTag
                            }
                            is SpeechResult.Processing -> {
                                _uiState.update { it.copy(isListening = false) }
                                // No sound here - thinking ACK sound will play when AI starts processing
                            }
                            is SpeechResult.PartialResult -> {
                                _uiState.update { it.copy(isListening = true, partialText = result.text) }
                            }
                            is SpeechResult.Result -> {
                                if (com.openclaw.assistant.BuildConfig.DEBUG) {
                                    Log.d(TAG, "SpeechResult.Result (final): elapsed=${android.os.SystemClock.elapsedRealtime() - startTime}ms turnId=$turnId")
                                }
                                hasActuallySpoken = true
                                _uiState.update {
                                    it.copy(isListening = false, partialText = "", voiceInputLevel = 0f)
                                }
                                // One spoken turn must not be sent twice when the
                                // recognizer emits a final result after a retry.
                                if (!isDuplicateVoiceSubmission(result.text)) {
                                    if (com.openclaw.assistant.BuildConfig.DEBUG) {
                                        Log.d(TAG, "sending utterance (send): turnId=$turnId")
                                    }
                                    sendVoiceUtterance(result.text)
                                }
                            }
                            is SpeechResult.Error -> {
                                val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
                                val isTimeout = result.code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                                              result.code == SpeechRecognizer.ERROR_NO_MATCH
                                val isRetryableStartError =
                                    result.code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                                    result.code == SpeechRecognizer.ERROR_CLIENT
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
                                        isMuted = _uiState.value.isVoiceMicMuted,
                                        sessionOpen = voiceSession.isOpen,
                                        assistantBusy = _uiState.value.isThinking || _uiState.value.isSpeaking,
                                    ),
                                )

                                if (isLanguageUnsupported && effectiveLanguage != null) {
                                    Log.w(TAG, "Speech language '$effectiveLanguage' unsupported, falling back to system default")
                                    effectiveLanguage = null
                                    speechManager.destroy()
                                    delay(300)
                                } else if (isRetryableStartError && elapsed < 10_000L) {
                                    Log.d(TAG, "Speech recognizer not ready yet ($result), retrying...")
                                    _uiState.update { it.copy(isListening = false, partialText = "") }
                                    speechManager.destroy()
                                    delay(500)
                                } else if (silenceDecision == VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY) {
                                    // S6: the assistant is still thinking. End this
                                    // capture, keep the session, and let the TTS
                                    // completion path reopen the microphone.
                                    Log.d(TAG, "Silence while the assistant is busy: resume listening after the reply")
                                    _uiState.update { it.copy(isListening = false, error = null) }
                                    if (voiceSession.isOpen) voiceSession.markProcessing()
                                    pausedForReply = true
                                } else if (silenceDecision == VoiceTurnResumeGate.SilenceDecision.IGNORED) {
                                    // S6: a duplicate or stale silence report. End
                                    // this capture and open nothing while the
                                    // assistant is busy.
                                    Log.d(TAG, "Duplicate or stale silence report, keeping the microphone closed")
                                    _uiState.update { it.copy(isListening = false, error = null) }
                                    pausedForReply = true
                                } else if (ContinuousVoicePolicy.isGracefulSilenceTimeout(
                                        errorCode = result.code,
                                        continuousVoiceLoop = settings.continuousVoiceLoop,
                                        isMuted = _uiState.value.isVoiceMicMuted,
                                        sessionOpen = voiceSession.isOpen,
                                    )
                                ) {
                                    Log.d(TAG, "Graceful silence timeout in continuous loop (code=${result.code}), restarting listening...")
                                    _uiState.update { it.copy(isListening = false, error = null) }
                                    speechManager.destroy()
                                    delay(300)
                                } else if (isTimeout && elapsed < settings.speechSilenceTimeout) {
                                    Log.d(TAG, "Speech timeout within ${settings.speechSilenceTimeout}ms window ($elapsed ms), retrying loop...")
                                    // Just fall through to next while iteration
                                    _uiState.update { it.copy(isListening = false) }
                                } else if (isTimeout) {
                                    // Timeout - stop listening silently (no error message)
                                    _uiState.update { it.copy(isListening = false, error = null) }
                                    lastInputWasVoice = false
                                    hasActuallySpoken = true // Break the while loop
                                } else {
                                    // Permanent error
                                    _uiState.update { it.copy(isListening = false, error = result.message) }
                                    lastInputWasVoice = false
                                    hasActuallySpoken = true // Break the while loop
                                }
                            }
                            else -> {}
                        }
                    }
                    
                    if (!hasActuallySpoken) {
                        delay(300) // Small gap between retries
                    }
                }
            } finally {
                // If the loop finishes (e.g. error or spoken), and we are NOT continuing to speak/think immediately,
                // we might want to resume hotword...
                // HOWEVER: if we successfully spoke, we are now "Thinking" or "Speaking", so we shouldn't resume yet.
                // We only resume if we are truly done (e.g. stopped listening without input).
                
                // But actually, sendMessage() triggers Thinking -> Speaking -> (maybe) startListening again.
                // So we should only resume hotword if we are definitely NOT going to loop back.
                
                if (!lastInputWasVoice) {
                    releaseWakeLock()
                    sendResumeBroadcast()
                }
            }
        }
    }

    /**
     * Changes the listening language from the Voice Mode switch.
     *
     * The setting is saved and the capture restarts only while this Voice Mode
     * session is still the current one, so a late restart can never wake the
     * microphone of a closed session.
     */
    fun setVoiceLanguage(tag: String?) {
        val normalized = tag?.trim()?.takeIf { it.isNotEmpty() } ?: ""
        settings.speechLanguage = normalized
        _uiState.update { it.copy(voiceLanguage = normalized) }

        if (!voiceSession.isOpen || _uiState.value.isVoiceMicMuted) return
        val token = voiceSession.currentToken() ?: return

        // Release the microphone before the new language is applied.
        releaseVoiceCapture()
        _uiState.update { it.copy(partialText = "") }

        viewModelScope.launch {
            kotlinx.coroutines.delay(350)
            if (!voiceSession.isOpen || !voiceSession.isCurrent(token)) return@launch
            if (!_uiState.value.voiceModeActive) return@launch
            startListeningInternal(initialDelayMs = 200L, forceRestart = true, requireOpenSession = true)
        }
    }

    fun stopListening() {
        releaseVoiceCapture()
        voiceCues.stop()
        sendResumeBroadcast()
    }

    /**
     * Releases the microphone capture owned by this ViewModel.
     *
     * It is idempotent: a cancelled job plus a released recognizer can be
     * asked to stop again without a second release.
     */
    private fun releaseVoiceCapture() {
        lastInputWasVoice = false // User manually stopped
        listeningJob?.cancel()
        listeningJob = null
        runCatching { speechManager.stopListening() }
        _uiState.update { it.copy(isListening = false, voiceInputLevel = 0f, partialText = "") }
        releaseWakeLock()
    }

    /**
     * Called by the chat screen when its Activity is destroyed.
     *
     * This is the last chance to close the microphone: the ViewModel can
     * outlive the screen, so no callback may keep listening after this point.
     */
    fun onHostDestroyed() {
        if (voiceSession.isOpen || _uiState.value.voiceModeActive) {
            setVoiceModeActive(false)
        } else {
            releaseVoiceCapture()
        }
    }

    /** Current Voice Mode session state, for the screen and for tests. */
    fun voiceSessionState(): VoiceSessionGuard.State = voiceSession.state

    /** Test/inspection hooks for response-ownership verification. */
    fun setActiveListeningTurnIdForTest(turnId: Long) { activeListeningTurnId = turnId }
    fun getActiveListeningTurnIdForTest(): Long = activeListeningTurnId
    fun afterResponseReceivedForTest(responseText: String, alreadySpoken: Boolean = false, voiceTurnId: Long = 0L) {
        afterResponseReceived(responseText, alreadySpoken, voiceTurnId)
    }
    fun speakForTest(text: String, listeningTurnId: Long = activeListeningTurnId) {
        speak(text, listeningTurnId)
    }
    internal fun setTtsManagerForTest(manager: TTSManager?) { ttsManager = manager }
    internal fun beginListeningTurnForTest(): Long {
        val turnId = voiceTurnResumeGate.beginTurn()
        activeListeningTurnId = turnId
        lastInputWasVoice = true
        return turnId
    }
    internal fun pauseForReplyForTest(turnId: Long): Boolean =
        voiceTurnResumeGate.onSilenceWhileBusy(turnId, keepLoop = true) ==
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY
    internal fun isPausedForReplyForTest(): Boolean = voiceTurnResumeGate.isPausedForReply()
    internal fun isResumeClaimedForTest(): Boolean = voiceTurnResumeGate.isResumeClaimed()
    internal fun claimListeningResumeForTest(turnId: Long): Boolean = claimListeningResume(turnId)
    fun setPendingNodeChatForTest(generation: Long, voiceTurnId: Long) {
        pendingNodeChat = PendingNodeChat(generation, voiceTurnId, System.currentTimeMillis())
    }
    fun getPendingNodeChatGenerationForTest(): Long = pendingNodeChat?.generation ?: 0L
    fun getPendingNodeChatVoiceTurnIdForTest(): Long = pendingNodeChat?.voiceTurnId ?: 0L
    fun clearPendingNodeChatForTest() { pendingNodeChat = null }
    fun getNodeChatGenerationCounterForTest(): Long = nodeChatGenerationCounter
    fun setNodeChatGenerationCounterForTest(value: Long) { nodeChatGenerationCounter = value }

    /** Called by the chat screen when Voice Mode opens or closes. */
    fun setContinuousVoiceLoop(enabled: Boolean) {
        settings.continuousVoiceLoop = enabled
        _uiState.update { it.copy(continuousVoiceLoop = enabled) }
    }

    fun toggleContinuousVoiceLoop() {
        setContinuousVoiceLoop(!_uiState.value.continuousVoiceLoop)
    }

    fun muteVoiceMic() {
        _uiState.update { it.copy(isVoiceMicMuted = true) }
        stopListening()
        voiceSession.markIdle()
    }

    fun unmuteVoiceMic() {
        _uiState.update { it.copy(isVoiceMicMuted = false) }
        if (_uiState.value.isSpeaking || _uiState.value.isPreparingSpeech) {
            interruptAndListen()
        } else {
            startListeningInternal(
                initialDelayMs = 500L,
                forceRestart = false,
                requireOpenSession = _uiState.value.voiceModeActive,
            )
        }
    }

    fun setVoiceModeActive(active: Boolean) {
        if (active) {
            voiceSession.open()
            _uiState.update {
                it.copy(
                    voiceModeActive = true,
                    voiceLanguage = settings.speechLanguage,
                    continuousVoiceLoop = settings.continuousVoiceLoop,
                    isVoiceMicMuted = false,
                )
            }
            return
        }

        // Closing Voice Mode ends the session before anything else runs, so a
        // late reply, cue or queued sentence cannot reach the next session.
        // requestStop() answers true only once per session, so a second close
        // request releases nothing again.
        val wasActive = _uiState.value.voiceModeActive || voiceSession.isOpen
        voiceSession.requestStop()
        val closeResult = voiceSession.close()
        _uiState.update {
            it.copy(
                voiceModeActive = false,
                isVoiceMicMuted = false,
                voiceInputLevel = 0f,
                isListening = false,
            )
        }

        if (wasActive) {
            // Release the microphone and the recognizer, then the reply voice,
            // queued speech segments, waiting cues and audio focus.
            releaseVoiceCapture()
            stopSpeaking()
        }

        // Cancel only a request that this Voice Mode session started.
        if (closeResult.cancelVoiceRequest) {
            if (pendingNodeChat != null) {
                pendingNodeChat = null
                nodeRuntime.abortChat()
            }
            cancelActiveRequest()
        }
    }

    private fun consumeStreamedSpeechFlag(): Boolean {
        val spoken = lastReplySpokenByStream
        lastReplySpokenByStream = false
        return spoken
    }

    private var speakingJob: kotlinx.coroutines.Job? = null
    private val speechRequests = SpeechRequestTracker()

    private fun nextSpeechRequestId(): Long = speechRequests.nextRequest()

    private fun isCurrentSpeechRequest(requestId: Long): Boolean = speechRequests.isCurrent(requestId)

    private fun ensureCurrentSpeechRequest(requestId: Long) {
        if (!isCurrentSpeechRequest(requestId)) {
            throw CancellationException("Speech request superseded")
        }
    }

    // Wait for the previous speech job to unwind before starting replacement playback.
    private suspend fun cancelSupersededSpeech(previousJob: Job?) {
        _uiState.update { it.copy(isSpeaking = false, isPreparingSpeech = false) }
        cancelAndAwaitSpeechReplacement(previousJob, stopPlayback = { ttsManager?.stop() })
    }

    private fun speak(text: String, listeningTurnId: Long = activeListeningTurnId) {
        // Reject stale responses before any TTS init/playback.
        if (listeningTurnId != 0L && listeningTurnId != activeListeningTurnId) {
            Log.d(TAG, "Ignoring stale speak (turnId=$listeningTurnId, active=$activeListeningTurnId)")
            return
        }
        val cleanText = com.openclaw.assistant.speech.TTSUtils.stripMarkdownForSpeech(text)
        val previousJob = speakingJob
        val requestId = nextSpeechRequestId()
        speakingJob = viewModelScope.launch {
            ignoreNextTtsStop = false
            var policyAllowsResume = false
            try {
                cancelSupersededSpeech(previousJob)
                ensureCurrentSpeechRequest(requestId)
                if (!voiceSession.canSpeak(activeVoiceToken)) return@launch
                _uiState.update { it.copy(isPreparingSpeech = true, isSpeaking = false) }
                if (lastInputWasVoice) voiceCues.play(VoiceCue.RESPONSE)

                val manager = ttsManager
                val success = if (manager != null && manager.isReady()) {
                    speakWithTTSManager(manager, cleanText, requestId)
                } else {
                    if (manager == null) {
                        Log.e(TAG, "TTS: ttsManager is null")
                    } else {
                        Log.e(TAG, "TTS: not ready – type=${settings.ttsType} error=${manager.getErrorMessage()}")
                    }
                    false
                }

                ensureCurrentSpeechRequest(requestId)
                _uiState.update { it.copy(isSpeaking = false, isPreparingSpeech = false) }

                if (ignoreNextTtsStop) {
                    return@launch
                }

                val sessionToken = activeVoiceToken ?: voiceSession.currentToken()
                val replyTurnId = listeningTurnId
                policyAllowsResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                        continuousVoiceLoop = settings.continuousVoiceLoop,
                        isMuted = _uiState.value.isVoiceMicMuted,
                        sessionOpen = voiceSession.isOpen,
                        isCurrentToken = voiceSession.isCurrent(sessionToken),
                        lastInputWasVoice = lastInputWasVoice,
                    )
                if (success && policyAllowsResume) {
                    // Explicit cleanup and wait briefly to avoid picking up TTS echo
                    speechManager.stopListening()
                    kotlinx.coroutines.delay(ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS)

                    // Restart listening only if the guard and loop state still allow it
                    ensureCurrentSpeechRequest(requestId)
                    if (ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                            continuousVoiceLoop = settings.continuousVoiceLoop,
                            isMuted = _uiState.value.isVoiceMicMuted,
                            sessionOpen = voiceSession.isOpen,
                            isCurrentToken = voiceSession.isCurrent(sessionToken),
                            lastInputWasVoice = lastInputWasVoice,
                        ) && claimListeningResume(replyTurnId)
                    ) {
                        startListeningInternal(
                            initialDelayMs = 0L,
                            forceRestart = true,
                            requireOpenSession = voiceSession.isOpen,
                        )
                    }
                } else {
                    // Conversation ended. On a TTS failure, release the pending
                    // pause (if any) so the gate is not left paused, but do not
                    // reopen the microphone: not every TTS failure resumes.
                    claimPendingResumeOnFailure(replyTurnId)
                    releaseWakeLock()
                    sendResumeBroadcast()
                }
            } catch (e: CancellationException) {
                if (ignoreNextTtsStop) {
                    Log.d(TAG, "Ignoring controlled TTS cancellation (requestId=$requestId)")
                    return@launch
                }
                Log.d(TAG, "TTS speak cancelled (requestId=$requestId)")
            } catch (e: Exception) {
                if (ignoreNextTtsStop) {
                    return@launch
                }
                Log.e(TAG, "TTS speak error", e)
                if (!isCurrentSpeechRequest(requestId)) {
                    return@launch
                }
                _uiState.update { it.copy(isSpeaking = false, isPreparingSpeech = false) }
                runCatching { ttsManager?.stop() }
                    .onFailure { Log.w(TAG, "TTS stop failed during error recovery", it) }
                claimPendingResumeOnFailure(listeningTurnId)
                releaseWakeLock()
                sendResumeBroadcast()
            } finally {
                if (isCurrentSpeechRequest(requestId)) {
                    speakingJob = null
                }
            }
        }
    }

    private suspend fun speakWithTTSManager(manager: TTSManager, text: String, requestId: Long): Boolean {
        // The recognizer language is only a fallback for the reply voice.
        manager.setLanguageHint(detectedInputLanguage)
        // Query the engine's actual max input length
        val engineMaxLen = com.openclaw.assistant.speech.TTSUtils.getMaxInputLength(null)
        // Further limit to 1000 for stability and consistent timeout behavior
        val maxLen = minOf(engineMaxLen, 1000)
        val chunks = com.openclaw.assistant.speech.TTSUtils.splitTextForTTS(text, maxLen)
        Log.d(TAG, "TTS splitting text (${text.length} chars) into ${chunks.size} chunks (targetMaxLen=$maxLen, engineMaxLen=$engineMaxLen)")

        for ((index, chunk) in chunks.withIndex()) {
            ensureCurrentSpeechRequest(requestId)
            val success = speakSingleChunkWithManager(manager, chunk, requestId)
            if (!success) {
                Log.e(TAG, "TTS chunk $index failed, aborting remaining chunks")
                return false
            }
        }
        return true
    }

    private suspend fun speakSingleChunkWithManager(manager: TTSManager, text: String, requestId: Long): Boolean {
        var completed = false
        var error = false
        
        try {
            ensureCurrentSpeechRequest(requestId)
            manager.speakWithProgress(text).collect { state ->
                ensureCurrentSpeechRequest(requestId)
                when (state) {
                    is TTSState.Preparing -> {
                        Log.d(TAG, "TTS Preparing")
                    }
                    is TTSState.Speaking -> {
                        Log.d(TAG, "TTS Speaking")
                        _uiState.update { it.copy(isPreparingSpeech = false, isSpeaking = true) }
                        if (settings.ttsBargeInEnabled) {
                            sendResumeBroadcast()
                        }
                    }
                    is TTSState.Done -> {
                        Log.d(TAG, "TTS Done")
                        completed = true
                        if (settings.ttsBargeInEnabled && !settings.continuousMode) {
                            sendPauseBroadcast()
                        }
                    }
                    is TTSState.Error -> {
                        if (ignoreNextTtsStop) {
                            Log.d(TAG, "Ignoring TTS stop during controlled interruption")
                            return@collect
                        }
                        Log.e(TAG, "TTS Error: ${state.message}")
                        error = true
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "TTS flow error", e)
            error = true
        }
        
        return completed && !error
    }

    fun stopSpeaking() {
        val resumeLoop = ContinuousVoicePolicy.shouldResumeListeningAfterStopSpeaking(
            continuousVoiceLoop = settings.continuousVoiceLoop,
            isMuted = _uiState.value.isVoiceMicMuted,
            sessionOpen = voiceSession.isOpen,
        )
        nextSpeechRequestId()
        lastInputWasVoice = resumeLoop
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        stopAuxiliarySpeech()
        ignoreNextTtsStop = true
        ttsManager?.stop()
        speakingJob?.cancel()
        speakingJob = null
        cancelStreamingSpeech()
        voiceCues.stop()
        _uiState.update { it.copy(isSpeaking = false, isPreparingSpeech = false) }
        if (resumeLoop) {
            startListeningInternal(
                initialDelayMs = INTERRUPT_LISTEN_DELAY_MS,
                forceRestart = true,
                requireOpenSession = voiceSession.isOpen,
            )
        } else {
            releaseWakeLock()
            sendResumeBroadcast()
        }
    }

    /**
     * Returns true if a voice conversation is currently active
     * (listening, thinking after voice input, or speaking a voice response).
     * Used by ChatActivity to avoid stopping the session when the screen turns off.
     */
    fun isVoiceSessionActive(): Boolean {
        val state = _uiState.value
        return state.voiceModeActive ||
            (lastInputWasVoice && (state.isListening || state.isThinking || state.isSpeaking))
    }

    fun interruptAndListen() {
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        stopAuxiliarySpeech()
        listeningJob?.cancel()
        nextSpeechRequestId()
        ignoreNextTtsStop = true
        ttsManager?.stop()
        speakingJob?.cancel()
        speakingJob = null
        cancelStreamingSpeech()
        voiceCues.stop()
        speechManager.stopListening()
        _uiState.update {
            it.copy(
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                isPreparingSpeech = false,
                partialText = "",
                error = null
            )
        }
        sendPauseBroadcast()
        startListeningInternal(
            initialDelayMs = INTERRUPT_LISTEN_DELAY_MS,
            forceRestart = true,
            requireOpenSession = voiceSession.isOpen,
        )
    }

    // REMOVED private fun addMessage because we now flow from DB

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val app = getApplication<Application>()
        val powerManager = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        wakeLock = powerManager.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK,
            "OpenClawAssistant::ChatWakeLock"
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

    /**
     * One short cue when the request starts. It never loops, and it is
     * muted by the user setting, silent mode and zero media volume.
     */
    private fun startThinkingSound() {
        if (!lastInputWasVoice) return
        if (!voiceSession.canSpeak(activeVoiceToken)) return
        voiceCues.play(VoiceCue.PROCESSING)
    }

    /** Stops a cue that is still audible. Safe when no cue plays. */
    private fun stopThinkingSound() {
        voiceCues.stop()
    }

    private fun enqueueStreamingSpeech(segment: String) {
        if (segment.isBlank() || !settings.ttsEnabled) return
        if (!voiceSession.canSpeak(activeVoiceToken)) return
        val manager = ttsManager?.takeIf { it.isReady() } ?: return

        if (streamingSpeechJob?.isActive != true) {
            cancelInitialFillerPhrase()
            cancelWaitPhraseTimer()
            ignoreNextTtsStop = false
            speakingJob?.cancel()
            speakingJob = null
            val requestId = nextSpeechRequestId()
            streamingSpeechRequestId = requestId
            lastReplySpokenByStream = true
            _uiState.update { it.copy(isPreparingSpeech = true, isSpeaking = false) }
            voiceCues.stop()

            streamingSpeechJob = viewModelScope.launch {
                var firstSegment = true
                try {
                    while (isActive) {
                        val segment = speechSegments.receiveCatching().getOrNull() ?: break
                        if (segment == STREAM_SPEECH_END) break
                        ensureCurrentSpeechRequest(requestId)
                        _uiState.update { it.copy(isPreparingSpeech = false, isSpeaking = true) }
                        if (firstSegment) {
                            voiceCues.play(VoiceCue.RESPONSE)
                            firstSegment = false
                        }
                        if (!speakSingleChunkWithManager(manager, segment, requestId)) break
                    }
                } catch (_: CancellationException) {
                } catch (e: Exception) {
                    Log.e(TAG, "Streaming speech failed", e)
                } finally {
                    if (isCurrentSpeechRequest(requestId)) {
                        _uiState.update { it.copy(isPreparingSpeech = false, isSpeaking = false) }
                    }
                }
            }
        }
        speechSegments.trySend(segment)
    }

    /** Waits until the streamed reply has been spoken. */
    private suspend fun awaitStreamingSpeech() {
        val job = streamingSpeechJob ?: return
        speechSegments.trySend(STREAM_SPEECH_END)
        withTimeoutOrNull(90_000L) { job.join() }
        streamingSpeechJob = null
    }

    private fun cancelStreamingSpeech() {
        while (speechSegments.tryReceive().isSuccess) { /* drain */ }
        streamingSpeechJob?.cancel()
        streamingSpeechJob = null
        lastReplySpokenByStream = false
    }

    private var waitPhraseJob: Job? = null

    private fun scheduleInitialFillerPhrase() {
        cancelInitialFillerPhrase()
        if (!settings.fillerPhrasesEnabled || !settings.ttsEnabled) return
        initialFillerPhraseJob = viewModelScope.launch {
            delay(INITIAL_FILLER_DELAY_MS)
            if (_uiState.value.isThinking && isActive) {
                playFillerPhrase()
            }
        }
    }

    private fun cancelInitialFillerPhrase() {
        initialFillerPhraseJob?.cancel()
        initialFillerPhraseJob = null
    }

    private fun stopAuxiliarySpeech() {
        val hadActiveAuxSpeech = auxiliarySpeechJob?.isActive == true
        auxiliarySpeechJob?.cancel()
        auxiliarySpeechJob = null
        if (hadActiveAuxSpeech) {
            ttsManager?.stop()
        }
    }

    private fun startWaitPhraseTimer() {
        waitPhraseJob?.cancel()
        if (!settings.fillerPhrasesEnabled || !settings.ttsEnabled) return
        waitPhraseJob = viewModelScope.launch {
            delay(5000) // 5秒待機
            if (_uiState.value.isThinking && isActive) {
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
        val app = getApplication<Application>()
        val phrase = app.getString(R.string.filler_ok)

        stopAuxiliarySpeech()
        var playbackJob: Job? = null
        playbackJob = viewModelScope.launch {
            try {
                ttsManager?.speakWithProgress(phrase)?.collect {} // 発話完了を待たない（progress監視のみだが実質投げっぱなし）
            } catch (_: kotlinx.coroutines.CancellationException) {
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
        val app = getApplication<Application>()
        val waitPhrases = listOf(
            app.getString(R.string.wait_phrase_let_me_think),
            app.getString(R.string.wait_phrase_one_moment),
            app.getString(R.string.wait_phrase_checking)
        )
        val phrase = waitPhrases.random()

        stopAuxiliarySpeech()
        var playbackJob: Job? = null
        playbackJob = viewModelScope.launch {
            try {
                ttsManager?.speakWithProgress(phrase)?.collect {}
            } catch (_: kotlinx.coroutines.CancellationException) {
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

    override fun onCleared() {
        isCleared = true
        cancelActiveRequest()
        super.onCleared()
        cancelInitialFillerPhrase()
        cancelWaitPhraseTimer()
        stopThinkingSound()
        stopAuxiliarySpeech()
        voiceSession.close()
        listeningJob?.cancel()
        listeningJob = null
        runCatching { getApplication<Application>().unregisterReceiver(interruptReceiver) }
        speechManager.destroy()
        cancelStreamingSpeech()
        voiceCues.release()
        releaseWakeLock()
        sendResumeBroadcast()
        runCatching { ttsManager?.shutdown() }
        ttsManager = null
        initializedTtsType = null
    }

    private fun sendPauseBroadcast() {
        val intent = android.content.Intent("com.openclaw.assistant.ACTION_PAUSE_HOTWORD")
        intent.setPackage(getApplication<Application>().packageName)
        getApplication<Application>().sendBroadcast(intent)
    }
    
    private fun sendResumeBroadcast() {
        val intent = android.content.Intent("com.openclaw.assistant.ACTION_RESUME_HOTWORD")
        intent.setPackage(getApplication<Application>().packageName)
        getApplication<Application>().sendBroadcast(intent)
    }

    private fun com.openclaw.assistant.chat.ChatMessage.toUiChatMessage(): ChatMessage {
        val mergedText = content.joinToString("\n") { it.text ?: "" }.trim().ifBlank { "(thinking)" }
        val preprocessed = ChatMarkdownPreprocessor.preprocess(mergedText)
        val isUserMessage = role.equals("user", ignoreCase = true)
        val attachmentContents = content.filter { it.type != "text" && it.base64 != null }
        return ChatMessage(
            id = id,
            text = preprocessed,
            isUser = isUserMessage,
            timestamp = timestampMs ?: System.currentTimeMillis(),
            attachments = attachmentContents
        )
    }

    /**
     * Sends `text` through the Chat-selected backend, or the Primary backend
     * when the selector is set to Primary. Returns null only when there are no
     * configured multi-backends yet, in which case callers use the legacy
     * OpenClaw HTTP settings.
     */
    private suspend fun trySendViaSelectedBackend(sessionId: String, text: String, agentId: String?): String? {
        val ctx = getApplication<Application>().applicationContext
        val overrideId = com.openclaw.assistant.ui.backend.ChatBackendTarget.selectedId.value
        val voiceBridgeContext = if (lastInputWasVoice) {
            com.openclaw.assistant.bridge.BridgeContextSummary.buildForVoiceSession(ctx)
        } else {
            null
        }
        val historyEntities = chatRepository.getRecentContextMessages(sessionId)
        val history = historyEntities.map { m ->
            if (m.isUser) com.openclaw.assistant.backend.AgentMessage.user(m.content)
            else com.openclaw.assistant.backend.AgentMessage.assistant(m.content)
        }
        return com.openclaw.assistant.backend.PrimaryBackendDispatcher.send(
            context = ctx,
            userText = text,
            backendId = overrideId,
            sessionId = sessionId,
            agentId = agentId,
            systemContext = voiceBridgeContext,
            history = history,
        )?.text
    }

    /**
     * The backend the Chat screen should talk to: the explicit Chat selector,
     * else the persisted Primary backend. Null when no backend exists yet
     * (legacy single-endpoint installs before migration).
     */
    private fun resolveBackendTarget(): AgentBackendConfig? {
        val ctx = getApplication<Application>().applicationContext
        val enabled = BackendRepository.getInstance(ctx).backends.value.filter { it.enabled }
        if (enabled.isEmpty()) return null
        val overrideId = com.openclaw.assistant.ui.backend.ChatBackendTarget.selectedId.value
        return overrideId?.let { id -> enabled.firstOrNull { it.id == id } }
            ?: enabled.firstOrNull { it.isPrimary }
    }

    /**
     * Streams one user message through [AgentClient] and renders tokens as they
     * arrive. Persists the user turn (already saved by the caller) and the final
     * assistant turn, so conversation history is identical for every backend.
     *
     * On cancellation the partial reply is saved instead of being lost.
     */
    private suspend fun streamViaAgentClient(
        target: AgentBackendConfig,
        sessionId: String,
        text: String,
        agentId: String?,
        historyMessages: List<com.openclaw.assistant.data.local.entity.MessageEntity> = emptyList(),
        onClientCreated: ((AgentClient) -> Unit)? = null,
    ): String {
        val ctx = getApplication<Application>().applicationContext
        val client = AgentClientFactory.create(target)
        activeClient = client
        onClientCreated?.invoke(client)
        // Close the race where onCleared() ran before this client was registered:
        // stop the server run and abort instead of continuing after clear.
        if (isCleared || !currentCoroutineContext().isActive) {
            if (activeClient === client) activeClient = null
            chatRepository.applicationScope.launch { runCatching { client.stopCurrentRun() } }
            throw CancellationException("ViewModel cleared")
        }
        val placeholderId = "stream-" + UUID.randomUUID()
        val collected = StringBuilder()
        val run = AgentDiagnostics.beginMessage(ctx, target, text.length)
        lastReplySpokenByStream = false
        val speechCoordinator = if (settings.ttsEnabled && lastInputWasVoice && target.useStreaming) {
            StreamingSpeechCoordinator()
        } else {
            null
        }
        val outgoingMessages = buildList {
            if (lastInputWasVoice && target.type == BackendType.HERMES_API_SERVER) {
                com.openclaw.assistant.bridge.BridgeContextSummary.buildForVoiceSession(ctx)?.let {
                    add(AgentMessage.system(it))
                }
            }
            historyMessages.forEach { m ->
                if (m.isUser) add(AgentMessage.user(m.content)) else add(AgentMessage.assistant(m.content))
            }
            // The caller loads history before persisting the current user turn,
            // so always append the current user turn exactly once.
            add(AgentMessage.user(text))
        }
        try {
            client.sendMessage(
                messages = outgoingMessages,
                options = AgentSendOptions(
                    sessionId = sessionId,
                    stream = target.useStreaming,
                    extra = mapOf(
                        "agentId" to agentId.orEmpty(),
                    ),
                ),
            ).collect { event ->
                when (event) {
                    is AgentEvent.TokenDelta -> {
                        run.onToken(event.text.length)
                        appendStreamingDelta(placeholderId, collected, event.text)
                        speechCoordinator?.feed(event.text)?.forEach { enqueueStreamingSpeech(it) }
                    }
                    is AgentEvent.MessageDelta -> {
                        run.onToken(event.text.length)
                        appendStreamingDelta(placeholderId, collected, event.text)
                        speechCoordinator?.feed(event.text)?.forEach { enqueueStreamingSpeech(it) }
                    }
                    is AgentEvent.ToolProgress ->
                        com.openclaw.assistant.ui.backend.ToolProgressFeed.push(event)
                    is AgentEvent.Completed -> {
                        if (collected.isEmpty()) collected.append(event.finalText)
                    }
                    is AgentEvent.Error ->
                        throw RuntimeException("${target.displayName} error: ${event.message}", event.cause)
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            cancelStreamingSpeech()
            ttsManager?.stop()
            withContext(NonCancellable) {
                removeStreamingPlaceholder(placeholderId)
                // Do not persist a partial assistant reply: it would pollute
                // same-conversation context on the next turn.
                run.error("Cancelled")
            }
            throw e
        } catch (e: Throwable) {
            removeStreamingPlaceholder(placeholderId)
            run.error(e.message ?: e.javaClass.simpleName)
            throw e
        } finally {
            if (activeClient === client) activeClient = null
        }

        if (speechCoordinator != null) {
            val tail = speechCoordinator.flush()
            if (speechCoordinator.hasSpoken) {
                if (tail.isNotBlank()) enqueueStreamingSpeech(tail)
                awaitStreamingSpeech()
                lastReplySpokenByStream = true
            } else {
                lastReplySpokenByStream = false
            }
        }

        val finalText = collected.toString()
        removeStreamingPlaceholder(placeholderId)
        if (finalText.isBlank()) {
            throw IllegalStateException(
                "${target.displayName} returned an empty response. Check the backend model/provider configuration.",
            )
        }
        chatRepository.addMessage(sessionId, finalText, isUser = false)
        run.complete(finalText.length)
        return finalText
    }

    /** Adds or updates the in-progress assistant bubble for the current stream. */
    private fun appendStreamingDelta(placeholderId: String, collected: StringBuilder, delta: String) {
        collected.append(delta)
        val text = collected.toString()
        _uiState.update { state ->
            val exists = state.messages.any { it.id == placeholderId }
            val messages = if (exists) {
                state.messages.map { if (it.id == placeholderId) it.copy(text = text) else it }
            } else {
                state.messages + ChatMessage(id = placeholderId, text = text, isUser = false)
            }
            state.copy(messages = messages, isThinking = false)
        }
    }

    private fun removeStreamingPlaceholder(placeholderId: String) {
        _uiState.update { state ->
            state.copy(messages = state.messages.filterNot { it.id == placeholderId })
        }
    }

    private suspend fun resolveSelectedOpenClawModel(): String? {
        val ctx = getApplication<Application>().applicationContext
        val backends = com.openclaw.assistant.backend.BackendRepository.getInstance(ctx).backends.first()
            .filter { it.enabled }
        val overrideId = com.openclaw.assistant.ui.backend.ChatBackendTarget.selectedId.value
        val target = if (overrideId != null) {
            backends.firstOrNull { it.id == overrideId }
        } else {
            backends.firstOrNull { it.isPrimary }
        }
        return target?.takeIf {
            it.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_GATEWAY ||
                it.type == com.openclaw.assistant.backend.BackendType.OPENCLAW_HTTP
        }?.modelName?.takeIf { it.isNotBlank() }
    }
}
