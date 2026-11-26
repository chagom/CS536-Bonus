package com.goeum.bonusglass;

import android.content.Context;
import android.net.http.HttpEngine;
import android.net.http.HttpException;
import android.net.http.UrlRequest;
import android.net.http.UrlResponseInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Part D transport comparison: receives the VM's replay stream for a fixed time and logs every
 * packet's arrival, with the same parser and clock for both transports:
 *   -e protocol h3   https://<host>:4433/h264 over HTTP/3 (QUIC) with the platform HttpEngine
 *   -e protocol h1   http://<host>:9081/h264 over HTTP/1.1 (TCP), the app's usual transport
 * No decoding or CV, so only the network and the transport differ.
 *
 *   adb shell am instrument -w -e class com.goeum.bonusglass.DownlinkTrial -e protocol h3 -e host <vm>
 *       -e code <access code> -e seconds 120 com.goeum.bonusglass.test/androidx.test.runner.AndroidJUnitRunner
 * Output: files/downlink/phone.csv (seq, arrival_ms, pts_us, bytes, flags) and phone.txt
 * (protocol actually negotiated, connect and first-packet times).
 */
@RunWith(AndroidJUnit4.class)
public class DownlinkTrial {
    private final List<long[]> rows = new ArrayList<>();
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private long started, firstPacketMs = -1;

