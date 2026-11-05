package com.goeum.bonusglass.partb.taskgraph;

import com.goeum.bonusglass.partb.model.CircuitState;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Maps semantic observations to completed and currently actionable graph nodes. */
public final class TaskProgress {
    public final Set<String> completed;
    public final TaskNode next;

    private TaskProgress(Set<String> completed, TaskNode next) {
        this.completed = Collections.unmodifiableSet(completed);
        this.next = next;
    }

    public static TaskProgress evaluate(TaskGraph graph, CircuitState state) {
        Set<String> completed = new LinkedHashSet<>();
        boolean changed;
        do {
            changed = false;
            for (TaskNode node : graph.nodes) {
                if (completed.contains(node.id) || !completed.containsAll(node.dependencies)) continue;
                if (hasEvidence(state, node.evidencePrefix)) {
                    completed.add(node.id);
                    changed = true;
                }
            }
        } while (changed);

        TaskNode next = null;
        for (TaskNode node : graph.nodes) {
            if (!completed.contains(node.id) && completed.containsAll(node.dependencies)) {
                next = node;
                break;
            }
        }
        return new TaskProgress(completed, next);
    }

    private static boolean hasEvidence(CircuitState state, String prefix) {
        for (String fact : state.facts) if (fact.startsWith(prefix)) return true;
        return false;
    }
}
