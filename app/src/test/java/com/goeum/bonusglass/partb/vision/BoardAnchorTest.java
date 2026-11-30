package com.goeum.bonusglass.partb.vision;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class BoardAnchorTest {
    @Test
    public void boxFollowsTheBoard() {
        float[] board = {.2f, .2f, .8f, .25f, .75f, .8f, .25f, .7f};
        float[] box = {.4f, .4f, .5f, .4f, .5f, .5f, .4f, .5f};
        float[] unit = BoardAnchor.toBoard(board, box);

        assertArrayEquals(box, BoardAnchor.toFrame(board, unit), 1e-5f);

        // The board moves right by .1: the box moves with it.
        float[] moved = board.clone(), expected = box.clone();

        for (int i = 0; i < 8; i += 2) {
            moved[i] += .1f;
            expected[i] += .1f;
        }

        assertArrayEquals(expected, BoardAnchor.toFrame(moved, unit), 1e-5f);
    }
}
