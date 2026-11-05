package com.goeum.bonusglass.partb.taskgraph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One observable step in an assembly task. Dependencies turn a list into a DAG. */
public final class TaskNode {
    public final String id;
    public final List<String> dependencies;
    public final String evidencePrefix;
    public final String conceptualHint;
    public final String specificHint;
    public final String correction;
    public final float[] normalizedTarget;

    public TaskNode(String id, List<String> dependencies, String evidencePrefix,
                    String conceptualHint, String specificHint, String correction,
                    float[] normalizedTarget) {
        this.id = id;
        this.dependencies = Collections.unmodifiableList(new ArrayList<>(dependencies));
        this.evidencePrefix = evidencePrefix;
        this.conceptualHint = conceptualHint;
        this.specificHint = specificHint;
        this.correction = correction;
        this.normalizedTarget = normalizedTarget;
    }
}
