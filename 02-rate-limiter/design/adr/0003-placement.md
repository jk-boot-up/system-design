# 0003 Separate decision service
**Status:** accepted. Rules and algorithms change in one place, all callers share global per-key state. Cost: one hop. The in-memory algorithms are also the local fallback.
