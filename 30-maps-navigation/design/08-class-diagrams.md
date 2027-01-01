# Classes

## Search

```mermaid
classDiagram
  class Router {
    <<interface>>
    +name() String
    +route(source, target, trace) SearchResult
  }
  Router <|.. Dijkstra
  Router <|.. BidirectionalDijkstra
  Router <|.. Query
  class Dijkstra { plain and A* share one loop }
  class ContractionHierarchy {
    +build(graph, weights)$
    +router() Router
  }
  class NestedDissection {
    +order int[]
    +region byte[]
  }
  class CustomizableHierarchy {
    +build(graph)$
    +customize(weights) Metric
  }
  class Metric {
    -up, down int[]
    -upVia, downVia int[]
    +query() Query
  }
  class Query { +search(from, to, trace, alternatives) }
  CustomizableHierarchy --> NestedDissection
  CustomizableHierarchy *-- Metric
  Metric *-- Query
  RoadGraph <-- CustomizableHierarchy
  RoadGraph <-- Dijkstra
```

`Metric` belongs to one `CustomizableHierarchy` and is immutable. `Query` holds scratch memory and belongs to one thread at a time.

## Traffic

```mermaid
classDiagram
  class VehicleTracker { +add(point, matcher) List~Observation~ }
  class HmmMatcher { +match(points) List~Matched~ }
  class SegmentGrid { +near(x, y, radius) List~Spot~ }
  class RegionAggregator {
    +add(observation) boolean
    +speeds(now) RegionSpeeds
  }
  class LiveSpeeds { +trust(edge, now) double }
  class SpeedProfile { +kmhAt(edge, time) double }
  class WeightModel { +weights(...)$ int[] }
  class EtaModel { +millis(route, ...) double }
  VehicleTracker --> HmmMatcher
  HmmMatcher --> SegmentGrid
  VehicleTracker ..> Observation
  RegionAggregator ..> Observation
  RegionAggregator ..> RegionSpeeds
  LiveSpeeds --> RegionSpeeds
  WeightModel --> LiveSpeeds
  WeightModel --> SpeedProfile
  EtaModel --> LiveSpeeds
  EtaModel --> SpeedProfile
```

Everything in these pictures is plain Java without a framework. Clocks and random numbers come in from outside, so that every test can be repeated.
