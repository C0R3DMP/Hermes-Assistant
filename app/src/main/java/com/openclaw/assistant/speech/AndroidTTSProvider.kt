package com.openclaw.assistant.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.openclaw.assistant.R
import com.openclaw.assistant.data.SettingsRepository
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

private const val TAG = "AndroidTTSProvider"

private val SENTENCE_ENDERS = listOf("。", "．", ". ", "! ", "? ", "！", "？")
private val COMMA_ENDERS = listOf("。", "，", ", ")

/**
 * Android native TTS provider (wrapper around TextToSpeech)
 */
class AndroidTTSProvider(private val context: Context) : TTSProvider {
    
    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var pendingSpeak: (() -> Unit)? = null
    private val settings = SettingsRepository.getInstance(context)
    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    private var focusRequest: android.media.AudioFocusRequest? = null

    /** Language that the recognizer detected for the current utterance. */
    private var languageHint: String? = null
    
    init {
        initialize()
    }
    
    private fun initialize() {
        val preferredEngine = settings.ttsEngine
        
        if (preferredEngine.isNotEmpty()) {
            Log.d(TAG, "Initializing with preferred engine: $preferredEngine")
            tts = TextToSpeech(context.applicationContext, { status ->
                if (status == TextToSpeech.SUCCESS) {
                    Log.d(TAG, "Initialized with preferred engine")
                    onInitSuccess()
                } else {
                    Log.w(TAG, "Preferred engine failed, falling back to default")
                    tryDefaultEngine()
                }
            }, preferredEngine)
        } else {
            tryDefaultEngine()
        }
    }
    
