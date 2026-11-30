package com.goeum.glass_sender;

import android.media.MediaCodec;
import android.util.Log;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Deque;

import android.os.SystemClock;

public final class H264StreamServer implements Closeable {
    private static final String TAG = "H264StreamServer";
    private static final int MAX_QUEUE_SIZE = 1;
    private static final int HEADER_TIMEOUT_MS = 5000;

    public static final int PORT = 8081;

    private final ServerSocket listener;
    private final Deque<Packet> packets = new ArrayDeque<>();

    private volatile boolean running = true;

    /** The current viewer; a newer one replaces it (a lost one can look alive for minutes). */
    private Socket currentClient;
    private boolean waitingForKeyFrame = true;

    /** Frames dropped for the current viewer, sent in the upper 16 bits of each packet's flags. */
    private int dropped;

    private byte[] codecConfig;
    private long codecConfigPts;
    private int codecConfigFlags;

    private static final class Packet {
        final byte[] data;
        final long presentationTimeUs;
        final int flags;
        final long queuedAtMs = SystemClock.elapsedRealtime();

        Packet(byte[] data, long presentationTimeUs, int flags) {
            this.data = data;
            this.presentationTimeUs = presentationTimeUs;
            this.flags = flags;
        }
    }

    private final String glassName;
    private final int videoWidth;
    private final int videoHeight;
    private final int videoRotation;
    private volatile String videoCodec = "avc";

    /** "avc" or "hevc", announced to viewers. */
    public void setVideoCodec(String codec) {
        videoCodec = codec;
    }

    public H264StreamServer(String glassName, int videoWidth, int videoHeight,
                            int videoRotation) throws IOException {
        this.glassName = glassName;
        this.videoWidth = videoWidth;
        this.videoHeight = videoHeight;
        this.videoRotation = videoRotation;

        listener = new ServerSocket();
        listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress(PORT));
    }

    public void start() {
        new Thread(() -> {
            while (running) {
                try {
                    Socket socket = listener.accept();
                    socket.setTcpNoDelay(true);
                    socket.setKeepAlive(true);
                    socket.setSoTimeout(HEADER_TIMEOUT_MS);

                    new Thread(() -> serve(socket), "h264-client").start();
                } catch (IOException error) {
                    if (running) Log.e(TAG, "Accept failed", error);
                }
            }
        }, "h264-accept").start();

        Log.i(TAG, "Listening on port " + PORT);
    }

    public synchronized void publish(byte[] data, long presentationTimeUs, int flags) {
        if (!running || data == null || data.length == 0) return;

        if ((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            codecConfig = data;
            codecConfigPts = presentationTimeUs;
            codecConfigFlags = flags;
            notifyAll();
            return;
        }

        if (currentClient == null) return;

        boolean keyFrame = (flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;

        if (waitingForKeyFrame) {
            if (!keyFrame) {
                StreamStats.published(false, 0);
                return;
            }

            waitingForKeyFrame = false;
        }

        int cleared = 0;

        if (packets.size() >= MAX_QUEUE_SIZE) {
            Log.w(TAG, "Client is behind; dropping GOP and waiting for key frame");
            cleared = packets.size();
            dropped += cleared;
            packets.clear();
            waitingForKeyFrame = true;

            if (!keyFrame) {
                StreamStats.published(false, cleared);
                return;
            }

            waitingForKeyFrame = false;
        }

        StreamStats.published(true, cleared);
        packets.addLast(
                new Packet(data, presentationTimeUs, flags | Math.min(dropped, 0x7FFF) << 16));
        notifyAll();
    }

    private void serve(Socket socket) {
        try (Socket client = socket) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream(), "US-ASCII")
            );

            String request = reader.readLine();

            if (request == null) return;

            int headerSize = request.length();
            String line;

            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                headerSize += line.length();

                if (headerSize > 8192) return;
            }

            // /h265 is the same stream, named after the codec in use.
            if (!request.startsWith("GET /h264 HTTP/") && !request.startsWith("GET /h265 HTTP/")) {
                writeNotFound(client);
                return;
            }

            takeOver(client);

            DataOutputStream output = new DataOutputStream(client.getOutputStream());
            output.writeBytes("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/x-bonusglass-h264\r\n"
                    + "X-Glass-Device: " + glassName + "\r\n"
                    + "X-Video-Width: " + videoWidth + "\r\n"
                    + "X-Video-Height: " + videoHeight + "\r\n"
                    + "X-Video-Rotation: " + videoRotation + "\r\n"
                    + "X-Video-Codec: " + videoCodec + "\r\n"
                    + "Cache-Control: no-store\r\nConnection: close\r\n\r\n");
            output.flush();

            byte[] config;
            long configPts;
            int configFlags;

            synchronized (this) {
                while (running && codecConfig == null) wait(1000);

                if (!running) return;

                config = codecConfig;
                configPts = codecConfigPts;
                configFlags = codecConfigFlags;
            }

            writePacket(output, config, configPts, configFlags);

            while (running) {
                Packet packet;

                synchronized (this) {
                    while (running && currentClient == client && packets.isEmpty()) wait(1000);

                    if (!running || currentClient != client) break;

                    packet = packets.removeFirst();
                }

                long writeStart = SystemClock.elapsedRealtime();
                writePacket(output, packet.data, packet.presentationTimeUs, packet.flags);
                StreamStats.written(writeStart - packet.queuedAtMs,
                        SystemClock.elapsedRealtime() - writeStart);
            }
        } catch (Exception error) {
            if (running) {
                Log.i(TAG, "Viewer disconnected: " + error.getClass().getSimpleName());
            }
        } finally {
            synchronized (this) {
                if (currentClient == socket) {
                    currentClient = null;
                    waitingForKeyFrame = true;
                    packets.clear();
                }

                notifyAll();
            }
        }
    }

    private void takeOver(Socket client) {
        Socket previous;

        synchronized (this) {
            previous = currentClient;
            currentClient = client;
            packets.clear();
            dropped = 0;
            waitingForKeyFrame = true;
            notifyAll();
        }

        if (previous == null) return;

        Log.i(TAG, "A new viewer replaced the previous one");

        try {
            previous.close();   // also frees its thread if it is stuck writing to a lost link
        } catch (IOException ignored) {
        }
    }

    private static void writePacket(DataOutputStream output, byte[] data,
                                    long presentationTimeUs, int flags) throws IOException {
        output.writeInt(data.length);
        output.writeLong(presentationTimeUs);
        output.writeInt(flags);
        output.write(data);
        output.flush();
    }

    private static void writeNotFound(Socket socket) throws IOException {
        byte[] body = "Use /h264".getBytes("UTF-8");
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());

        output.writeBytes("HTTP/1.1 404 Not Found\r\nContent-Type: text/plain\r\n"
                + "Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n");
        output.write(body);
        output.flush();
    }

    @Override
    public synchronized void close() {
        if (!running) return;

        running = false;
        packets.clear();
        notifyAll();

        try {
            listener.close();
        } catch (IOException ignored) {
        }

        Log.i(TAG, "Stopped");
    }
}