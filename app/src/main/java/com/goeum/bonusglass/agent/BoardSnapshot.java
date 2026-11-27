package com.goeum.bonusglass.agent;

import java.util.Locale;

/** What the phone saw at one moment, packaged for the assembly agent. */
public final class BoardSnapshot {
    public final String trigger;
    public final boolean boardTracked;
    public final float trackingConfidence;
    public final boolean emptyBoardCaptured;
    public final String wireSummary;

    /** Perspective-corrected board when tracked, otherwise the scaled camera frame. */
    public final byte[] jpeg;
    public final boolean jpegIsRectified;

    /** "video frame" or "high-resolution still". */
    public final String imageSource;

    public BoardSnapshot(String trigger, boolean boardTracked, float trackingConfidence,
                         boolean emptyBoardCaptured, String wireSummary,
                         byte[] jpeg, boolean jpegIsRectified) {
        this(trigger, boardTracked, trackingConfidence, emptyBoardCaptured, wireSummary,
                jpeg, jpegIsRectified, "video frame");
    }

    private BoardSnapshot(String trigger, boolean boardTracked, float trackingConfidence,
                          boolean emptyBoardCaptured, String wireSummary,
                          byte[] jpeg, boolean jpegIsRectified, String imageSource) {
        this.trigger = trigger;
        this.boardTracked = boardTracked;
        this.trackingConfidence = trackingConfidence;
        this.emptyBoardCaptured = emptyBoardCaptured;
        this.wireSummary = wireSummary;
        this.jpeg = jpeg;
        this.jpegIsRectified = jpegIsRectified;
        this.imageSource = imageSource;
    }

    /** Same observation under another trigger name. */
    public BoardSnapshot withTrigger(String newTrigger) {
        return new BoardSnapshot(newTrigger, boardTracked, trackingConfidence, emptyBoardCaptured,
                wireSummary, jpeg, jpegIsRectified, imageSource);
    }

    /** Same observation with a sharper, perspective-corrected board image from a still. */
    public BoardSnapshot withStillImage(byte[] rectifiedJpeg) {
        return new BoardSnapshot(trigger, boardTracked, trackingConfidence, emptyBoardCaptured,
                wireSummary, rectifiedJpeg, true, "high-resolution still");
    }

    /** Keeps the observed circuit summary but deliberately omits the costly image payload. */
    public BoardSnapshot withoutImage() {
        return new BoardSnapshot(trigger, boardTracked, trackingConfidence, emptyBoardCaptured,
                wireSummary, null, false, imageSource);
    }

    public static BoardSnapshot unavailable(String trigger, String reason) {
        return new BoardSnapshot(trigger, false, 0f, false, reason, null, false);
    }

    /** Plain-text description that accompanies the image. */
    public String describe() {
        StringBuilder text = new StringBuilder();
        text.append("trigger: ").append(trigger).append('\n');
        text.append("board tracked: ").append(boardTracked);

        if (boardTracked) {
            text.append(
                    String.format(Locale.US, " (confidence %.2f)", trackingConfidence));
        }

        text.append('\n');
        text.append("empty-board baseline captured: ").append(emptyBoardCaptured).append('\n');
        text.append("parts detected by the app: ").append(wireSummary).append('\n');

        if (jpeg == null) {
            text.append("image: none available");
        } else if (jpegIsRectified) {
            text.append("image: the breadboard, perspective-corrected so it fills the image (")
                    .append(imageSource).append(')');
        } else {
            text.append("image: the full camera view (the board is not tracked, "
                    + "so it is not corrected)");
        }

        return text.toString();
    }
}
