package com.goeum.bonusglass.partb.vision;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class QuadOrderTest {

    @Test
    public void alignOrderUndoesAFlippedWinding() {
        float[] previous = {.3f, .2f, .7f, .2f, .7f, .8f, .3f, .8f};
        float[] flipped = {.7f, .2f, .3f, .2f, .3f, .8f, .7f, .8f};

        Quad.alignOrder(flipped, previous);

        for (int i = 0; i < 8; i++) assertEquals(previous[i], flipped[i], 1e-6);
    }
}
