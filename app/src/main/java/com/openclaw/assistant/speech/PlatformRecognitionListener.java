package com.openclaw.assistant.speech;

import android.os.Bundle;
import android.speech.RecognitionListener;

/**
 * Java bridge for {@link RecognitionListener}.
 *
 * It forwards every platform callback, including onLanguageDetection, which
 * Android 14+ calls when language detection is enabled.
 */
class PlatformRecognitionListener implements RecognitionListener {

    private final RecognitionEvents events;

    PlatformRecognitionListener(RecognitionEvents events) {
        this.events = events;
    }

    @Override
    public void onReadyForSpeech(Bundle params) {
        events.onReadyForSpeech(params);
    }

    @Override
    public void onBeginningOfSpeech() {
        events.onBeginningOfSpeech();
    }

    @Override
    public void onRmsChanged(float rmsdB) {
        events.onRmsChanged(rmsdB);
    }

    @Override
    public void onBufferReceived(byte[] buffer) {
        events.onBufferReceived(buffer);
    }

    @Override
    public void onEndOfSpeech() {
        events.onEndOfSpeech();
    }

    @Override
    public void onError(int error) {
        events.onError(error);
    }

    @Override
    public void onResults(Bundle results) {
        events.onResults(results);
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        events.onPartialResults(partialResults);
    }

    @Override
    public void onLanguageDetection(Bundle results) {
        events.onLanguageDetection(results);
    }

    @Override
    public void onEvent(int eventType, Bundle params) {
        events.onEvent(eventType, params);
    }
}
