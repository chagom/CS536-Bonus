package com.goeum.bonusglass.agent;

/**
 * Whether an automatic look is worth a paid model call: the reading must change, hold still,
 * and keep a minimum gap from the last call.
 */
public final class ModelCallGate {
    public static final long MIN_GAP_MS = 20_000L;
    public static final long STABLE_MS = 3_000L;
    public static final String HINT_LEVEL = "hint_level";

    private String current;
    private long currentSinceMs;

    private String sent;
    private long lastCallMs = -1;

    private String withheldScreenTrigger;
    private boolean events = true;

    /** Study condition: false keeps every automatic look from the model. */
    public synchronized void setEvents(boolean on) {
        events = on;
    }

    /** The latest board reading; call it for every tracking sample. */
    public synchronized void noteState(String state, long nowMs) {
        if (!state.equals(current)) {
            current = state;
            currentSinceMs = nowMs;
        }
    }

    public synchronized void noteQuestion(long nowMs) {
        lastCallMs = nowMs;
    }

    /** @return the trigger to send the model, or null when this look should not call it */
    public synchronized String admit(String trigger, long nowMs) {
        if (current == null || !events) return null;

        if (HINT_LEVEL.equals(trigger))
            return sendNow(trigger, nowMs);   // once per problem

        if (sent == null)
            return sendNow(trigger, nowMs);                 // the first look

        if (trigger.startsWith("screen_") || trigger.equals("led_lit"))
            withheldScreenTrigger = trigger;

        if (current.equals(sent)) {
            withheldScreenTrigger = null;
            return null;
        }

        if (nowMs - currentSinceMs < STABLE_MS) return null;

        if (lastCallMs >= 0 && nowMs - lastCallMs < MIN_GAP_MS) return null;

        // A held-back screen event keeps its name on the later periodic look.
        String outgoing = ScanTriggerPolicy.PERIODIC.equals(trigger)
                && withheldScreenTrigger != null ? withheldScreenTrigger : trigger;
        return sendNow(outgoing, nowMs);
    }

    private String sendNow(String trigger, long nowMs) {
        sent = current;
        lastCallMs = nowMs;
        withheldScreenTrigger = null;
        return trigger;
    }
}
