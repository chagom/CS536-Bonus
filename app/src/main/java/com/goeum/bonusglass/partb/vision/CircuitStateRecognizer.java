package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import com.goeum.bonusglass.partb.model.BoardObservation;
import com.goeum.bonusglass.partb.model.CircuitState;

/** Recognizes components/connections in canonical breadboard coordinates. */
public interface CircuitStateRecognizer {
    CircuitState recognize(Bitmap frame, BoardObservation board);
}
