package com.goeum.glass_sender;

import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;

final class GuidanceCommand {
    final long frameId;
    final int level;
    final String message;
    final float[] target;

    GuidanceCommand(long frameId, int level, String message, float[] target) {
        this.frameId = frameId;
        this.level = Math.max(0, Math.min(4, level));
        this.message = message;
        this.target = target;
    }

    static GuidanceCommand parse(String body) throws Exception {
        Map<String, String> values = new HashMap<>();

        for (String pair : body.split("&")) {
            int equals = pair.indexOf('=');

            if (equals > 0)
                values.put(pair.substring(0, equals),
                        URLDecoder.decode(pair.substring(equals + 1), "UTF-8"));
        }

        long frameId = Long.parseLong(values.getOrDefault("frameId", "-1"));
        int level = Integer.parseInt(values.getOrDefault("level", "0"));
        String message = values.getOrDefault("message", "");
        float[] target = null;
        String raw = values.getOrDefault("target", "");

        if (!raw.isEmpty()) {
            String[] parts = raw.split(",");

            if (parts.length == 4)
                target = new float[]{Float.parseFloat(parts[0]), Float.parseFloat(parts[1]),
                        Float.parseFloat(parts[2]), Float.parseFloat(parts[3])};
        }

        return new GuidanceCommand(frameId, level, message, target);
    }
}
