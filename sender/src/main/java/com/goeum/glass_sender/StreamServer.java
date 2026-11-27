package com.goeum.glass_sender;

import android.util.Log;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import android.os.Build;

public class StreamServer {
    private volatile boolean running = true;
    private final ServerSocket listener;
    private final Set<Socket> clients = Collections.synchronizedSet(new HashSet<>());
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private byte[] latest;
    private long sequence;

    static final int STREAM_PORT = 8080;

    StreamServer() throws IOException {
        listener = new ServerSocket();
        listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress(STREAM_PORT));
    }

    private String getGlassName() {
        if ("ARGF20".equalsIgnoreCase(Build.MODEL)) {return "RayNeo X3 Pro";}

        String model = Build.MODEL;

        if (model == null || model.trim().isEmpty()) {return "Unknown glasses";}

        return model.replace("\r", "").replace("\n", "").trim();
    }

    void start() {
        new Thread(() -> {
            while (running) {
                try {
                    Socket socket = listener.accept();
                    socket.setSoTimeout(5000);

                    if (clients.size() >= 4) {
                        socket.close();
                        continue;
                    }

                    clients.add(socket);

                    try {
                        pool.execute(() -> serve(socket));
                    } catch (RejectedExecutionException e) {
                        clients.remove(socket);
                        socket.close();
                    }
                } catch (IOException e) {
                    if (running)
                        Log.e("GlassSender", "Accept failed", e);
                }
            }
        }, "stream-accept").start();
    }

    synchronized void publish(byte[] jpeg) {
        latest = jpeg;
        sequence++;
        notifyAll();
    }

    void serve(Socket socket) {
        try (Socket s = socket) {
            BufferedReader reader =
                    new BufferedReader(new InputStreamReader(s.getInputStream(), "US-ASCII"));
            String request = reader.readLine();

            if (request == null)
                return;

            int headerSize = request.length();
            String line;

            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                headerSize += line.length();

                if (headerSize > 8192)
                    return;
            }

            OutputStream out = s.getOutputStream();
            boolean binary = request.startsWith("GET /frames HTTP/");
            boolean mjpeg = request.startsWith("GET /stream.mjpg HTTP/");

            if (!binary && !mjpeg) {
                String page = "<html><body style='background:#101825;color:white;font:24px "
                        + "sans-serif'><h2>Air2 live camera</h2><img src='/stream.mjpg'><p>USB "
                        + "camera preview - phone receiver test still required.</p></body></html>";
                byte[] body = page.getBytes("UTF-8");

                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: "
                        + body.length + "\r\nConnection: close\r\n\r\n")
                        .getBytes("US-ASCII"));
                out.write(body);
                out.flush();
                return;
            }

            out.write(("HTTP/1.1 200 OK\r\nContent-Type: "
                    + (binary ? "application/x-glass-frames"
                    : "multipart/x-mixed-replace; boundary=frame")
                    + "\r\nX-Glass-Device: " + getGlassName()
                    + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                    .getBytes("US-ASCII"));
            DataOutputStream data = new DataOutputStream(out);
            long seen = -1;

            while (running) {
                byte[] jpeg;

                synchronized (this) {
                    while (running && (latest == null || sequence == seen))
                        wait(1000);

                    if (!running)
                        break;

                    jpeg = latest;
                    seen = sequence;
                }

                if (binary)
                    data.writeInt(jpeg.length);
                else
                    data.writeBytes("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                            + jpeg.length + "\r\n\r\n");

                data.write(jpeg);

                if (!binary)
                    data.writeBytes("\r\n");

                data.flush();
            }
        } catch (Exception e) {
            if (running)
                Log.i("GlassSender", "Viewer disconnected: " + e.getClass().getSimpleName());
        } finally {
            clients.remove(socket);
        }
    }

    void close() {
        running = false;

        synchronized (this) {
            notifyAll();
        }

        try {
            listener.close();
        } catch (IOException ignored) {
        }

        synchronized (clients) {
            for (Socket s : clients)
                try {
                    s.close();
                } catch (IOException ignored) {
                }
        }

        pool.shutdownNow();
    }
}
