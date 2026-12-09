# 3. A job queue in PostgreSQL

Length: about 6 minutes (about 780 words). Checked against: [ADR 0001](../adr/0001-postgres-job-queue.md), `service/VideoStore.java` (`claim`), `service/TranscodeWorker.java`, `db/migration` (partial index `videos_work`), `application.yml` (`worker-interval: 2s`).
Acronyms spelled out: SQL, SKIP LOCKED (said as written), SQS (Simple Queue Service).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Encoding takes minutes. So the upload request must not wait. It writes a job, and a worker does the rest. The surprise is where the job lives.

## Scene 2: The row is the job (70 s)
**On screen:** table `videos`: `id, status, attempts, lease_until, …`. Upload sets `status = QUEUED`.
**Narration:** The video row already exists. It has a status. So the job needs no second place. Uploading changes the status to queued. A queue and a table are the same thing here. There is no broker to run, and no way for the queue and the database to disagree.

## Scene 3: The claim (140 s)
**On screen:** the query, simplified:
`UPDATE videos SET status='PROCESSING', attempts=attempts+1, lease_until=now+30m WHERE id = (SELECT id FROM videos WHERE status='QUEUED' OR (status='PROCESSING' AND lease_until < now) ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED) RETURNING *`.
INPUT: two nodes ask at once; three jobs queued, A oldest. RESULT: node 1 gets A; node 2 skips A (locked) and gets B.
**Narration:** Every two seconds, each node asks for work with one statement. Inside it, a sub query picks the oldest queued job. The words for update skip locked are the key. [pause] Here is the input. Two nodes ask at the same instant. Three jobs wait, A the oldest. [pause] Node one locks A. Node two does not wait for it. It skips the locked row, and takes B. [pause] Here is the result. Each job goes to exactly one worker. The change to processing, the counting of the attempt, and the new lease happen in the same statement. There is no gap between choosing and taking.

## Scene 4: A small index (60 s)
**On screen:** `CREATE INDEX videos_work ON videos (created_at) WHERE status IN ('QUEUED','PROCESSING')`.
**Narration:** Most videos are ready or failed, and are not work. A partial index covers only the queued and processing rows. It stays small, however many videos exist. The claim reads only that.

## Scene 5: When to leave it (60 s)
**On screen:** ADR 0001: a broker is better at millions of jobs per hour and for priorities; switch when claim contention shows in the database.
**Narration:** When is this wrong? At millions of jobs an hour, or when jobs need priorities. Then a broker such as S Q S or Kafka is better. The decision record says when to switch: when the claims start to show as load on the database. Encoding jobs are long and few, so that day is far off.

## Scene 6: Tested (30 s)
**On screen:** integration test: concurrent claims never return the same job twice.
**Narration:** A test runs many claims at once, against a real database. No job is ever taken twice.

## Scene 7: Closing (15 s)
**Narration:** A queue can be a table, if the table is claimed carefully. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
