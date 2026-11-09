package com.goeum.bonusglass.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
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
    private final SpeechTurns turns = new SpeechTurns();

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
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { Log.i("VoiceNarrator", "started " + id); }
            @Override public void onDone(String id) { Log.i("VoiceNarrator", "finished " + id); ended(id); }
            @Override public void onError(String id) { ended(id); }
            @Override public void onStop(String id, boolean interrupted) {
                Log.i("VoiceNarrator", "stopped " + id + (interrupted ? " mid-speech" : ""));
                ended(id);
            }
        });
        Log.i("VoiceNarrator", "English TextToSpeech ready");
        if (pendingText != null) {
            String key = pendingKey, text = pendingText;
            pendingKey = null;
            pendingText = null;
            speak(key, text, true);
        }
    }

    public void speak(String key, String text) { speak(key, text, false); }

    public void speak(String key, String text, boolean force) { speak(key, text, force, false); }

    /** An answer to the learner's question: automatic remarks wait until it has been heard. */
    public void speakAnswer(String key, String text) { speak(key, text, true, true); }

    private void speak(String key, String text, boolean force, boolean answer) {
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
        SpeechTurns.Line line = new SpeechTurns.Line("bonusglass-" + lastKey, lastText, answer);
        if (turns.offer(line, SystemClock.elapsedRealtime())) play(line);
    }

    /** The mic is opening: stop talking and hold everything until it closes. */
    public void startListening() {
        turns.startListening(SystemClock.elapsedRealtime());
        if (ready) tts.stop();
    }

    /** @param asked true when the learner did ask something, so a waiting remark is stale */
    public void stopListening(boolean asked) {
        playIfAllowed(turns.stopListening(asked));
    }

    /** A question was sent: what is playing now no longer matters. */
    public void interrupt() {
        turns.interrupt();
        if (ready) tts.stop();
    }

    private void ended(String id) {
        playIfAllowed(turns.finished(id, SystemClock.elapsedRealtime()));
    }

    private void playIfAllowed(SpeechTurns.Line line) {
        if (line == null || isMuted() || !ready) return;
        if (turns.offer(line, SystemClock.elapsedRealtime())) play(line);
    }

    private void play(SpeechTurns.Line line) {
        Log.i("VoiceNarrator", "play " + line.id + ": " + line.text);
        tts.speak(line.text, TextToSpeech.QUEUE_FLUSH, null, line.id);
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