    private fun tryDefaultEngine() {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                Log.d(TAG, "Initialized with default engine")
                onInitSuccess()
            } else {
                Log.e(TAG, "Failed to initialize TTS")
            }
        }
    }
    
    private fun onInitSuccess() {
        isInitialized = true
        try {
            tts?.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not set audio attributes: ${e.message}")
        }
        setupVoice()
        pendingSpeak?.invoke()
        pendingSpeak = null
    }

    /**
     * Applies the language and the best installed voice for [text].
     *
     * The recognizer language is only a fallback: a reply in Arabic to an
     * English question must be read with an Arabic voice.
     */
    private fun setupVoice(text: String? = null) {
        val tts = this.tts ?: return

        // A language that the user picked wins; the detected spoken language
        // is only a hint when the setting is Auto.
        val fallbackTag = settings.speechLanguage.ifEmpty { languageHint ?: "" }.ifEmpty { null }
        val locale = if (text.isNullOrBlank()) {
            fallbackTag?.let { Locale.forLanguageTag(it) } ?: Locale.getDefault()
        } else {
            VoiceLanguage.localeFor(text, fallbackTag)
        }

        var result = tts.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "No TTS data for $locale, falling back")
            val fallback = fallbackTag?.let { Locale.forLanguageTag(it) }
            result = if (fallback != null && fallback != locale) {
                tts.setLanguage(fallback)
            } else {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.US)
            }
        }

        tts.setSpeechRate(settings.ttsSpeed.coerceIn(0.5f, 2.0f))
        tts.setPitch(1.0f)

        selectBestVoice(tts, tts.language ?: locale)
    }

    /**
     * Picks the best installed voice for [target]: offline first, then quality.
     * Network voices are a last resort because they add startup latency.
     */
    private fun selectBestVoice(tts: TextToSpeech, target: Locale) {
        try {
            val candidates = tts.voices
                ?.filter { it.locale.language == target.language }
                ?.filter { voice ->
                    voice.features?.none { it.contains("notInstalled", ignoreCase = true) } != false
                }
                .orEmpty()
            if (candidates.isEmpty()) return

            val best = candidates.maxByOrNull { voice ->
                var score = 0
                if (!voice.isNetworkConnectionRequired) score += 100
                score += when {
                    voice.quality >= 400 -> 40
                    voice.quality >= 300 -> 30
                    voice.quality >= 200 -> 15
                    else -> 0
                }
                if (voice.locale.country.equals(target.country, ignoreCase = true)) score += 10
                if (voice.features?.any { it.contains("female", ignoreCase = true) } == true) score += 1
                score
            }
            best?.let {
                if (tts.voice?.name != it.name) {
                    tts.voice = it
                    Log.d(TAG, "Selected voice ${it.name} (${it.locale}, quality=${it.quality}, network=${it.isNetworkConnectionRequired})")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error selecting voice: ${e.message}")
        }
    }
    
    override fun setLanguageHint(tag: String?) {
        languageHint = tag?.trim()?.takeIf { it.isNotEmpty() }
    }

    override suspend fun speak(text: String): Boolean {
        val maxLen = try {
            TextToSpeech.getMaxSpeechInputLength()
        } catch (e: Exception) {
            3900
        }
        
        val chunks = splitText(text, maxLen * 9 / 10)

        if (isInitialized) setupVoice(text)

        for ((index, chunk) in chunks.withIndex()) {
            val success = speakChunk(chunk, index == 0)
            if (!success) {
                Log.e(TAG, "TTS chunk $index failed")
                return false
            }
        }
        return true
    }
    
    private suspend fun speakChunk(text: String, isFirst: Boolean): Boolean {
        val timeoutMs = (30_000L + (text.length * 15L)).coerceAtMost(120_000L)
        
        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val utteranceId = UUID.randomUUID().toString()
                
                val listener = object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (continuation.isActive) continuation.resume(true)
                    }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                    override fun onError(utteranceId: String?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                }
                
                if (isInitialized) {
                    tts?.setOnUtteranceProgressListener(listener)
                    val queueMode = if (isFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    val speakResult = tts?.speak(text, queueMode, null, utteranceId)
                    
                    if (speakResult != TextToSpeech.SUCCESS) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                } else {
                    pendingSpeak = {
                        setupVoice()
                        tts?.setOnUtteranceProgressListener(listener)
                        val queueMode = if (isFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                        tts?.speak(text, queueMode, null, utteranceId)
                    }
                }
                
                continuation.invokeOnCancellation { tts?.stop() }
            }
        }
        
        return result ?: false
    }
    
    override fun stop() {
        tts?.stop()
        abandonAudioFocus()
    }

    /**
     * Speech ducks other audio instead of stopping it, so music resumes after
     * the answer. Focus is abandoned on done, stop and error.
     */
    private fun requestAudioFocus() {
        if (focusRequest != null) return
        runCatching {
            val request = android.media.AudioFocusRequest.Builder(
                android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            )
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener { }
                .build()
            focusRequest = request
            audioManager.requestAudioFocus(request)
        }
    }

    private fun abandonAudioFocus() {
        runCatching {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        }
        focusRequest = null
    }
    
    override fun shutdown() {
        tts?.shutdown()
        abandonAudioFocus()
        isInitialized = false
    }
    
    override fun isAvailable(): Boolean = isInitialized
    
    override fun getType(): String = TTSProviderType.LOCAL
    
    override fun getDisplayName(): String = context.getString(R.string.tts_provider_local_name)
    
    override fun isConfigured(): Boolean = true // Local TTS is always configured
    
    override fun getConfigurationError(): String? = null
    
    override fun speakWithProgress(text: String): Flow<TTSState> = callbackFlow {
        val utteranceId = UUID.randomUUID().toString()
        
        val listener = object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                trySend(TTSState.Speaking)
            }
            override fun onDone(utteranceId: String?) {
                abandonAudioFocus()
                trySend(TTSState.Done)
                close()
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                abandonAudioFocus()
                trySend(TTSState.Error(context.getString(R.string.tts_error_stopped)))
                close()
            }
            override fun onError(utteranceId: String?) {
                abandonAudioFocus()
                trySend(TTSState.Error(context.getString(R.string.tts_error_generic)))
                close()
            }
        }

        if (isInitialized) {
            setupVoice(text)
            requestAudioFocus()
            trySend(TTSState.Preparing)
            tts?.setOnUtteranceProgressListener(listener)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } else {
            trySend(TTSState.Error(context.getString(R.string.tts_error_not_initialized)))
            close()
        }
        
        awaitClose { stop() }
    }
    
    private fun splitText(text: String, maxLength: Int): List<String> {
        if (text.length <= maxLength) return listOf(text)
        
        val chunks = mutableListOf<String>()
        var remaining = text
        
        while (remaining.isNotEmpty()) {
            if (remaining.length <= maxLength) {
                chunks.add(remaining)
                break
            }
            
            val searchRange = remaining.substring(0, maxLength)
            val splitIndex = findBestSplitPoint(searchRange)
            
            if (splitIndex > 0) {
                chunks.add(remaining.substring(0, splitIndex).trim())
                remaining = remaining.substring(splitIndex).trim()
            } else {
                chunks.add(remaining.substring(0, maxLength).trim())
                remaining = remaining.substring(maxLength).trim()
            }
        }
        
        return chunks.filter { it.isNotBlank() }
    }
    
    private fun findBestSplitPoint(text: String): Int {
        val paragraphBreak = text.lastIndexOf("\n\n")
        if (paragraphBreak > text.length / 2) return paragraphBreak + 2
        
        var bestPos = -1
        for (ender in SENTENCE_ENDERS) {
            val pos = text.lastIndexOf(ender)
            if (pos > bestPos) bestPos = pos + ender.length
        }
        if (bestPos > text.length / 3) return bestPos
        
        val lineBreak = text.lastIndexOf("\n")
        if (lineBreak > text.length / 3) return lineBreak + 1
        
        for (ender in COMMA_ENDERS) {
            val pos = text.lastIndexOf(ender)
            if (pos > bestPos) bestPos = pos + ender.length
        }
        if (bestPos > text.length / 3) return bestPos
        
        val space = text.lastIndexOf(" ")
        if (space > text.length / 3) return space + 1
        
        return -1
    }
}
