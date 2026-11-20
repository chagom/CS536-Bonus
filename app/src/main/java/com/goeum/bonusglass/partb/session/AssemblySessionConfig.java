package com.goeum.bonusglass.partb.session;

import android.content.Intent;

/**
 * Immutable setup choices passed to the existing assembly/streaming screen.
 */
public final class AssemblySessionConfig {
    public static final String EXTRA_CIRCUIT_ID = "assembly.circuit_id";
    public static final String EXTRA_INPUT_MODE = "assembly.input_mode";
    /**
     * Study condition, optional: "progressive" (default) holds the assistant to the help level,
     * "direct" does not and sends a question straight to the fix. Other labels act as progressive.
     */
    public static final String EXTRA_CONDITION = "assembly.condition";
    /** Study toggles, on unless set false: the assistant's boxes, and its unprompted looks. */
    public static final String EXTRA_AI_BOX = "assembly.ai_box";
    public static final String EXTRA_AI_EVENTS = "assembly.ai_events";
    public static final String MODE_X3_PRO = "x3_pro";
    public static final String MODE_DEMO = "demo";

    public final String circuitId;
    public final String inputMode;

    private AssemblySessionConfig(String circuitId, String inputMode) {
        this.circuitId = circuitId;
        this.inputMode = inputMode;
    }

    /** @param value a boolean or string extra; only false, "false", "off", "no" or "0" is off */
    public static boolean flag(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        return value == null || !String.valueOf(value).trim().toLowerCase(java.util.Locale.US)
                .matches("false|off|no|0");
    }

    public static AssemblySessionConfig from(Intent intent) {
        if (intent == null) return null;
        String circuitId = intent.getStringExtra(EXTRA_CIRCUIT_ID);
        String inputMode = intent.getStringExtra(EXTRA_INPUT_MODE);
        if (circuitId == null || inputMode == null) return null;
        if (!MODE_X3_PRO.equals(inputMode) && !MODE_DEMO.equals(inputMode)) return null;
        return new AssemblySessionConfig(circuitId, inputMode);
    }
}
