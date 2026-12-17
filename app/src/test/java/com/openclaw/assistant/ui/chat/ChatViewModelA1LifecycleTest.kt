package com.openclaw.assistant.ui.chat

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.AgentBackendConfig
import com.openclaw.assistant.backend.AgentClient
import com.openclaw.assistant.backend.AgentClientFactory
import com.openclaw.assistant.backend.AgentEvent
import com.openclaw.assistant.backend.AgentMessage
import com.openclaw.assistant.backend.AgentSendOptions
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.backend.BackendType
import com.openclaw.assistant.backend.ConnectionTestResult
import com.openclaw.assistant.bridge.MobileBridgeConfig
import com.openclaw.assistant.gateway.AgentListResult
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import com.openclaw.assistant.speech.SpeechRecognizerManager
import com.openclaw.assistant.speech.TTSManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.coVerify
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A1 regression: a chat request must not outlive its ViewModel.
 *
 * The streaming send runs on ChatRepository.applicationScope. When the screen
 * closes, ViewModelStore.clear() cancels viewModelScope and calls onCleared().
 * The in-flight request must be cancelled, stopCurrentRun() must be invoked on
 * the application scope, and no speech, microphone restart, UI update or resume
 * broadcast may happen after the clear, even when the backend replies late.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelA1LifecycleTest {

    private lateinit var scheduler: TestCoroutineScheduler
    private lateinit var mainDispatcher: TestDispatcher
    private lateinit var appDispatcher: TestDispatcher
    private lateinit var appScope: CoroutineScope
    private lateinit var mockApp: OpenClawApplication
    private lateinit var mockSettings: SettingsRepository
    private lateinit var mockChatRepository: ChatRepository
    private lateinit var mockBackendRepository: BackendRepository
    private lateinit var tts: TTSManager
    private lateinit var backend: AgentBackendConfig

    private val startListeningCalls = AtomicInteger(0)
    private val ttsSpeakAttempts = AtomicInteger(0)
    private val broadcastCount = AtomicInteger(0)

    @Before
    fun setUp() {
        scheduler = TestCoroutineScheduler()
        mainDispatcher = StandardTestDispatcher(scheduler)
        appDispatcher = StandardTestDispatcher(scheduler)
        appScope = CoroutineScope(SupervisorJob() + appDispatcher)
        Dispatchers.setMain(mainDispatcher)

        val realApp = RuntimeEnvironment.getApplication()
        val mockNodeRuntime = mockk<NodeRuntime>(relaxed = true) {
            every { agentList } returns MutableStateFlow<AgentListResult?>(null)
        }

        mockApp = mockk<OpenClawApplication>(relaxed = true) {
            every { applicationContext } returns realApp
            every { packageManager } returns realApp.packageManager
            every { resources } returns realApp.resources
            every { getSystemService(any()) } answers { realApp.getSystemService(firstArg()) }
            every { getString(any()) } answers { realApp.getString(firstArg()) }
            every { registerReceiver(any(), any(), any()) } returns null
            every { sendBroadcast(any()) } answers { broadcastCount.incrementAndGet(); Unit }
            every { nodeRuntime } returns mockNodeRuntime
        }

        mockSettings = mockk<SettingsRepository>(relaxed = true) {
            every { continuousVoiceLoop } returns true
            every { speechLanguage } returns ""
            every { sessionId } returns "test-session"
            every { useNodeChat } returns false
            every { defaultAgentId } returns "main"
            every { ttsType } returns SettingsRepository.TTS_TYPE_LOCAL
            every { ttsEnabled } returns true
            every { fillerPhrasesEnabled } returns false
            every { getChatCompletionsUrl() } returns "http://localhost/chat"
            every { authToken } returns ""
        }

        mockChatRepository = mockk<ChatRepository>(relaxed = true) {
            every { allSessions } returns flowOf(emptyList())
            every { getMessages(any()) } returns flowOf(emptyList())
            every { applicationScope } returns appScope
            coEvery { getLatestSession() } returns SessionEntity(
                id = "test-session",
                title = "Test",
                createdAt = 1L,
            )
        }

        backend = AgentBackendConfig(
            id = "hermes-test",
            displayName = "Hermes Test",
            type = BackendType.HERMES_API_SERVER,
            enabled = true,
            isPrimary = true,
            baseUrl = "http://localhost",
            useStreaming = true,
        )

        mockBackendRepository = mockk<BackendRepository>(relaxed = true) {
            every { backends } returns MutableStateFlow(listOf(backend))
        }

        mockkObject(SettingsRepository.Companion)
        every { SettingsRepository.getInstance(any()) } returns mockSettings

        mockkObject(ChatRepository.Companion)
        every { ChatRepository.getInstance(any()) } returns mockChatRepository

        mockkObject(BackendRepository.Companion)
        every { BackendRepository.getInstance(any()) } returns mockBackendRepository

        val mockBridgeConfig = mockk<MobileBridgeConfig>(relaxed = true) {
            every { enabled } returns MutableStateFlow(false)
            every { allowedCapabilityGroups } returns MutableStateFlow(emptySet())
        }
        mockkObject(MobileBridgeConfig.Companion)
        every { MobileBridgeConfig.getInstance(any()) } returns mockBridgeConfig

        mockkObject(AgentClientFactory)

        // The microphone manager is constructed inside ChatViewModel. Track every
        // startListening call without creating a real recognizer.
        mockkConstructor(SpeechRecognizerManager::class)
        every { anyConstructed<SpeechRecognizerManager>().attachForegroundContext(any()) } just runs
        every { anyConstructed<SpeechRecognizerManager>().clearForegroundContext(any()) } just runs
        every { anyConstructed<SpeechRecognizerManager>().stopListening() } just runs
        every { anyConstructed<SpeechRecognizerManager>().destroy() } just runs
        every { anyConstructed<SpeechRecognizerManager>().startListening(any(), any()) } answers {
            startListeningCalls.incrementAndGet()
            emptyFlow()
        }

        tts = mockk<TTSManager>(relaxed = true) {
            every { isReady() } returns true
            every { speakWithProgress(any()) } answers {
                ttsSpeakAttempts.incrementAndGet()
                emptyFlow()
            }
            coEvery { speak(any()) } answers {
                ttsSpeakAttempts.incrementAndGet()
                true
            }
        }
    }

    @After
    fun tearDown() {
        appScope.cancel()
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun createVmInStore(): Pair<ViewModelStore, ChatViewModel> {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ChatViewModel(mockApp) as T
        }
        val vm = ViewModelProvider(store, factory)[ChatViewModel::class.java]
        return store to vm
    }

    /** A streaming backend that hangs until [gate] opens, then emits a late reply. */
    private class FakeStreamingAgentClient(
        override val config: AgentBackendConfig,
        private val gate: CompletableDeferred<Unit>,
    ) : AgentClient {
        val started = CompletableDeferred<Unit>()
        @Volatile var cancelled = false
        @Volatile var stopCalls = 0

        override suspend fun testConnection() = ConnectionTestResult(true, "ok")

        override fun sendMessage(
            messages: List<AgentMessage>,
            options: AgentSendOptions,
        ): Flow<AgentEvent> = flow {
            started.complete(Unit)
            gate.await()
            emit(AgentEvent.TokenDelta("late token"))
            emit(AgentEvent.TokenDelta(" more"))
            emit(AgentEvent.Completed("late reply"))
        }.onCompletion { cause ->
            if (cause is CancellationException) cancelled = true
        }

        override suspend fun stopCurrentRun(): Boolean {
            stopCalls++
            return true
        }
    }

    @Test
    fun textRequestInFlightIsCancelledWhenViewModelIsCleared() {
        val gate = CompletableDeferred<Unit>()
        val fake = FakeStreamingAgentClient(backend, gate)
        every { AgentClientFactory.create(any()) } returns fake

        val (store, vm) = createVmInStore()
        vm.setTtsManagerForTest(tts)

        vm.sendMessage("hello")
        scheduler.advanceUntilIdle()
        assertTrue("the streaming request must have started", fake.started.isCompleted)
        assertFalse("the request must still be in flight before clear", fake.cancelled)

        store.clear()

        val stateAfterClear = vm.uiState.value
        val broadcastsAfterClear = broadcastCount.get()

        // The backend replies after the ViewModel is gone.
        gate.complete(Unit)
        scheduler.advanceUntilIdle()

        assertTrue("the in-flight request must be cancelled on ViewModel clear", fake.cancelled)
        assertEquals("stopCurrentRun must be called once", 1, fake.stopCalls)
        assertEquals("startListening must not run after clear", 0, startListeningCalls.get())
        assertEquals("TTS must not speak after clear", 0, ttsSpeakAttempts.get())
        assertEquals("no UI state update may run after clear", stateAfterClear, vm.uiState.value)
        assertEquals(
            "no resume broadcast may run after clear",
            broadcastsAfterClear,
            broadcastCount.get(),
        )
        coVerify(exactly = 0) { tts.speak(any()) }
    }

    @Test
    fun voiceModeRequestInFlightIsCancelledWhenViewModelIsCleared() {
        val gate = CompletableDeferred<Unit>()
        val fake = FakeStreamingAgentClient(backend, gate)
        every { AgentClientFactory.create(any()) } returns fake

        val (store, vm) = createVmInStore()
        vm.setTtsManagerForTest(tts)
        vm.setVoiceModeActive(true)
        vm.beginListeningTurnForTest()

        vm.sendMessage("please summarize the quarterly report")
        scheduler.advanceUntilIdle()
        assertTrue("the voice streaming request must have started", fake.started.isCompleted)
        assertFalse("the request must still be in flight before clear", fake.cancelled)

        store.clear()

        val stateAfterClear = vm.uiState.value
        val broadcastsAfterClear = broadcastCount.get()

        // The backend replies after the Voice Mode session and ViewModel are gone.
        gate.complete(Unit)
        scheduler.advanceUntilIdle()

        assertTrue("the in-flight voice request must be cancelled on ViewModel clear", fake.cancelled)
        assertEquals("stopCurrentRun must be called once", 1, fake.stopCalls)
        assertEquals("startListening must not run after clear", 0, startListeningCalls.get())
        assertEquals("TTS must not speak after clear", 0, ttsSpeakAttempts.get())
        assertEquals("no UI state update may run after clear", stateAfterClear, vm.uiState.value)
        assertEquals(
            "no resume broadcast may run after clear",
            broadcastsAfterClear,
            broadcastCount.get(),
        )
        coVerify(exactly = 0) { tts.speak(any()) }
    }
}
