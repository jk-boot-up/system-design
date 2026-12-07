# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| A caller evades limits by choosing odd keys | keys validated (length, charset); braces forbidden so a caller cannot steer Redis hash tags; the choice of key (IP, user, API key) belongs to the gateway | a weak key choice (IP only) is weak limiting; layer rules |
| Key injection into Redis | script arguments only, never string-built commands | none known |
| Personal data in keys | documented rule: hash identifiers that are personal or non-ASCII before sending | the caller must comply |
| The limiter is attacked to cause an outage | 50 ms Redis budget, circuit breaker, local fallback; cheap denials | a Redis outage means approximate limits (fail-open) or refusals (fail-closed rules such as login) |
| Rule tampering | rules validated at start-up (an invalid set stops the pod from starting, so a rolling update halts and the old pods keep their last good rules) | needs deploy-time access control |
| Clock manipulation | all time from Redis `TIME`; negative elapsed clamped to 0 | none |
| Unauthenticated calls to the decision API | in-cluster only (NetworkPolicy from gateway namespaces); add mTLS or a service token in production (open) | any pod in an allowed namespace can query |
Decisions are never cached (`Cache-Control: no-store`); errors are RFC 9457.
