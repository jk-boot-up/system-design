# 0001 PostgreSQL as the transcode job queue
**Accepted.** The video row already exists and carries the job state; `FOR UPDATE SKIP LOCKED` gives atomic claims across nodes with no extra infrastructure, and a partial index keeps the queue small. A broker (SQS, Kafka) is better at millions of jobs per hour and for priorities; switch when claim contention shows in the database.
