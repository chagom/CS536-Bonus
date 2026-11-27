package com.goeum.glass_sender;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import java.io.ByteArrayOutputStream;

/** Records one spoken answer from the glasses' mic as 16 kHz mono WAV. */
public final class GlassesMic {
    static final int RATE = 16000;
    private static final int FRAME_MS = 20;
    private static final int FRAME_SAMPLES = RATE * FRAME_MS / 1000;
    private static final int PREROLL_FRAMES = 15;   // keeps the first word
    private static final String TAG = "GlassesMic";

    private final Object recording = new Object();

    /** Blocks. @return WAV, or null when nobody spoke or the mic failed */
    @SuppressLint("MissingPermission")
    public byte[] recordAnswer(long onsetMs, long endSilenceMs, long maxSpeechMs) {
        synchronized (recording) {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord mic;

            try {
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(min, FRAME_SAMPLES * 20));
            } catch (RuntimeException error) {
                Log.w(TAG, "mic unavailable", error);
                return null;
            }

            if (mic.getState() != AudioRecord.STATE_INITIALIZED) {
                mic.release();
                return null;
            }

            SpeechEndpointer endpointer = new SpeechEndpointer(onsetMs, endSilenceMs, maxSpeechMs);
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            short[] frame = new short[FRAME_SAMPLES];
            byte[] bytes = new byte[FRAME_SAMPLES * 2];

            try {
                mic.startRecording();

                while (true) {
                    if (!readFully(mic, frame)) return null;

                    double sum = 0;

                    for (int i = 0; i < frame.length; i++) {
                        sum += (double) frame[i] * frame[i];
                        bytes[2 * i] = (byte) frame[i];
                        bytes[2 * i + 1] = (byte) (frame[i] >> 8);
                    }

                    pcm.write(bytes, 0, bytes.length);
                    SpeechEndpointer.State state = endpointer.feed(Math.sqrt(sum / frame.length),
                            FRAME_MS);

                    if (state == SpeechEndpointer.State.NO_SPEECH) return null;

                    if (state == SpeechEndpointer.State.DONE) break;
                }
            } finally {
                try {
                    mic.stop();
                } catch (IllegalStateException ignored) {
                }

                mic.release();
            }

            byte[] all = pcm.toByteArray();
            int from =
                    Math.max(0, endpointer.firstSpeechFrame() - PREROLL_FRAMES) * FRAME_SAMPLES * 2;

            Log.i(TAG, "answer recorded: " + (all.length - from) / (RATE * 2 / 1000) + " ms");
            return wav(all, from, all.length - from);
        }
    }

    private static boolean readFully(AudioRecord mic, short[] frame) {
        int read = 0;

        while (read < frame.length) {
            int n = mic.read(frame, read, frame.length - read);

            if (n <= 0) return false;

            read += n;
        }

        return true;
    }

    static byte[] wav(byte[] pcm, int offset, int length) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + length);

        ascii(out, "RIFF");
        int32(out, 36 + length);
        ascii(out, "WAVEfmt ");
        int32(out, 16);
        int16(out, 1);   // PCM
        int16(out, 1);   // mono
        int32(out, RATE);
        int32(out, RATE * 2);
        int16(out, 2);
        int16(out, 16);

        ascii(out, "data");
        int32(out, length);
        out.write(pcm, offset, length);

        return out.toByteArray();
    }

    private static void ascii(ByteArrayOutputStream out, String s) {
        for (int i = 0; i < s.length(); i++) out.write(s.charAt(i));
    }

    /** Little-endian, as WAV wants. */
    private static void int32(ByteArrayOutputStream out, int v) {
        for (int shift = 0; shift < 32; shift += 8) out.write(v >> shift);
    }

    private static void int16(ByteArrayOutputStream out, int v) {
        out.write(v);
        out.write(v >> 8);
    }
}
