package com.jkbootup.leaderboard.store;

class SkipListShardStoreTest extends ShardStoreContract {
    @Override ShardStore emptyStore() { return new SkipListShardStore(ROUTER, 5); }
    @Override void lose(int shard) { ((SkipListShardStore) store).lose(shard); }
}
