package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.ArrayList;
import java.util.List;

/** Turns a list of roads into what a person needs to hear: a line for each change of street, not for each junction. */
final class Directions {
    record Step(String text, String road, int metres, double lat, double lon) {}

    private Directions() {}

    static List<Step> of(RoadGraph g, int[] edges, double firstShare, double lastShare, String destination) {
        List<Step> steps = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= edges.length; i++) {
            if (i < edges.length && g.name[edges[i]] == g.name[edges[start]]) continue;
            double metres = 0;
            for (int k = start; k < i; k++) metres += g.metres[edges[k]] * (k == 0 ? firstShare : k == edges.length - 1 ? lastShare : 1);
            int v = g.from[edges[start]];
            String road = g.nameOf(edges[start]), text = start == 0 ? "Head " + compass(g, edges[0]) + " on " + road : turn(g, edges[start - 1], edges[start]) + road;
            steps.add(new Step(text, road, (int) Math.round(metres), g.projection.lat(g.y[v]), g.projection.lon(g.x[v])));
            start = i;
        }
        if (edges.length > 0) {
            int v = g.to[edges[edges.length - 1]];
            steps.add(new Step("Arrive" + (destination == null ? "" : " at " + destination), "", 0, g.projection.lat(g.y[v]), g.projection.lon(g.x[v])));
        }
        return steps;
    }

    static double bearing(RoadGraph g, int e) { return Math.toDegrees(Math.atan2(g.x[g.to[e]] - g.x[g.from[e]], g.y[g.to[e]] - g.y[g.from[e]])); }

    private static String compass(RoadGraph g, int e) {
        return new String[] {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"}[(int) Math.floorMod(Math.round(bearing(g, e) / 45), 8L)];
    }

    static String turn(RoadGraph g, int a, int b) {
        double d = Math.IEEEremainder(bearing(g, b) - bearing(g, a), 360);
        String side = d > 0 ? "right" : "left";
        double x = Math.abs(d);
        return x < 25 ? "Continue onto " : x < 60 ? "Bear " + side + " onto " : x < 150 ? "Turn " + side + " onto " : "Turn round onto ";
    }
}
