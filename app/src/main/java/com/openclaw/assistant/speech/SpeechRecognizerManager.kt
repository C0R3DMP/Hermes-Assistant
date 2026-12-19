package com.openclaw.assistant.speech

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import com.openclaw.assistant.BuildConfig
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Speech Recognition Manager.
 *
 * One manager owns at most one microphone capture at a time. The capture is
 * tracked by [MicrophoneCapture], so:
 *  - [stopListening] cancels and destroys the platform recognizer at once,
 *    on the main thread, and repeated calls release nothing twice;
 *  - a callback from a closed capture can neither emit a result nor restart
 *    the microphone;
 *  - a stale flow that closes after a newer start cannot release or clear the
 *    new recognizer.
 */
class SpeechRecognizerManager(
    private val context: Context,
    internal val coordinator: SpeechMicrophoneCoordinator = SpeechMicrophoneCoordinator.processDefault,
) {

    data class RecognitionLanguageConfig(
        val isAuto: Boolean,
        val extraLanguage: String?,
        val extraLanguagePreference: String?,
        val enableLanguageDetection: Boolean,
        val enableLanguageSwitch: Boolean,
        val onlyReturnLanguagePreference: Boolean?,
        val allowedDetectionLanguages: List<String>,
    )

    companion object {
        /** Setting value that asks the recognizer to detect the spoken language. */
        const val AUTO_LANGUAGE = "auto"

        /** Languages the device recognizer may pick from in Auto mode. */
        val AUTO_DETECT_LANGUAGES = arrayListOf("ar-SA", "tr-TR", "en-US")

        /** API level 33 (Android 13) added EXTRA_ENABLE_LANGUAGE_DETECTION. */
        const val LANGUAGE_DETECTION_API = 33

        /** API level 34 (Android 14) added EXTRA_ENABLE_LANGUAGE_SWITCH. */
        const val LANGUAGE_SWITCH_API = 34

        /**
         * Minimum speech length asked of the provider. The silence extras are
         * advisory: Android does not guarantee that a recognition service
         * honors them. A short minimum avoids cutting off a quick answer; the
         * complete-silence length stays at the user timeout so a short clause
         * pause does not finalize the turn.
         */
        const val MINIMUM_SPEECH_LENGTH_MS = 1_000L

        fun completeSilenceLengthMs(silenceTimeoutMs: Long): Long = silenceTimeoutMs

        fun possiblyCompleteSilenceLengthMs(silenceTimeoutMs: Long): Long = silenceTimeoutMs

        fun minimumSpeechLengthMs(silenceTimeoutMs: Long): Long =
            minOf(MINIMUM_SPEECH_LENGTH_MS, silenceTimeoutMs)

        fun resolveRecognitionConfig(
            language: String?,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): RecognitionLanguageConfig {
            val explicitLanguage = language
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals(AUTO_LANGUAGE, ignoreCase = true) }
            val isAuto = explicitLanguage == null
            val enableDetection = isAuto && sdkInt >= LANGUAGE_DETECTION_API
            val enableSwitch = isAuto && sdkInt >= LANGUAGE_SWITCH_API
            return RecognitionLanguageConfig(
                isAuto = isAuto,
                extraLanguage = explicitLanguage,
                extraLanguagePreference = explicitLanguage,
                enableLanguageDetection = enableDetection,
                enableLanguageSwitch = enableSwitch,
                onlyReturnLanguagePreference = if (enableDetection) false else null,
                allowedDetectionLanguages = if (enableDetection) AUTO_DETECT_LANGUAGES.toList() else emptyList(),
            )
        }
    }

    private val captureGuard: MicrophoneCapture
        get() = coordinator.captureGuard

    /**
     * Start, stop and release state. One independent lock object guards every
     * transition; a start can no longer race a stop on another thread.
     */
    private val lifecycle: SpeechCaptureLifecycle
        get() = coordinator.lifecycle

    /**
     * S3: bounded wait for the main thread to finish a release. While a
     * release is still pending a new capture is refused, so an old and a new
     * recognizer never overlap.
     */
    private val releaseGate = coordinator.releaseGate

    /**
     * A3: per-instance ownership of the shared capture. A manager may only
     * stop or destroy the capture it started; it must never take or release
     * another manager's active capture.
     */
    private val ownedCaptureLock = Any()

    @Volatile
    private var ownedCapture: SpeechCaptureLifecycle.Capture? = null

    @Volatile private var captureStartElapsedMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    private var foregroundContextRef: WeakReference<Context>? = null

    fun attachForegroundContext(context: Context) {
        foregroundContextRef = WeakReference(context)
    }

    fun clearForegroundContext(context: Context? = null) {
        val current = foregroundContextRef?.get()
        if (context == null || current === context) {
            foregroundContextRef = null
        }
    }

    private fun recognitionContext(): Context {
        return foregroundContextRef?.get() ?: context
    }

    /** Current capture state, exposed for diagnostics and tests. */
    val captureState: MicrophoneCapture.State
        get() = captureGuard.state

    /**
     * Check if speech recognition is available
     */
    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(recognitionContext())
    }

    /**
     * Start speech recognition and return results as a Flow.
     *
     * A user-selected language ([language]) is sent to the recognizer as is.
     * A null or blank language is Auto mode: on Android 14+ the recognizer
     * detects Arabic, Turkish or English itself, so a Turkish sentence is not
     * written with Arabic letters. Older devices keep the system default.
     */
    fun startListening(language: String? = null, silenceTimeoutMs: Long = 2500L): Flow<SpeechResult> = callbackFlow {
        captureStartElapsedMs = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG) {
            android.util.Log.d("SpeechRecognizerManager", "startListening: silenceTimeoutMs=$silenceTimeoutMs")
        }
        val langConfig = resolveRecognitionConfig(language, Build.VERSION.SDK_INT)

        // One explicit start replaces any capture that is still open, so two
        // recognizers can never hold the microphone at the same time.
        stopListening()

        // S3: the previous release did not finish within its bounded wait, so
        // its recognizer may still hold the microphone. Refuse this start
        // instead of letting two recognizers overlap. The next explicit start
        // tries again once the queued release has completed.
        if (releaseGate.isPending()) {
            android.util.Log.w(
                "SpeechRecognizerManager",
                "A recognizer release is still pending, refusing to start a new capture",
            )
            trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_speech_busy)))
            close()
            return@callbackFlow
        }

        val handle = captureGuard.begin()
        if (handle == null) {
            android.util.Log.w("SpeechRecognizerManager", "A capture is still open, refusing to start a second one")
            trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_speech_busy)))
            close()
            return@callbackFlow
        }

        val capture = lifecycle.begin(handle)
        if (capture == null) {
            captureGuard.finish(handle)
            trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_speech_busy)))
            close()
            return@callbackFlow
        }
        synchronized(ownedCaptureLock) { ownedCapture = capture }

        val recognizer = withContext(Dispatchers.Main) { createRecognizer() }
        if (recognizer == null) {
            releaseCapture(capture)
            trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_speech_client)))
            close()
            return@callbackFlow
        }

        if (!lifecycle.attach(capture, recognizer)) {
            // A stop or a newer start won the race while this recognizer was
            // being created. It must never take the microphone of the current
            // capture, so destroy it here instead of attaching it.
            destroyRecognizer(recognizer)
            releaseCapture(capture)
            close()
            return@callbackFlow
        }
        android.util.Log.d("SpeechRecognizerManager", "Capture started, isAuto=${langConfig.isAuto}")

        fun emit(result: SpeechResult) {
            // A late callback of a closed capture must not reach the collector
            // and must not move the UI back to "listening".
            if (captureGuard.canEmit(handle)) {
                trySend(result)
            }
        }

        val events = object : RecognitionEvents {
            override fun onReadyForSpeech(params: Bundle?) {
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "SpeechRecognizerManager",
                        "onReadyForSpeech: elapsed=${SystemClock.elapsedRealtime() - captureStartElapsedMs}ms",
                    )
                }
                emit(SpeechResult.Ready)
            }

            override fun onBeginningOfSpeech() {
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "SpeechRecognizerManager",
                        "onBeginningOfSpeech: elapsed=${SystemClock.elapsedRealtime() - captureStartElapsedMs}ms",
                    )
                }
                captureGuard.markListening(handle)
                emit(SpeechResult.Listening)
            }

            override fun onRmsChanged(rmsdB: Float) {
                emit(SpeechResult.RmsChanged(rmsdB))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "SpeechRecognizerManager",
                        "onEndOfSpeech: elapsed=${SystemClock.elapsedRealtime() - captureStartElapsedMs}ms",
                    )
                }
                captureGuard.markProcessing(handle)
                emit(SpeechResult.Processing)
            }

            override fun onError(error: Int) {
                android.util.Log.e("SpeechRecognizerManager", "onError: code=$error")
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "SpeechRecognizerManager",
                        "onError: elapsed=${SystemClock.elapsedRealtime() - captureStartElapsedMs}ms",
                    )
                }
                val errorMessage = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> context.getString(com.openclaw.assistant.R.string.error_speech_audio)
                    SpeechRecognizer.ERROR_CLIENT -> context.getString(com.openclaw.assistant.R.string.error_speech_client)
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> context.getString(com.openclaw.assistant.R.string.error_speech_permissions)
                    SpeechRecognizer.ERROR_NETWORK -> context.getString(com.openclaw.assistant.R.string.error_speech_network)
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> context.getString(com.openclaw.assistant.R.string.error_speech_timeout)
                    SpeechRecognizer.ERROR_NO_MATCH -> context.getString(com.openclaw.assistant.R.string.error_speech_no_match)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> context.getString(com.openclaw.assistant.R.string.error_speech_busy)
                    SpeechRecognizer.ERROR_SERVER -> context.getString(com.openclaw.assistant.R.string.error_speech_server)
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> context.getString(com.openclaw.assistant.R.string.error_speech_input_timeout)
                    else -> context.getString(com.openclaw.assistant.R.string.error_speech_unknown, error)
                }

                emit(SpeechResult.Error(errorMessage, error))

                // The capture is finished. Release it exactly once here; the
                // close path sees an already released capture and destroys
                // nothing twice. A soft error is not reused silently.
                releaseCapture(capture)

                close()
            }

            override fun onResults(results: Bundle?) {
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "SpeechRecognizerManager",
                        "onResults: elapsed=${SystemClock.elapsedRealtime() - captureStartElapsedMs}ms (final)",
                    )
                }
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val confidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)

                if (!matches.isNullOrEmpty()) {
                    val bestText = matches[0]
                    if (langConfig.isAuto) {
                        VoiceLanguage.detectBcp47Tag(bestText)?.let { detectedTag ->
                            emit(SpeechResult.DetectedLanguage(detectedTag))
                        }
                    }
                    emit(SpeechResult.Result(
                        text = bestText,
                        confidence = confidence?.getOrNull(0) ?: 0f,
                        alternatives = matches.drop(1)
                    ))
                } else if (captureGuard.canEmit(handle)) {
                    trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_no_recognition_result), SpeechRecognizer.ERROR_NO_MATCH))
                }
                close()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    emit(SpeechResult.PartialResult(matches[0]))
                }
            }

            /**
             * Android 14+ reports the spoken language here when detection is
             * enabled. The tag is used as a hint for the reply voice.
             */
            override fun onLanguageDetection(results: Bundle?) {
                if (Build.VERSION.SDK_INT < LANGUAGE_DETECTION_API) return
                val tag = results?.getString(SpeechRecognizer.DETECTED_LANGUAGE)
                android.util.Log.d("SpeechRecognizerManager", "onLanguageDetection: tag=$tag")
                if (!tag.isNullOrBlank()) {
                    emit(SpeechResult.DetectedLanguage(tag))
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
        recognizer.setRecognitionListener(PlatformRecognitionListener(events))

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if (langConfig.extraLanguage != null) {
                // Explicit language (AR / TR / EN) is strictly honored.
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langConfig.extraLanguage)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langConfig.extraLanguagePreference)
            } else if (langConfig.enableLanguageDetection) {
                // Auto mode on API 33+: enable multi-language detection without forcing device locale (e.g. ar-SA).
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    ArrayList(langConfig.allowedDetectionLanguages)
                )
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                if (langConfig.enableLanguageSwitch) {
                    putExtra(
                        RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                        RecognizerIntent.LANGUAGE_SWITCH_BALANCED
                    )
                }
            } else {
                // Auto mode on older APIs: avoid forcing Arabic locale onto English/Turkish speech.
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.ROOT.toLanguageTag())
            }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // Silence tuning. These values only hint the provider: Android does not
            // guarantee that every recognition service honors them, and some
            // services impose their own endpointing. Keeping both silence lengths
            // at the requested timeout avoids a shorter "possibly complete"
            // threshold from finalizing a turn during a short clause pause. The
            // minimum speech length stays short so a quick answer is accepted.
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                completeSilenceLengthMs(silenceTimeoutMs),
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                possiblyCompleteSilenceLengthMs(silenceTimeoutMs),
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                minimumSpeechLengthMs(silenceTimeoutMs),
            )
        }

        // Run on Main thread
        withContext(Dispatchers.Main) {
            try {
                recognizer.startListening(intent)
            } catch (e: Exception) {
                android.util.Log.e("SpeechRecognizerManager", "startListening() failed", e)
                emit(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_start_failed, e.message)))
                releaseCapture(capture)
                close()
            }
        }

        awaitClose {
            // The collector stopped (X button, activity destroy, new start).
            // Release by capture only, so an old flow cannot touch a new one.
            releaseCapture(capture)
        }
    }

    private fun createRecognizer(): SpeechRecognizer? {
        val recognitionContext = recognitionContext()
        if (!SpeechRecognizer.isRecognitionAvailable(recognitionContext)) return null
        return try {
            SpeechRecognizer.createSpeechRecognizer(recognitionContext)
        } catch (e: Exception) {
            android.util.Log.e("SpeechRecognizerManager", "Failed to create recognizer", e)
            null
        }
    }

    /**
     * Stops the microphone become the capture becomes closed.
     *
     * Safe to call many times: only the call that still owns the recognizer
     * cancels and destroys it. The handle is closed before the platform calls,
     * so a queued callback can no longer emit a result.
     */
    fun stopListening() {
        // A3: take only this manager's capture. Another manager that owns the
        // microphone is left untouched.
        val capture = synchronized(ownedCaptureLock) {
            val current = ownedCapture
            ownedCapture = null
            current
        }
        releaseCapture(capture)
    }

    /** Alias of [stopListening]; kept for existing call sites. */
    fun destroy() {
        stopListening()
    }

    /**
     * Releases one capture. Exactly-once: the lifecycle returns the recognizer
     * to the first call only. A stale capture (an old flow that closes after a
     * newer start) owns nothing, so it can neither skip nor repeat the destroy
     * of the newer recognizer.
     */
    private fun releaseCapture(capture: SpeechCaptureLifecycle.Capture?) {
        synchronized(ownedCaptureLock) {
            if (ownedCapture === capture) ownedCapture = null
        }
        // Finish the ownership guard first: late callbacks are rejected from
        // this moment. The destroy below does not depend on that result.
        (capture?.handle as? MicrophoneCapture.Handle)?.let { captureGuard.finish(it) }
        val recognizer = lifecycle.release(capture) as SpeechRecognizer?
        if (recognizer != null) {
            destroyRecognizer(recognizer)
        }
    }

    /**
     * Releases the platform recognizer synchronously.
     *
     * The recognizer must be cancelled and destroyed before a new one is
     * created, otherwise two recognizers can briefly share the microphone and
     * recognition silently fails. When this is called off the main thread the
     * call blocks until the main thread has finished cancelling and destroying,
     * so callers (and especially [startListening]) never race the old release.
     */
    private fun destroyRecognizer(recognizer: SpeechRecognizer) {
        // Register the release before it can complete, so a fast main thread
        // cannot leave the gate pending forever.
        releaseGate.beginRelease()
        val action = {
            try {
                try {
                    recognizer.setRecognitionListener(null)
                } catch (_: Exception) {
                }
                try {
                    // cancel() ends the capture session; destroy() frees the client.
                    recognizer.cancel()
                } catch (e: Exception) {
                    android.util.Log.w("SpeechRecognizerManager", "Recognizer cancel failed", e)
                }
                try {
                    recognizer.destroy()
                } catch (e: Exception) {
                    android.util.Log.w("SpeechRecognizerManager", "Recognizer destroy failed", e)
                }
            } finally {
                releaseGate.completeRelease()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            val latch = java.util.concurrent.CountDownLatch(1)
            val posted = mainHandler.post {
                try {
                    action()
                } finally {
                    latch.countDown()
                }
            }
            if (!posted) {
                // The main looper is gone; release on this thread so the
                // recognizer is never leaked while its action stays queued.
                action()
                return
            }
            // S3: wait for the queued release to complete, not for a fixed
            // delay. Every wait is a bounded slice, so a lost or blocked main
            // thread cannot block this caller forever. On the timeout or an
            // interrupt the release stays pending, and startListening() then
            // refuses a new capture: no indefinite block and no overlap.
            while (latch.count > 0L) {
                val waitMs = releaseGate.nextWaitMs()
                if (waitMs <= 0L) {
                    android.util.Log.e(
                        "SpeechRecognizerManager",
                        "The main thread did not release the recognizer within " +
                            "${RecognizerReleaseGate.DEFAULT_TIMEOUT_MS} ms; new captures are refused",
                    )
                    break
                }
                try {
                    latch.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    android.util.Log.w(
                        "SpeechRecognizerManager",
                        "Interrupted while waiting for the recognizer release",
                    )
                    break
                }
            }
        }
    }

}

