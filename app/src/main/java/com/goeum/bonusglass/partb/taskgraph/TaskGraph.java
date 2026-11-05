package com.goeum.bonusglass.partb.taskgraph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validated task definition. It supports linear procedures and branching DAGs. */
public final class TaskGraph {
    public final String id;
    public final List<TaskNode> nodes;
    private final Map<String, TaskNode> byId;

    public TaskGraph(String id, List<TaskNode> nodes) {
        this.id = id;
        this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
        byId = new HashMap<>();
        for (TaskNode node : nodes) {
            if (byId.put(node.id, node) != null) {
                throw new IllegalArgumentException("Duplicate task node: " + node.id);
            }
        }
        for (TaskNode node : nodes) {
            for (String dependency : node.dependencies) {
                if (!byId.containsKey(dependency)) {
                    throw new IllegalArgumentException("Unknown dependency: " + dependency);
                }
            }
            assertAcyclic(node.id, new HashSet<>(), new HashSet<>());
        }
    }

    private void assertAcyclic(String id, Set<String> visiting, Set<String> visited) {
        if (visited.contains(id)) return;
        if (!visiting.add(id)) throw new IllegalArgumentException("Task graph contains a cycle at " + id);
        for (String dependency : byId.get(id).dependencies) {
            assertAcyclic(dependency, visiting, visited);
        }
        visiting.remove(id);
        visited.add(id);
    }

    /** Temporary demo graph. Replace its evidence with trained component observations later. */
    public static TaskGraph coloredLedDemo() {
        return new TaskGraph("colored-led-demo", Arrays.asList(
                new TaskNode("place_resistor", Collections.emptyList(), "red@",
                        "Start with the current-limiting resistor.",
                        "Find the resistor placement area.",
                        "Place the red test component in the highlighted area.",
                        new float[]{.18f, .35f, .18f, .24f}),
                new TaskNode("place_led", Collections.singletonList("place_resistor"), "green@",
                        "Next, add the LED after the resistor.",
                        "Check the LED orientation and highlighted row.",
                        "Place the green test component at the highlighted LED position.",
                        new float[]{.48f, .35f, .18f, .24f}),
                new TaskNode("connect_ground", Collections.singletonList("place_led"), "blue@",
                        "The circuit still needs its return path.",
                        "Connect the LED side to the ground rail.",
                        "Place the blue test jumper in the highlighted ground area.",
                        new float[]{.75f, .35f, .18f, .24f})
        ));
    }
}
