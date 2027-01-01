package com.jkbootup.scheduler.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The tasks of one job and what each waits for: a directed graph that must have no cycle. A plain job is a graph with one task. */
public final class Dag {
    private final Map<String, Set<String>> dependencies = new LinkedHashMap<>();
    private final Map<String, Set<String>> dependents = new HashMap<>();
    private final List<List<String>> layers = new ArrayList<>();

    public Dag(Map<String, ? extends Collection<String>> dependsOn) {
        if (dependsOn.isEmpty()) throw new IllegalArgumentException("a job needs at least one task");
        dependsOn.forEach((task, deps) -> dependencies.put(task, new LinkedHashSet<>(deps)));
        dependencies.forEach((task, deps) -> deps.forEach(d -> {
            if (!dependencies.containsKey(d)) throw new IllegalArgumentException("task '" + task + "' depends on unknown task '" + d + "'");
            dependents.computeIfAbsent(d, k -> new LinkedHashSet<>()).add(task);
        }));
        layer();
    }

    /** Kahn's algorithm, one layer at a time: all tasks of a layer can run side by side. */
    private void layer() {
        Map<String, Integer> waiting = new LinkedHashMap<>();
        dependencies.forEach((t, d) -> waiting.put(t, d.size()));
        while (!waiting.isEmpty()) {
            List<String> ready = waiting.entrySet().stream().filter(e -> e.getValue() == 0).map(Map.Entry::getKey).toList();
            if (ready.isEmpty()) throw new IllegalArgumentException("the tasks form a cycle: " + String.join(" -> ", cycle(waiting.keySet())));
            layers.add(ready);
            for (String t : ready) {
                waiting.remove(t);
                for (String d : dependents.getOrDefault(t, Set.of())) waiting.merge(d, -1, Integer::sum);
            }
        }
    }

    /** Every task left over waits for another left-over task, so following those edges must come back to a task already seen. */
    private List<String> cycle(Set<String> left) {
        List<String> path = new ArrayList<>();
        String t = left.iterator().next();
        while (!path.contains(t)) {
            path.add(t);
            t = dependencies.get(t).stream().filter(left::contains).findFirst().orElseThrow();
        }
        List<String> loop = new ArrayList<>(path.subList(path.indexOf(t), path.size()));
        loop.add(t);
        return loop;
    }

    public List<List<String>> layers() { return layers; }

    /** Everything that can no longer run when {@code task} has failed for good. */
    public Set<String> descendants(String task) {
        Set<String> found = new LinkedHashSet<>();
        ArrayDeque<String> todo = new ArrayDeque<>(dependents.getOrDefault(task, Set.of()));
        while (!todo.isEmpty()) {
            String t = todo.poll();
            if (found.add(t)) todo.addAll(dependents.getOrDefault(t, Set.of()));
        }
        return found;
    }
}
