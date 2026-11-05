package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.graphics.Color;
import com.goeum.bonusglass.partb.model.BoardObservation;
import com.goeum.bonusglass.partb.model.CircuitState;
import java.util.ArrayList;
import java.util.List;

/** MVP semantic state: coarse positions of saturated colored components/wires. */
public final class ColorGridCircuitRecognizer implements CircuitStateRecognizer {
    private static final int ROWS = 30, COLS = 10;

    @Override public CircuitState recognize(Bitmap frame, BoardObservation board) {
        float[] c = board.normalizedCorners;
        if (c == null) return CircuitState.empty();
        int left = Math.max(0, Math.round(c[0]*frame.getWidth()));
        int top = Math.max(0, Math.round(c[1]*frame.getHeight()));
        int right = Math.min(frame.getWidth()-1, Math.round(c[4]*frame.getWidth()));
        int bottom = Math.min(frame.getHeight()-1, Math.round(c[5]*frame.getHeight()));
        int[][][] votes = new int[ROWS][COLS][4];
        for (int y=top; y<=bottom; y+=3) for (int x=left; x<=right; x+=3) {
            int color=frame.getPixel(x,y), r=Color.red(color), g=Color.green(color), b=Color.blue(color);
            int max=Math.max(r,Math.max(g,b)), min=Math.min(r,Math.min(g,b));
            if (max<75 || max-min<65) continue;
            int row=Math.min(ROWS-1,(x-left)*ROWS/Math.max(1,right-left+1));
            int col=Math.min(COLS-1,(y-top)*COLS/Math.max(1,bottom-top+1));
            int bucket=r>g*1.25f&&r>b*1.25f?0:g>r*1.18f&&g>b*1.15f?1:
                    b>r*1.18f&&b>g*1.10f?2:3;
            votes[row][col][bucket]++;
        }
        List<String> facts=new ArrayList<>(); String[] names={"red","green","blue","other"};
        for(int row=0;row<ROWS;row++) for(int col=0;col<COLS;col++) {
            int best=0; for(int k=1;k<4;k++) if(votes[row][col][k]>votes[row][col][best]) best=k;
            if(votes[row][col][best]>=3) facts.add(names[best]+"@"+row+","+col);
        }
        return new CircuitState(facts);
    }
}
