package com.goeum.bonusglass.partb.session;

import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** One JSON line per event, one file per session, for the study. Writes run on their own thread. */
public final class SessionLog {
    private final File file;
    private final long startNs = System.nanoTime();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "session-log"));
    private Writer out;

    public SessionLog(File file) {
        this.file = file;
    }

    public File file() {
        return file;
    }

    /** @param fields name, value, name, value, ... */
    public void event(String type, Object... fields) {
        String line = line(System.currentTimeMillis(), (System.nanoTime() - startNs) / 1_000_000,
                type, fields);
        run(() -> {
            try {
                if (out == null) {
                    out = new BufferedWriter(new OutputStreamWriter(
                            new FileOutputStream(file, true), StandardCharsets.UTF_8));
                }

                out.write(line);
                out.write('\n');
                out.flush();
            } catch (IOException e) {
                Log.w("SessionLog", "write failed", e);
            }
        });
    }

    /** Closes the file; a later event opens it again. */
    public void close() {
        run(() -> {
            try {
                if (out != null) out.close();
            } catch (IOException ignored) {
            }

            out = null;
        });
    }

    public void shutdown() {
        close();
        writer.shutdown();
    }

    private void run(Runnable task) {
        try {
            writer.execute(task);
        } catch (RejectedExecutionException ignored) {   // after shutdown
        }
    }

    static String line(long tMs, long elapsedMs, String type, Object... f) {
        StringBuilder b = new StringBuilder("{\"t_ms\":").append(tMs)
                .append(",\"elapsed_ms\":").append(elapsedMs).append(",\"type\":");
        quote(b, type);

        for (int i = 0; i + 1 < f.length; i += 2) {
            b.append(',');
            quote(b, String.valueOf(f[i]));
            b.append(':');
            value(b, f[i + 1]);
        }

        return b.append('}').toString();
    }

    private static void value(StringBuilder b, Object v) {
        if (v == null || v instanceof Double && !Double.isFinite((Double) v)) {
            b.append("null");
        } else if (v instanceof Number || v instanceof Boolean) {
            b.append(v);
        } else if (v instanceof Map) {
            b.append('{');
            String sep = "";

            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                b.append(sep);
                quote(b, String.valueOf(e.getKey()));
                b.append(':');
                value(b, e.getValue());
                sep = ",";
            }

            b.append('}');
        } else if (v instanceof Iterable) {
            b.append('[');
            String sep = "";

            for (Object o : (Iterable<?>) v) {
                b.append(sep);
                value(b, o);
                sep = ",";
            }

            b.append(']');
        } else {
            quote(b, v.toString());
        }
    }

    private static void quote(StringBuilder b, String s) {
        b.append('"');

        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);

            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }

        b.append('"');
    }
}
