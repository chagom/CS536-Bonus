package com.goeum.glass_sender;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import java.io.ByteArrayOutputStream;

/**
 * Records one spoken answer from the glasses' own mic, which is close to the wearer's mouth and
 * so hears them over a noisy room. The phone sends the WAV to the laptop for speech-to-text.
 */
public final class GlassesMic {
    static final int RATE = 16000;
    private static final int FRAME_MS = 20;
    private static final int FRAME_SAMPLES = RATE * FRAME_MS / 1000;
    /** Audio kept from just before speech was detected, so the first word is not clipped. */
    private static final int PREROLL_FRAMES = 15;
    private static final String TAG = "GlassesMic";
    private final Object recording = new Object();

    /**
     * Blocks while recording. One recording at a time; a second caller waits.
     * @return 16 kHz mono WAV of the answer, or null when nobody spoke or the mic failed
     */
    @SuppressLint("MissingPermission")   // the activity asks for RECORD_AUDIO at start
    public byte[] recordAnswer(long onsetMs, long endSilenceMs, long maxSpeechMs) {
        synchronized (recording) {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord mic;
            try {
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(min, FRAME_SAMPLES * 2 * 10));
            } catch (RuntimeException error) {
                Log.w(TAG, "mic unavailable", error);
                return null;
            }
            if (mic.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.w(TAG, "mic did not initialize (permission?)");
                mic.release();
                return null;
            }
            SpeechEndpointer endpointer = new SpeechEndpointer(onsetMs, endSilenceMs, maxSpeechMs);
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            short[] frame = new short[FRAME_SAMPLES];
            byte[] bytes = new byte[FRAME_SAMPLES * 2];
            int frames = 0;
            try {
                mic.startRecording();
                while (true) {
                    int read = 0;
                    while (read < frame.length) {
                        int n = mic.read(frame, read, frame.length - read);
                        if (n <= 0) return null;
                        read += n;
                    }
                    double sum = 0;
                    for (int i = 0; i < frame.length; i++) {
                        sum += (double) frame[i] * frame[i];
                        bytes[2 * i] = (byte) frame[i];
                        bytes[2 * i + 1] = (byte) (frame[i] >> 8);
                    }
                    pcm.write(bytes, 0, bytes.length);
                    frames++;
                    SpeechEndpointer.State state = endpointer.feed(Math.sqrt(sum / frame.length), FRAME_MS);
                    if (state == SpeechEndpointer.State.NO_SPEECH) {
                        Log.i(TAG, "no speech");
                        return null;
                    }
                    if (state == SpeechEndpointer.State.DONE) break;
                }
            } finally {
                try {
                    mic.stop();
                } catch (IllegalStateException ignored) {
                }
                mic.release();
            }
            int start = Math.max(0, endpointer.firstSpeechFrame() - PREROLL_FRAMES);
            byte[] all = pcm.toByteArray();
            int from = start * FRAME_SAMPLES * 2;
            Log.i(TAG, "answer recorded: " + (frames - start) * FRAME_MS + " ms");
            return wav(all, from, all.length - from);
        }
    }

    static byte[] wav(byte[] pcm, int offset, int length) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + length);
        writeAscii(out, "RIFF");
        writeInt(out, 36 + length);
        writeAscii(out, "WAVEfmt ");
        writeInt(out, 16);
        writeShort(out, 1);          // PCM
        writeShort(out, 1);          // mono
        writeInt(out, RATE);
        writeInt(out, RATE * 2);
        writeShort(out, 2);
        writeShort(out, 16);
        writeAscii(out, "data");
        writeInt(out, length);
        out.write(pcm, offset, length);
        return out.toByteArray();
    }

    private static void writeAscii(ByteArrayOutputStream out, String s) {
        for (int i = 0; i < s.length(); i++) out.write(s.charAt(i));
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write(v);
        out.write(v >> 8);
        out.write(v >> 16);
        out.write(v >> 24);
    }

    private static void writeShort(ByteArrayOutputStream out, int v) {
        out.write(v);
        out.write(v >> 8);
    }
}
