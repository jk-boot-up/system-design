# 0004 Failure policy per rule
**Status:** accepted. A limiter must not be the reason the product is down: default fail-open with a conservative local limiter. Security-sensitive rules (login, OTP) are fail-closed. Circuit breaker around Redis with a 50 ms timeout.
