package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import com.goeum.bonusglass.partb.model.BoardObservation;
import com.goeum.bonusglass.partb.model.CircuitState;

/** Safe placeholder: never pretends that markerless recognition is implemented. */
public final class UnconfiguredVision implements BoardDetector, CircuitStateRecognizer {
    @Override public BoardObservation detect(Bitmap frame) {
        return BoardObservation.notConfigured();
    }

    @Override public CircuitState recognize(Bitmap frame, BoardObservation board) {
        return CircuitState.empty();
    }
}
