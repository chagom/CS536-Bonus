package com.goeum.bonusglass.partb.scaffolding;

import com.goeum.bonusglass.partb.model.CircuitState;
import com.goeum.bonusglass.partb.model.GuidanceDecision;
import com.goeum.bonusglass.partb.taskgraph.TaskGraph;
import com.goeum.bonusglass.partb.taskgraph.TaskNode;
import com.goeum.bonusglass.partb.taskgraph.TaskProgress;

/** Chooses the next valid task node, then escalates help only while that node is stalled. */
public final class TaskGraphScaffoldingEngine implements ScaffoldingEngine {
    private final TaskGraph graph;
    private String activeNodeId;
    private int stalledChecks;

    public TaskGraphScaffoldingEngine(TaskGraph graph) {
        this.graph = graph;
    }

    @Override public synchronized GuidanceDecision decide(long frameId, long timestampNs,
                                                           CircuitState previous, CircuitState current) {
        TaskProgress progress = TaskProgress.evaluate(graph, current);
        TaskNode next = progress.next;
        if (next == null) {
            activeNodeId = null;
            stalledChecks = 0;
            return new GuidanceDecision(frameId, timestampNs, 0,
                    "Task complete", null);
        }

        if (!next.id.equals(activeNodeId)) {
            activeNodeId = next.id;
            stalledChecks = 0;
        } else if (current.equals(previous)) {
            stalledChecks++;
        } else {
            // The scene changed but the required node is not complete: give it time to settle.
            stalledChecks = Math.max(0, stalledChecks - 1);
        }

        int level = stalledChecks < 3 ? 0 : stalledChecks < 6 ? 2 : stalledChecks < 9 ? 3 : 4;
        String message = level == 0 ? "Current step: " + next.id
                : level == 2 ? next.conceptualHint
                : level == 3 ? next.specificHint
                : next.correction;
        return new GuidanceDecision(frameId, timestampNs, level, message,
                level >= 2 ? next.normalizedTarget : null);
    }
}
