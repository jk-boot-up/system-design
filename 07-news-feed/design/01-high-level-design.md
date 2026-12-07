# 01 High-level design
One stateless service; PostgreSQL is the source of truth, Redis a rebuildable cache. Scale reads by adding nodes and Redis shards (by user id); scale writes by partitioning fan-out (workers per follower page). Each node needs a unique `feed.node-id`.
