package com.openclaw.assistant.speech

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import com.openclaw.assistant.R
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
class TwoSpeechRecognizerManagersA3Test {

    private var manager1: SpeechRecognizerManager? = null
    private var manager2: SpeechRecognizerManager? = null
    private var collectionJob1: Job? = null
    private var collectionJob2: Job? = null

    @Before
    fun setUp() {
        ShadowSpeechRecognizer.reset()
        SpeechMicrophoneCoordinator.resetForTest()
    }

    @After
    fun tearDown() {
        runCatching { collectionJob1?.cancel() }
        runCatching { collectionJob2?.cancel() }
        runCatching { manager1?.destroy() }
        runCatching { manager2?.destroy() }
        ShadowSpeechRecognizer.reset()
        SpeechMicrophoneCoordinator.resetForTest()
    }

    @Test
    fun twoManagersCannotOwnMicrophoneAtTheSameTime() = runTest {
        val context = RuntimeEnvironment.getApplication()
        manager1 = SpeechRecognizerManager(context)
        manager2 = SpeechRecognizerManager(context)
        val m1 = manager1!!
        val m2 = manager2!!

        val previousRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        collectionJob1 = launch { m1.startListening().collect { } }
        awaitRecognizerCreation(previousRecognizer, this.testScheduler)

        val firstRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertNotNull("manager1.startListening() must create a recognizer", firstRecognizer)

        val busyResult = m2.startListening().first()
        assertTrue("manager2 must be refused while manager1 is active", busyResult is SpeechResult.Error)
        assertEquals(
            context.getString(R.string.error_speech_busy),
            (busyResult as SpeechResult.Error).message,
        )
        assertSame(
            "manager2 must not create a second recognizer",
            firstRecognizer,
            ShadowSpeechRecognizer.getLatestSpeechRecognizer(),
        )

        m2.stopListening()
        assertFalse(
            "manager2.stopListening() must not stop manager1's capture",
            shadowOf(firstRecognizer).isDestroyed(),
        )
        assertTrue(
            "manager1 must still own its capture",
            m1.captureState != MicrophoneCapture.State.CLOSED,
        )

        m1.stopListening()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "manager1.stopListening() must release its recognizer",
            shadowOf(firstRecognizer).isDestroyed(),
        )

        val previousSecond = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        collectionJob2 = launch { m2.startListening().collect { } }
        awaitRecognizerCreation(previousSecond, this.testScheduler)

        val secondRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertNotNull("manager2.startListening() must succeed after manager1 stops", secondRecognizer)
        assertNotSame("manager2 must create a new recognizer", firstRecognizer, secondRecognizer)

        collectionJob1?.cancelAndJoin()
        collectionJob2?.cancelAndJoin()
        m1.destroy()
        m2.destroy()
    }

    private fun awaitRecognizerCreation(
        previous: SpeechRecognizer?,
        scheduler: TestCoroutineScheduler,
    ) {
        var elapsed = 0L
        while (ShadowSpeechRecognizer.getLatestSpeechRecognizer() === previous && elapsed < 5_000L) {
            scheduler.advanceTimeBy(50L)
            shadowOf(Looper.getMainLooper()).idle()
            elapsed += 50L
        }
        scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
    }
}
