package com.openclaw.assistant.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Plays short, original feedback cues for Voice Mode.
 *
 * Design rules:
 *  - one short cue per event; there is no loop
 *  - sonification stream, so cues follow the media volume and DND routing
 *  - stop() releases the track immediately (barge-in, speech start, exit)
 *
 * The tones are generated at runtime (sine notes with an attack/release
 * envelope), so the app ships no third-party audio asset.
 */
class VoiceCuePlayer(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val executor = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger(0)

    // Owned exclusively by the playback thread; stop() interrupts it instead
    // of releasing the AudioTrack from a second thread.
    @Volatile
    private var playThread: Thread? = null

    @Volatile
    private var focusRequest: AudioFocusRequest? = null

    fun play(cue: VoiceCue) {
        val enabled = runCatching {
            com.openclaw.assistant.data.SettingsRepository.getInstance(appContext).thinkingSoundEnabled
        }.getOrDefault(false)

        val allowed = VoiceCuePolicy.shouldPlay(
            enabled = enabled,
            ringerMode = runCatching { audioManager.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL),
            musicVolume = runCatching {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            }.getOrDefault(1),
        )
        if (!allowed) return

        val requestedGeneration = generation.incrementAndGet()
        executor.execute {
            if (requestedGeneration != generation.get()) return@execute
            playBlocking(cue, requestedGeneration)
        }
    }

    private fun playBlocking(cue: VoiceCue, requestedGeneration: Int) {
        val samples = samplesFor(cue)
        val bytes = pcm16(samples)
        if (bytes.isEmpty()) return

        playThread = Thread.currentThread()
        requestFocus()
        var localTrack: AudioTrack? = null
        try {
            val minBuffer = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_OUT_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(bytes.size)

            localTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    android.media.AudioFormat.Builder()
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(maxOf(bytes.size, minBuffer))
                .build()

            if (requestedGeneration != generation.get()) return
            localTrack.write(bytes, 0, bytes.size)
            localTrack.play()

            // MODE_STATIC plays the written buffer once, then stops.
            val durationMs = (samples.size * 1000L) / SAMPLE_RATE
            Thread.sleep(durationMs + 40L)
        } catch (_: InterruptedException) {
            // Normal cancellation via stop()
        } catch (e: Exception) {
            Log.w(TAG, "Cue playback failed: ${e.message}")
        } finally {
            runCatching {
                if (localTrack?.playState == AudioTrack.PLAYSTATE_PLAYING) localTrack.pause()
                localTrack?.flush()
                localTrack?.release()
            }
            if (playThread === Thread.currentThread()) playThread = null
            Thread.interrupted() // clear any stop() interrupt before the next queued cue
            abandonFocus()
        }
    }

    /** Stops any cue that is still audible. */
    fun stop() {
        generation.incrementAndGet()
        playThread?.interrupt()
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }

    private fun requestFocus() {
        runCatching {
            run {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                focusRequest = request
                audioManager.requestAudioFocus(request)
            }
        }
    }

    private fun abandonFocus() {
        runCatching {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        }
        focusRequest = null
    }

    private fun samplesFor(cue: VoiceCue): FloatArray = when (cue) {
        VoiceCue.LISTENING -> concat(
            tone(660.0, 0.075, 0.20f),
            tone(880.0, 0.095, 0.20f),
        )
        VoiceCue.PROCESSING -> tone(392.0, 0.10, 0.16f)
        VoiceCue.RESPONSE -> tone(1046.5, 0.07, 0.14f)
    }

    /** One note with a 12 ms attack and a smooth release; no clipping. */
    private fun tone(frequencyHz: Double, seconds: Double, amplitude: Float): FloatArray {
        val count = (SAMPLE_RATE * seconds).toInt()
        val out = FloatArray(count)
        val fadeSamples = min(count / 4, (SAMPLE_RATE * 0.012).toInt()).coerceAtLeast(1)
        for (i in 0 until count) {
            val envelope = when {
                i < fadeSamples -> i.toFloat() / fadeSamples
                i > count - fadeSamples -> (count - i).toFloat() / fadeSamples
                else -> 1f
            }
            out[i] = (sin(2.0 * PI * frequencyHz * i / SAMPLE_RATE) * amplitude * envelope).toFloat()
        }
        return out
    }

    private fun concat(vararg parts: FloatArray): FloatArray {
        val total = parts.sumOf { it.size }
        val out = FloatArray(total)
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    private fun pcm16(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return out
    }

    companion object {
        private const val TAG = "VoiceCuePlayer"
        private const val SAMPLE_RATE = 44_100
    }
}
