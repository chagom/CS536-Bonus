package com.goeum.bonusglass.partb.session;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class SessionLogTest {
    @Test
    public void writesOneJsonObject() {
        String expected = "{\"t_ms\":5,\"elapsed_ms\":2,\"type\":\"utterance\","
                + "\"text\":\"say \\\"E14\\\"\\u000a\",\"level\":1,\"answer\":true,\"q\":null,"
                + "\"holes\":[\"E14\",\"E15\"],\"s\":{\"a\":\"DONE\"}}";
        String line = SessionLog.line(5, 2, "utterance", "text", "say \"E14\"\n", "level", 1,
                "answer", true, "q", null, "holes", Arrays.asList("E14", "E15"),
                "s", Collections.singletonMap("a", "DONE"));

        assertEquals(expected, line);
    }
}
