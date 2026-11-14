package com.goeum.bonusglass.partb.session;

import android.content.Intent;

/**
 * Immutable setup choices passed to the existing assembly/streaming screen.
 */
public final class AssemblySessionConfig {
    public static final String EXTRA_CIRCUIT_ID = "assembly.circuit_id";
    public static final String EXTRA_INPUT_MODE = "assembly.input_mode";
    public static final String MODE_X3_PRO = "x3_pro";
    public static final String MODE_DEMO = "demo";

    public final String circuitId;
    public final String inputMode;

    private AssemblySessionConfig(String circuitId, String inputMode) {
        this.circuitId = circuitId;
        this.inputMode = inputMode;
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
