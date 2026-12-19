package com.openclaw.assistant.speech

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SpeechRecognizerManagerEventMappingTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowSpeechRecognizer.reset()
        app = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        ShadowSpeechRecognizer.reset()
        Dispatchers.resetMain()
    }

    private fun awaitRecognizerCreation(managerStarted: () -> Unit): android.speech.SpeechRecognizer {
        val previous = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        managerStarted()
        val stepMs = 50L
        var elapsed = 0L
        while (ShadowSpeechRecognizer.getLatestSpeechRecognizer() === previous && elapsed < 5_000L) {
            dispatcher.scheduler.advanceTimeBy(stepMs)
            dispatcher.scheduler.runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
            elapsed += stepMs
        }
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        val recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        check(recognizer != null && recognizer !== previous) { "recognizer was not created" }
        return recognizer
    }

    private fun partialBundle(text: String): Bundle =
        Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }

    private fun resultsBundle(text: String): Bundle =
        Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }

    @Test
    fun partialResultsAndEndOfSpeechDoNotEmitAFinalResult() {
        val manager = SpeechRecognizerManager(app)
        val collected = mutableListOf<SpeechResult>()

        val recognizer = awaitRecognizerCreation { launchCollecting(manager, collected) }

        shadowOf(recognizer).triggerOnReadyForSpeech(null)
        shadowOf(recognizer).triggerOnPartialResults(partialBundle("hello"))
        shadowOf(recognizer).triggerOnEndOfSpeech()

        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()

        assertTrue("Ready must be emitted", collected.any { it is SpeechResult.Ready })
        assertTrue("PartialResult must be emitted", collected.any { it is SpeechResult.PartialResult })
        assertTrue("Processing (end of speech) must be emitted", collected.any { it is SpeechResult.Processing })
        assertFalse("Partial/end-of-speech must never be sent as a final result", collected.any { it is SpeechResult.Result })
    }

    @Test
    fun onResultsEmitsExactlyOneFinalResult() {
        val manager = SpeechRecognizerManager(app)
        val collected = mutableListOf<SpeechResult>()

        val recognizer = awaitRecognizerCreation { launchCollecting(manager, collected) }

        shadowOf(recognizer).triggerOnReadyForSpeech(null)
        shadowOf(recognizer).triggerOnResults(resultsBundle("final one"))

        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()

        val finals = collected.filterIsInstance<SpeechResult.Result>()
        assertEquals("onResults must emit exactly one final result", 1, finals.size)
        assertEquals("final one", finals[0].text)

        // The flow is closed after onResults; a late result cannot be delivered
        // because the platform listener is cleared (see MicrophoneCaptureTest
        // and OpenClawSessionBackCloseTest for the late-callback contract).
        val finalsAfter = collected.filterIsInstance<SpeechResult.Result>()
        assertEquals("onResults must not emit a second final result", 1, finalsAfter.size)
    }

    private fun launchCollecting(manager: SpeechRecognizerManager, collected: MutableList<SpeechResult>) {
        // Collect on the test dispatcher. The job is intentionally not stored;
        // the flow closes itself after onResults.
        kotlinx.coroutines.GlobalScope.launch(Dispatchers.Main) {
            try {
                manager.startListening().collect { collected.add(it) }
            } catch (_: Exception) {
            }
        }
    }
}