    @Test
    public void run() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String protocol = args.getString("protocol", "h3"), host = args.getString("host");
        String code = args.getString("code", "");
        long seconds = Long.parseLong(args.getString("seconds", "120"));
        File dir = new File(context.getFilesDir(), "downlink");
        dir.mkdirs();
        started = SystemClock.elapsedRealtime();
        String negotiated;
        if (protocol.startsWith("probe")) {
            negotiated = probe(context, host, protocol);
        } else if (protocol.equals("h3")) {
            Assume.assumeTrue("HttpEngine needs Android 14", Build.VERSION.SDK_INT >= 34);
            negotiated = viaHttpEngine(context, host, code, seconds);
        } else {
            negotiated = viaTcp(host, code, seconds);
        }
        try (FileWriter w = new FileWriter(new File(dir, "phone.csv"))) {
            w.write("seq,arrival_ms,pts_us,bytes,flags\n");
            for (long[] r : rows) w.write(String.format(Locale.US, "%d,%d,%d,%d,%d\n", r[0], r[1], r[2], r[3], r[4]));
        }
        try (FileWriter w = new FileWriter(new File(dir, "phone.txt"))) {
            w.write("protocol=" + protocol + "\nnegotiated=" + negotiated + "\nfirst_packet_ms=" + firstPacketMs
                    + "\npackets=" + rows.size() + "\n");
        }
    }

    private String viaTcp(String host, String code, long seconds) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":9081/h264").openConnection();
        c.setRequestProperty("X-Access-Code", code);
        c.setReadTimeout(5000);
        long end = started + seconds * 1000;
        try (InputStream in = c.getInputStream()) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while (SystemClock.elapsedRealtime() < end && (n = in.read(buffer)) > 0) received(buffer, n);
        } finally {
            c.disconnect();
        }
        return "http/1.1";
    }

    private String viaHttpEngine(Context context, String host, String code, long seconds) throws Exception {
        HttpEngine engine = new HttpEngine.Builder(context)
                .setEnableQuic(true)
                .addQuicHint(host, 4433, 4433)   // go straight to QUIC, no TCP first
                .build();
        CountDownLatch done = new CountDownLatch(1);
        String[] negotiated = {"?"};
        UrlRequest.Callback callback = new UrlRequest.Callback() {
            @Override public void onRedirectReceived(UrlRequest request, UrlResponseInfo info, String location) {
                request.cancel();
            }
            @Override public void onResponseStarted(UrlRequest request, UrlResponseInfo info) {
                negotiated[0] = info.getNegotiatedProtocol() + " " + info.getHttpStatusCode();
                request.read(ByteBuffer.allocateDirect(64 * 1024));
            }
            @Override public void onReadCompleted(UrlRequest request, UrlResponseInfo info, ByteBuffer buffer) {
                buffer.flip();
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                received(bytes, bytes.length);
                buffer.clear();
                request.read(buffer);
            }
            @Override public void onSucceeded(UrlRequest request, UrlResponseInfo info) {
                done.countDown();
            }
            @Override public void onFailed(UrlRequest request, UrlResponseInfo info, HttpException error) {
                negotiated[0] = "failed: " + error.getMessage();
                done.countDown();
            }
            @Override public void onCanceled(UrlRequest request, UrlResponseInfo info) {
                done.countDown();
            }
        };
        UrlRequest request = engine.newUrlRequestBuilder("https://" + host + ":4433/h264",
                        Executors.newSingleThreadExecutor(), callback)
                .addHeader("X-Access-Code", code)
                .build();
        request.start();
        if (!done.await(seconds, TimeUnit.SECONDS)) request.cancel();
        done.await(5, TimeUnit.SECONDS);
        engine.shutdown();
        return negotiated[0];
    }

    /**
     * Certificate trust check against a TLS (TCP) server on port 4433: "probe-https" uses the
     * platform's HttpsURLConnection, "probe-engine" HttpEngine with QUIC off.
     */
    private String probe(Context context, String host, String how) throws Exception {
        String url = "https://" + host + ":4433/";
        if (how.equals("probe-https")) {
            try {
                javax.net.ssl.HttpsURLConnection c = (javax.net.ssl.HttpsURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                return "https status " + c.getResponseCode();
            } catch (Exception error) {
                return "https failed: " + error;
            }
        }
        HttpEngine engine = new HttpEngine.Builder(context).setEnableQuic(false).build();
        CountDownLatch done = new CountDownLatch(1);
        String[] result = {"?"};
        engine.newUrlRequestBuilder(url, Executors.newSingleThreadExecutor(), new UrlRequest.Callback() {
            @Override public void onRedirectReceived(UrlRequest r, UrlResponseInfo i, String l) { r.cancel(); }
            @Override public void onResponseStarted(UrlRequest r, UrlResponseInfo i) {
                result[0] = "engine status " + i.getHttpStatusCode() + " " + i.getNegotiatedProtocol();
                r.cancel();
            }
            @Override public void onReadCompleted(UrlRequest r, UrlResponseInfo i, ByteBuffer b) { }
            @Override public void onSucceeded(UrlRequest r, UrlResponseInfo i) { done.countDown(); }
            @Override public void onFailed(UrlRequest r, UrlResponseInfo i, HttpException e) {
                result[0] = "engine failed: " + e.getMessage();
                done.countDown();
            }
            @Override public void onCanceled(UrlRequest r, UrlResponseInfo i) { done.countDown(); }
        }).build().start();
        done.await(15, TimeUnit.SECONDS);
        engine.shutdown();
        return result[0];
    }

    /** Splits the body into the glasses' packets (length, pts, flags, data) as bytes arrive. */
    private synchronized void received(byte[] data, int length) {
        long now = SystemClock.elapsedRealtime() - started;
        pending.write(data, 0, length);
        byte[] all = pending.toByteArray();
        int offset = 0;
        while (offset + 16 <= all.length) {
            ByteBuffer head = ByteBuffer.wrap(all, offset, 16);
            int size = head.getInt();
            long pts = head.getLong();
            int flags = head.getInt();
            if (offset + 16 + size > all.length) break;
            if ((flags & 2) == 0) {
                if (firstPacketMs < 0) firstPacketMs = now;
                rows.add(new long[]{rows.size(), now, pts, 16 + size, flags});
            }
            offset += 16 + size;
        }
        pending.reset();
        pending.write(all, offset, all.length - offset);
    }
}
