# 0001 Token bucket and sliding-window counter
**Status:** accepted. Token bucket gives exact limits with controlled bursts (the usual API need) and O(1) state. Sliding-window counter gives smooth limits with O(1) state and no boundary burst, at the price of a small estimation error. Fixed window (2× boundary burst) and sliding log (O(n) memory) rejected. Leaky bucket rejected (queueing delays).
