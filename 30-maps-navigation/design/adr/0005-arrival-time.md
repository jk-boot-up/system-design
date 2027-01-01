# 0005 Predict arrivals with speeds that fade from "now" to "usual"

## Context
The search needs one number per road. The driver needs to know when they arrive, and may reach the last road in forty minutes, when the jam of now is gone or the rush has begun.

## Options
Measured with 2,376 simulated trips in rush hours (`./gradlew etaBench`); each number is the mean error relative to the real time:

| Model | Up to 10 min | 10 to 20 min | 20 to 30 min | Over 30 min |
|---|---|---|---|---|
| Free roads | 27.8 % | 32.7 % | 36.2 % | 44.1 % |
| Usual speed of the hour | 10.8 % | 9.1 % | 8.2 % | 11.3 % |
| Speeds of now, frozen | **3.7 %** | 6.4 % | 8.0 % | 10.5 % |
| **Now, fading into usual** | 3.8 % | **5.4 %** | **5.9 %** | **9.0 %** |

A learned model (gradient boosting, or a network over the road graph) was not built: with simulated traffic it would only learn the simulation.

## Decision
The route is chosen with the weights of one moment. The arrival is then computed by driving that route in thought: each road is priced at the time it will be reached, and the weight of the
measured speed falls to 1/e after 35 minutes. The answer includes a range from 92 % to 109 % of the estimate.

## Consequences
- For short trips the model is no better than frozen speeds, and it need not be. The gain comes with length.
- In the experiment, the middle 80 % of errors lay between −8.4 % and +8.9 %, which gives the range that is shown. It is one range for all trips: too wide for short
  ones and too narrow for those over 30 minutes.
- The route itself is only the best one for the present weights. A route that would become better on the way is found by asking again while driving.
- Every finished trip stores the prediction and the truth, so the error in operation is a query, not a belief.

## When to choose differently
With months of real trips, train a model on what this one leaves over: the difference between prediction and truth by hour, weather and route. Keep this model as the
fallback and as the yardstick. For lorries or buses, whose stops dominate, model the stops first.
