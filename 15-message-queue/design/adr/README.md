# Decision records

| Record | Question |
|---|---|
| [0001](0001-a-log-not-a-queue.md) | Delete messages when they are done, or keep a log? |
| [0002](0002-consumers-pull.md) | Does the broker push, or does the consumer pull? |
| [0003](0003-copies-instead-of-fsync.md) | When is a message safe: on disk, or on several machines? |
| [0004](0004-in-sync-set-instead-of-majority.md) | Wait for a majority, or for everybody who keeps up? |
| [0005](0005-one-controller-with-a-journal.md) | Who chooses the leaders? |
| [0006](0006-how-many-partitions.md) | How many partitions? |
| [0007](0007-one-batch-on-the-way.md) | How do retries stay harmless and in order? |
| [0008](0008-virtual-threads-instead-of-an-event-loop.md) | Event loop, or one thread per connection? |
| [0009](0009-the-coordinator-assigns-partitions.md) | How do consumers share partitions? |
