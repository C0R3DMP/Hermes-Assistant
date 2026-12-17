package com.openclaw.assistant.speech

import android.app.Application
import com.openclaw.assistant.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S3 integration: [SpeechRecognizerManager] must refuse a new capture while a
 * [RecognizerReleaseGate] release is still pending. This is the manager-side
 * half of the timeout path; the gate itself is covered by
 * [RecognizerReleaseGateTest], including late completion.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SpeechRecognizerManagerReleaseGateIntegrationTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun aPendingReleaseRefusesANewCaptureAsBusy() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val manager = SpeechRecognizerManager(context)
        val gate = releaseGateOf(manager)
        gate.beginRelease()

        val result = manager.startListening().first()

        assertTrue("a pending release must return an error", result is SpeechResult.Error)
        assertEquals(
            context.getString(R.string.error_speech_busy),
            (result as SpeechResult.Error).message,
        )
        assertTrue("the uncompleted release stays pending", gate.isPending())
    }

    private fun releaseGateOf(manager: SpeechRecognizerManager): RecognizerReleaseGate {
        val field = SpeechRecognizerManager::class.java.getDeclaredField("releaseGate")
        field.isAccessible = true
        return field.get(manager) as RecognizerReleaseGate
    }
}