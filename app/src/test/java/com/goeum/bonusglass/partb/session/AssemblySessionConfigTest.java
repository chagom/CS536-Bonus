package com.goeum.bonusglass.partb.session;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AssemblySessionConfigTest {
    @Test
    public void studyTogglesAreOnUnlessSetOff() {
        assertTrue(AssemblySessionConfig.flag(null));
        assertTrue(AssemblySessionConfig.flag(true));
        assertTrue(AssemblySessionConfig.flag("true"));
        assertTrue(AssemblySessionConfig.flag("on"));

        assertFalse(AssemblySessionConfig.flag(false));
        assertFalse(AssemblySessionConfig.flag("false"));
        assertFalse(AssemblySessionConfig.flag(" OFF "));
        assertFalse(AssemblySessionConfig.flag("0"));
    }
}
