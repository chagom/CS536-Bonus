package com.goeum.bonusglass;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Part C uplink: the phone sends a recorded H.264 clip at its recorded pace to
 * tools/uplink_receiver.py over whatever network the phone is on, with the glasses' one-packet
 * queue (a packet that finds the queue full drops the waiting one and sending resumes at the next
 * key frame). The receiver acknowledges each packet, which times round trips on this clock.
 *
 *   adb shell am instrument -w -e class com.goeum.bonusglass.UplinkTrial -e host <vm> -e port 9082
 *       -e code <access code> -e seconds 120 -e clip <file in files/uplink/>
 *       com.goeum.bonusglass.test/androidx.test.runner.AndroidJUnitRunner
 * Output: files/uplink/phone.csv (seq, pts_us, bytes, queued_ms, sent_ms, ack_ms) and
 * files/uplink/phone.txt (drops, connect time).
 */
@RunWith(AndroidJUnit4.class)
public class UplinkTrial {
    private static final class Packet {
        final byte[] bytes;   // framing + data, as recorded
        final long ptsUs;
        final boolean key;
        long queuedMs;

        Packet(byte[] bytes, long ptsUs, boolean key) {
            this.bytes = bytes;
            this.ptsUs = ptsUs;
            this.key = key;
        }
    }

    private final Object lock = new Object();
    private Packet slot;
    private boolean waitingForKey, done;
    private int drops;

    @Test
    public void run() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir = new File(context.getFilesDir(), "uplink");
        List<Packet> clip = load(new File(dir, args.getString("clip")));
        long seconds = Long.parseLong(args.getString("seconds", "120"));

        long connectStart = SystemClock.elapsedRealtime();
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(args.getString("host"), Integer.parseInt(args.getString("port", "9082"))), 10_000);
        socket.setTcpNoDelay(true);
        OutputStream out = socket.getOutputStream();
        InputStream in = socket.getInputStream();
        out.write(("POST /up HTTP/1.1\r\nX-Access-Code: " + args.getString("code", "") + "\r\n\r\n").getBytes());
        out.flush();
        StringBuilder reply = new StringBuilder();
        while (!reply.toString().endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) throw new IllegalStateException("closed before ready");
            reply.append((char) b);
        }
        if (!reply.toString().startsWith("HTTP/1.1 200")) throw new IllegalStateException(reply.toString().trim());
        long connectMs = SystemClock.elapsedRealtime() - connectStart;

        List<long[]> sent = new ArrayList<>();   // seq, pts, bytes, queued, sent, ack
        Thread acks = new Thread(() -> {
            try {
                DataInputStream acksIn = new DataInputStream(in);
                while (true) {
                    long seq = acksIn.readLong();
                    long now = SystemClock.elapsedRealtime();
                    synchronized (sent) {
                        if (seq < sent.size()) sent.get((int) seq)[5] = now;
                    }
                }
            } catch (Exception ignored) {
                // closed at the end
            }
        });
        acks.start();

        long started = SystemClock.elapsedRealtime(), end = started + seconds * 1000;
        Thread producer = new Thread(() -> {
            long loopStart = SystemClock.elapsedRealtime();
            int i = 0;
            long first = clip.get(0).ptsUs, loopOffset = 0;
            while (SystemClock.elapsedRealtime() < end) {
                Packet p = clip.get(i);
                long due = loopStart + (p.ptsUs - first) / 1000 + loopOffset;
                long wait = due - SystemClock.elapsedRealtime();
                if (wait > 0) SystemClock.sleep(wait);
                offer(new Packet(p.bytes, p.ptsUs + loopOffset * 1000, p.key));
                if (++i == clip.size()) {
                    i = 0;
                    loopOffset += (clip.get(clip.size() - 1).ptsUs - first) / 1000 + 33;
                }
            }
            synchronized (lock) {
                done = true;
                lock.notifyAll();
            }
        });
        producer.start();

        long seq = 0;
        while (true) {
            Packet p;
            synchronized (lock) {
                while (slot == null && !done) lock.wait(500);
                if (slot == null) break;
                p = slot;
                slot = null;
            }
            long sentMs = SystemClock.elapsedRealtime();
            synchronized (sent) {
                sent.add(new long[]{seq++, p.ptsUs, p.bytes.length, p.queuedMs, sentMs, 0});
            }
            out.write(p.bytes);
            out.flush();
        }
        SystemClock.sleep(2000);   // last acknowledgements
        socket.close();

        try (FileWriter w = new FileWriter(new File(dir, "phone.csv"))) {
            w.write("seq,pts_us,bytes,queued_ms,sent_ms,ack_ms\n");
            synchronized (sent) {
                for (long[] r : sent) {
                    w.write(String.format(Locale.US, "%d,%d,%d,%d,%d,%d\n", r[0], r[1], r[2],
                            r[3] - started, r[4] - started, r[5] == 0 ? -1 : r[5] - started));
                }
            }
        }
        try (FileWriter w = new FileWriter(new File(dir, "phone.txt"))) {
            w.write(String.format(Locale.US, "connect_ms=%d\nsender_drops=%d\npackets=%d\n", connectMs, drops, seq));
        }
    }

    /** The glasses' one-packet queue. */
    private void offer(Packet p) {
        synchronized (lock) {
            p.queuedMs = SystemClock.elapsedRealtime();
            if (slot != null) {
                drops++;
                slot = null;
                waitingForKey = true;
            }
            if (waitingForKey) {
                if (!p.key) {
                    drops++;
                    return;
                }
                waitingForKey = false;
            }
            slot = p;
            lock.notifyAll();
        }
    }

    private static List<Packet> load(File file) throws Exception {
        byte[] data = Files.readAllBytes(file.toPath());
        int offset = 0;
        while (offset + 3 < data.length && !(data[offset] == '\r' && data[offset + 1] == '\n'
                && data[offset + 2] == '\r' && data[offset + 3] == '\n')) offset++;
        offset += 4;
        List<Packet> packets = new ArrayList<>();
        while (offset + 16 <= data.length) {
            ByteBuffer head = ByteBuffer.wrap(data, offset, 16);
            int length = head.getInt();
            long pts = head.getLong();
            int flags = head.getInt();
            if (length <= 0 || offset + 16 + length > data.length) break;
            byte[] bytes = new byte[16 + length];
            System.arraycopy(data, offset, bytes, 0, bytes.length);
            // Drop the recorded upper-16-bit drop count; codec config packets are not streamed.
            ByteBuffer.wrap(bytes, 12, 4).putInt(flags & 0xFFFF);
            if ((flags & 2) == 0) packets.add(new Packet(bytes, pts, (flags & 1) != 0));
            offset += 16 + length;
        }
        return packets;
    }
}