/**
 * Events of the platform recognizer.
 *
 * A Java bridge ([PlatformRecognitionListener]) forwards the platform
 * callbacks to this interface, so language detection stays available on
 * Android 14+.
 */
interface RecognitionEvents {
    fun onReadyForSpeech(params: Bundle?)
    fun onBeginningOfSpeech()
    fun onRmsChanged(rmsdB: Float)
    fun onBufferReceived(buffer: ByteArray?)
    fun onEndOfSpeech()
    fun onError(error: Int)
    fun onResults(results: Bundle?)
    fun onPartialResults(partialResults: Bundle?)
    fun onLanguageDetection(results: Bundle?)
    fun onEvent(eventType: Int, params: Bundle?)
}

/**
 * Speech recognition results
 */
sealed class SpeechResult {
    object Ready : SpeechResult()
    object Listening : SpeechResult()
    object Processing : SpeechResult()
    data class RmsChanged(val rmsdB: Float) : SpeechResult()
    data class PartialResult(val text: String) : SpeechResult()

    /** Language that the platform detected for the current utterance (BCP-47). */
    data class DetectedLanguage(val languageTag: String) : SpeechResult()
    data class Result(
        val text: String,
        val confidence: Float,
        val alternatives: List<String>
    ) : SpeechResult()
    data class Error(val message: String, val code: Int? = null) : SpeechResult()
}
