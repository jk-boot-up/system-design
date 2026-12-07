# 0005 Leases and a retry policy
**Accepted.** A claim sets a 30-minute lease; a worker that dies simply stops renewing and the job becomes claimable again. Transient errors are retried up to 3 attempts; an unsupported source (not a video, too long) fails immediately because retries cannot help. Rerun wipes `hls/{id}/` first so output is never mixed.
