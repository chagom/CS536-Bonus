package com.goeum.bonusglass.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.util.Locale;

/** State-entry narration shared by setup and live assembly screens. */
public final class VoiceNarrator implements TextToSpeech.OnInitListener {
    private static final String PREFS = "agent_voice";
    private static final String MUTED = "muted";
    private final SharedPreferences preferences;
    private final TextToSpeech tts;
    private boolean ready;
    private String lastKey = "";
    private String lastText = "";
    private String pendingKey;
    private String pendingText;

    public VoiceNarrator(Context context) {
        Context app = context.getApplicationContext();
        preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        tts = new TextToSpeech(app, this);
    }

    @Override public void onInit(int status) {
        ready = status == TextToSpeech.SUCCESS;
        if (!ready) {
            Log.e("VoiceNarrator", "TextToSpeech initialization failed: " + status);
            return;
        }
        tts.setLanguage(Locale.US);
        tts.setSpeechRate(.92f);
        Log.i("VoiceNarrator", "English TextToSpeech ready");
        if (pendingText != null) {
            String key = pendingKey, text = pendingText;
            pendingKey = null;
            pendingText = null;
            speak(key, text, true);
        }
    }

    public void speak(String key, String text) { speak(key, text, false); }

    public void speak(String key, String text, boolean force) {
        if (text == null || text.trim().isEmpty()) return;
        lastText = text.trim();
        if (!force && key != null && key.equals(lastKey)) return;
        lastKey = key == null ? "" : key;
        if (isMuted()) return;
        if (!ready) {
            pendingKey = lastKey;
            pendingText = lastText;
            return;
        }
        tts.speak(lastText, TextToSpeech.QUEUE_FLUSH, null, "bonusglass-" + lastKey);
    }

    public void repeat() { speak("repeat-" + System.nanoTime(), lastText, true); }

    public boolean toggleMuted() {
        boolean muted = !isMuted();
        preferences.edit().putBoolean(MUTED, muted).apply();
        if (muted) tts.stop();
        return muted;
    }

    public boolean isMuted() { return preferences.getBoolean(MUTED, false); }

    public void shutdown() {
        tts.stop();
        tts.shutdown();
    }
}
