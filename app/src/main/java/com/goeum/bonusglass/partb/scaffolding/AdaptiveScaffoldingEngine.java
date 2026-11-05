package com.goeum.bonusglass.partb.scaffolding;

import com.goeum.bonusglass.partb.model.CircuitState;
import com.goeum.bonusglass.partb.model.GuidanceDecision;
import java.util.HashSet;
import java.util.Set;

/** Resets on semantic state change and escalates while the user remains stalled. */
public final class AdaptiveScaffoldingEngine implements ScaffoldingEngine {
    private int unchangedChecks;
    private float[] lastTarget={.45f,.40f,.10f,.16f};
    @Override public synchronized GuidanceDecision decide(long frameId,long timestampNs,
                                                          CircuitState previous,CircuitState current) {
        if(!current.equals(previous)) {
            unchangedChecks=0; Set<String> added=new HashSet<>(current.facts); added.removeAll(previous.facts);
            if(!added.isEmpty()) lastTarget=targetFor(added.iterator().next());
            return new GuidanceDecision(frameId,timestampNs,2,
                    "Circuit state changed. Check the highlighted area.",lastTarget);
        }
        unchangedChecks++;
        int level=unchangedChecks<3?0:unchangedChecks<5?1:unchangedChecks<8?2:unchangedChecks<11?3:4;
        String message=level==0?"Monitoring stable circuit":level==1?"What should change in the next step?":
                level==2?"Check the highlighted breadboard area":level==3?
                "Check the component and target position":"Follow the highlighted correction path";
        return new GuidanceDecision(frameId,timestampNs,level,message,lastTarget);
    }
    private float[] targetFor(String fact) {
        try { String[] rc=fact.substring(fact.indexOf('@')+1).split(",");
            float x=(Integer.parseInt(rc[0])+.5f)/30f,y=(Integer.parseInt(rc[1])+.5f)/10f;
            return new float[]{clamp(x-.05f),clamp(y-.08f),.10f,.16f};
        } catch(Exception ignored){ return new float[]{.45f,.40f,.10f,.16f}; }
    }
    private float clamp(float value){return Math.max(0f,Math.min(1f,value));}
}
