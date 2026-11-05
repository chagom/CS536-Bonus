package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import com.goeum.bonusglass.partb.model.BoardObservation;

/** Replace with a TFLite/ONNX segmentation or corner-keypoint implementation. */
public interface BoardDetector {
    BoardObservation detect(Bitmap frame);
}
