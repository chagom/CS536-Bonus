package com.goeum.bonusglass.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** State-entry narration shared by setup and live assembly screens. */
public final class VoiceNarrator implements TextToSpeech.OnInitListener {
    private static final String PREFS = "agent_voice";
    private static final String MUTED = "muted";
    private static final String VOICE = "voice";
    private final SharedPreferences preferences;
    private final TextToSpeech tts;
    private boolean ready;
    private String lastKey = "";
    private String lastText = "";
    private String pendingKey;
    private String pendingText;
    private final SpeechTurns turns = new SpeechTurns();
    // The laptop server's cloud voice (Azure, then ElevenLabs), which can ask with a rising
    // tone; the phone's own voice speaks whenever it is unset or fails.
    private volatile String remoteUrl;
    private volatile String remoteCode = "";
    private final File cacheDir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService fetcher = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "voice-fetch"));
    private MediaPlayer player;          // main thread only
    private volatile String remoteId;   // the line the cloud voice is fetching or playing
    private volatile LineListener lineListener;

    /** Hears about lines that were spoken to the end (not stopped or failed). */
    public interface LineListener {
        /** Any thread. @param key the key the line was spoken with */
        void onLineFinished(String key);
    }

    public void setLineListener(LineListener listener) { lineListener = listener; }

    private void spokenToTheEnd(String id) {
        LineListener listener = lineListener;
        if (listener != null && id.startsWith("bonusglass-")) {
            listener.onLineFinished(id.substring("bonusglass-".length()));
        }
    }

    public VoiceNarrator(Context context) {
        Context app = context.getApplicationContext();
        preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        tts = new TextToSpeech(app, this);
        cacheDir = app.getCacheDir();
    }

    /** The assistant server, which also turns lines into the cloud voice; null for the phone's own. */
    public void setRemote(String serverUrl, String accessCode) {
        remoteUrl = serverUrl == null || serverUrl.isEmpty() ? null
                : serverUrl.endsWith("/") ? serverUrl.substring(0, serverUrl.length() - 1) : serverUrl;
        remoteCode = accessCode == null ? "" : accessCode;
    }

    @Override public void onInit(int status) {
        ready = status == TextToSpeech.SUCCESS;
        if (!ready) {
            Log.e("VoiceNarrator", "TextToSpeech initialization failed: " + status);
            return;
        }
        tts.setLanguage(Locale.US);
        tts.setSpeechRate(.92f);
        chooseVoice();
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { Log.i("VoiceNarrator", "started " + id); }
            @Override public void onDone(String id) {
                Log.i("VoiceNarrator", "finished " + id);
                ended(id);
                spokenToTheEnd(id);
            }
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

    /**
     * The engine's default US voice sounds flat, and questions come out as statements. Uses the
     * voice saved by {@link #setPreferredVoice}, else the best installed US English voice that
     * needs no network (a network voice would fall silent on a hotspot without internet).
     */
    private void chooseVoice() {
        android.speech.tts.Voice best = null;
        String wanted = preferences.getString(VOICE, "");
        java.util.Set<android.speech.tts.Voice> voices;
        try {
            voices = tts.getVoices();
        } catch (RuntimeException error) {
            return;
        }
        if (voices == null) return;
        for (android.speech.tts.Voice v : voices) {
            if (!Locale.US.equals(v.getLocale())) continue;
            boolean installed = v.getFeatures() == null
                    || !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
            Log.i("VoiceNarrator", "voice " + v.getName() + " quality " + v.getQuality()
                    + (v.isNetworkConnectionRequired() ? " network" : " local")
                    + (installed ? "" : " not installed"));
            if (v.getName().equals(wanted)) {
                best = v;
                break;
            }
            if (!installed || v.isNetworkConnectionRequired()) continue;
            if (best == null || v.getQuality() > best.getQuality()) best = v;
        }
        if (best != null) {
            tts.setVoice(best);
            Log.i("VoiceNarrator", "using voice " + best.getName());
        }
    }

    /** Remembers a voice by name (see the "voice ..." log lines); takes effect on the next start. */
    public static void setPreferredVoice(Context context, String name) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(VOICE, name).apply();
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
        stopRemote();
        if (ready) tts.stop();
    }

    /** @param asked true when the learner did ask something, so a waiting remark is stale */
    public void stopListening(boolean asked) {
        playIfAllowed(turns.stopListening(asked));
    }

    /** A question was sent: what is playing now no longer matters. */
    public void interrupt() {
        turns.interrupt();
        stopRemote();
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
        String server = remoteUrl;
        if (server == null) {
            tts.speak(line.text, TextToSpeech.QUEUE_FLUSH, null, line.id);
            return;
        }
        remoteId = line.id;
        long started = SystemClock.elapsedRealtime();
        fetcher.execute(() -> {
            byte[] mp3 = fetchVoice(server, line.text);
            main.post(() -> {
                if (!line.id.equals(remoteId)) return;   // stopped or replaced meanwhile
                if (mp3 == null || !playMp3(line.id, mp3)) {
                    Log.i("VoiceNarrator", "cloud voice unavailable; phone voice for " + line.id);
                    remoteId = null;
                    tts.speak(line.text, TextToSpeech.QUEUE_FLUSH, null, line.id);
                } else {
                    Log.i("VoiceNarrator", "cloud voice for " + line.id + " after "
                            + (SystemClock.elapsedRealtime() - started) + " ms");
                }
            });
        });
    }

    private byte[] fetchVoice(String server, String text) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(server + "/v1/speech").openConnection();
            c.setConnectTimeout(1500);
            c.setReadTimeout(5000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-Access-Code", remoteCode);
            byte[] body = new org.json.JSONObject().put("text", text).toString()
                    .getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            if (c.getResponseCode() != 200) return null;
            Log.i("VoiceNarrator", "voice from " + c.getHeaderField("X-Voice-Provider"));
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) > 0) bytes.write(buffer, 0, read);
                return bytes.toByteArray();
            }
        } catch (Exception error) {
            Log.w("VoiceNarrator", "cloud voice failed: " + error);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Main thread. @return false when the clip could not start */
    private boolean playMp3(String id, byte[] mp3) {
        releasePlayer();
        try {
            File file = new File(cacheDir, "voice.mp3");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(mp3);
            }
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            mp.setDataSource(file.getPath());
            mp.setOnCompletionListener(done -> {
                Log.i("VoiceNarrator", "finished " + id);
                releasePlayer();
                if (id.equals(remoteId)) remoteId = null;
                ended(id);
                spokenToTheEnd(id);
            });
            mp.setOnErrorListener((failed, what, extra) -> {
                releasePlayer();
                if (id.equals(remoteId)) remoteId = null;
                ended(id);
                return true;
            });
            mp.prepare();
            player = mp;
            Log.i("VoiceNarrator", "started " + id);
            mp.start();
            return true;
        } catch (Exception error) {
            Log.w("VoiceNarrator", "could not play the cloud voice: " + error);
            releasePlayer();
            return false;
        }
    }

    private void releasePlayer() {
        MediaPlayer mp = player;
        player = null;
        if (mp != null) {
            try {
                mp.stop();
            } catch (IllegalStateException ignored) {
            }
            mp.release();
        }
    }

    /** Stops the cloud voice the way tts.stop() stops the phone's, ending its line. */
    private void stopRemote() {
        String id = remoteId;
        remoteId = null;
        main.post(this::releasePlayer);
        if (id != null) {
            Log.i("VoiceNarrator", "stopped " + id);
            ended(id);
        }
    }

    public void repeat() { speak("repeat-" + System.nanoTime(), lastText, true); }

    public boolean toggleMuted() {
        boolean muted = !isMuted();
        preferences.edit().putBoolean(MUTED, muted).apply();
        if (muted) {
            stopRemote();
            tts.stop();
        }
        return muted;
    }

    public boolean isMuted() { return preferences.getBoolean(MUTED, false); }

    public void shutdown() {
        stopRemote();
        fetcher.shutdownNow();
        tts.stop();
        tts.shutdown();
    }
}
