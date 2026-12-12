package com.openclaw.assistant.speech

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.lang.ref.WeakReference
import java.util.Locale
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Speech Recognition Manager
 */
class SpeechRecognizerManager(private val context: Context) {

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

    private var recognizer: SpeechRecognizer? = null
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
        val langConfig = resolveRecognitionConfig(language, Build.VERSION.SDK_INT)

        android.util.Log.e(
            "SpeechRecognizerManager",
            "startListening called, explicit=${langConfig.extraLanguage}, isAuto=${langConfig.isAuto}, autoDetect=${langConfig.enableLanguageDetection}, isAvailable=${isAvailable()}"
        )

        // Always destroy and recreate recognizer to avoid race condition
        // between awaitClose cancel() and new startListening()
        withContext(Dispatchers.Main) {
            if (recognizer != null) {
                android.util.Log.d("SpeechRecognizerManager", "Destroying previous recognizer before recreation")
                try {
                    recognizer?.destroy()
                } catch (e: Exception) {
                    android.util.Log.w("SpeechRecognizerManager", "Failed to destroy previous recognizer", e)
                }
                recognizer = null
            }
            val recognitionContext = recognitionContext()
            if (SpeechRecognizer.isRecognitionAvailable(recognitionContext)) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(recognitionContext)
                android.util.Log.d("SpeechRecognizerManager", "Created new recognizer instance")
            }
        }

        if (recognizer == null) {
            android.util.Log.e("SpeechRecognizerManager", "Failed to create recognizer, sending error")
            trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_speech_client)))
            close()
            return@callbackFlow
        }
        val currentRecognizer = recognizer!!

        android.util.Log.d("SpeechRecognizerManager", "Setting recognition listener on recognizer")
        val events = object : RecognitionEvents {
            override fun onReadyForSpeech(params: Bundle?) {
                android.util.Log.d("SpeechRecognizerManager", "onReadyForSpeech: recognizer is ready for input")
                trySend(SpeechResult.Ready)
            }

            override fun onBeginningOfSpeech() {
                trySend(SpeechResult.Listening)
            }

            override fun onRmsChanged(rmsdB: Float) {
                trySend(SpeechResult.RmsChanged(rmsdB))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                android.util.Log.d("SpeechRecognizerManager", "onEndOfSpeech")
                trySend(SpeechResult.Processing)
            }

            override fun onError(error: Int) {
                android.util.Log.e("SpeechRecognizerManager", "onError: code=$error")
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
                
                trySend(SpeechResult.Error(errorMessage, error))
                
                // For critical errors, force recreation of the recognizer
                // Soft errors (No Match, Timeout) can reuse the instance for speed
                val isSoftError = error == SpeechRecognizer.ERROR_NO_MATCH ||
                                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

                if (!isSoftError) {
                    destroy()
                }

                close()
            }

            override fun onResults(results: Bundle?) {
                android.util.Log.d("SpeechRecognizerManager", "onResults received")
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val confidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                
                if (!matches.isNullOrEmpty()) {
                    val bestText = matches[0]
                    if (langConfig.isAuto) {
                        VoiceLanguage.detectBcp47Tag(bestText)?.let { detectedTag ->
                            trySend(SpeechResult.DetectedLanguage(detectedTag))
                        }
                    }
                    trySend(SpeechResult.Result(
                        text = bestText,
                        confidence = confidence?.getOrNull(0) ?: 0f,
                        alternatives = matches.drop(1)
                    ))
                } else {
                    trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_no_recognition_result), SpeechRecognizer.ERROR_NO_MATCH))
                }
                close()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    trySend(SpeechResult.PartialResult(matches[0]))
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
                    trySend(SpeechResult.DetectedLanguage(tag))
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
        currentRecognizer.setRecognitionListener(PlatformRecognitionListener(events))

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
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceTimeoutMs)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silenceTimeoutMs)
            
            // Try hidden/unofficial extra to enforce minimum length if supported
            putExtra("android.speech.extras.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS", silenceTimeoutMs)
        }

        // Run on Main thread
        android.util.Log.d("SpeechRecognizerManager", "Dispatching startListening(intent) to Main thread")
        withContext(Dispatchers.Main) {
             try {
                 android.util.Log.d("SpeechRecognizerManager", "Calling recognizer.startListening()")
                 currentRecognizer.startListening(intent)
             } catch (e: Exception) {
                 android.util.Log.e("SpeechRecognizerManager", "startListening() failed", e)
                 trySend(SpeechResult.Error(context.getString(com.openclaw.assistant.R.string.error_start_failed, e.message)))
                 close()
             }
        }

        awaitClose {
            android.util.Log.d("SpeechRecognizerManager", "awaitClose: flow closing, destroying recognizer")
            // Destroy recognizer immediately on close to ensure clean state
            // Next startListening() will create a fresh instance
            @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            kotlinx.coroutines.GlobalScope.launch(Dispatchers.Main) {
                try {
                    currentRecognizer.cancel()
                    currentRecognizer.destroy()
                } catch (e: Exception) {
                    android.util.Log.w("SpeechRecognizerManager", "awaitClose cleanup failed", e)
                }
            }
            recognizer = null
        }
    }

    /**
     * Stop listening manually
     */
    fun stopListening() { 
        // No-op, flow cancellation triggers cleanup
    }

    /**
     * Completely destroy the recognizer resources
     */
    fun destroy() {
        val currentRecognizer = recognizer
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        kotlinx.coroutines.GlobalScope.launch(Dispatchers.Main) {
            try {
                currentRecognizer?.destroy()
            } catch (e: Exception) {
                // Ignore
            }
        }
        recognizer = null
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
