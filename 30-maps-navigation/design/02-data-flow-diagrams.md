# Data flow

## From a position to a changed route

```mermaid
flowchart LR
  A[Position every 2 s<br/>lat, lon, time] -->|HTTPS, batch| B[Pseudonym and metres]
  B -->|25 bytes and key| C[/gps-positions<br/>by vehicle/]
  C --> D[Match 9 positions]
  D -->|28 bytes per road| E[/road-observations<br/>by region/]
  E --> F[Metres and seconds<br/>per road and half minute]
  F -->|every 5 s, 6 bytes per road| G[/region-speeds<br/>newest per region/]
  G --> H[Mix with usual speeds]
  H --> I[New snapshot of weights]
  I --> J[Next route]
```

Where the time goes: up to 10 seconds of driving until the matcher has enough later positions, up to 5 seconds until the aggregator publishes, about a quarter of a second for gathering, and
{{CC_NEW}} ms for the new weights. The pipeline is fast; what takes long is that enough cars must have *been* slow for the average to fall.

What becomes less on the way: 250 vehicles send 125 positions a second; several positions on one road become one observation; thousands of observations become one speed per road.

## What each store may know about people

```mermaid
flowchart LR
  V[Vehicle's name] -->|keyed hash with the day| P[Pseudonym]
  P --> K[(Log, one hour)]
  K --> S[Speed of a road, two vehicles or more]
  S --> W[Weights]
  V -. never .-> DB[(Database)]
  R[Finished trip] -->|length, predicted, actual| DB
```

The name of a vehicle ends at the front door. The database learns how wrong a prediction was, but not where the trip went.

## The map

```mermaid
flowchart LR
  S[Seed] --> G[Generator] --> R[Road graph] --> O[Order and shortcuts]
  R --> J[Streets joined and simplified] --> T[Tiles] --> C[Cache in the node] --> N[Delivery network] --> B[Browser]
```
