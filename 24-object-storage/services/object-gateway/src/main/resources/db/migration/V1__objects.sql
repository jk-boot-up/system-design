-- Metadata only. The bytes of the objects are in the volume files of the storage nodes; this database says which shards make an object.

create table storage_node (
    id        int primary key,
    url       text not null,
    zone      text not null,
    weight    double precision not null default 1,
    status    text not null default 'UP' check (status in ('UP', 'DOWN', 'LOST')),
    draining  boolean not null default false,
    last_seen timestamptz not null default now(),
    used      bigint not null default 0,
    capacity  bigint not null default 0
);

create table bucket (
    id         bigint generated always as identity primary key,
    name       text not null unique,
    owner      text not null,
    versioning boolean not null default false,
    created_at timestamptz not null default now()
);

-- A blob is one uploaded run of bytes. The row is written before the shards, so a gateway that dies during an upload leaves a trace.
create table blob (
    id           uuid primary key,
    state        text not null check (state in ('PENDING', 'LIVE', 'DELETED')),
    size         bigint not null default 0,
    created_at   timestamptz not null default now(),
    delete_after timestamptz
);
create index blob_to_clean on blob (state, created_at) where state <> 'LIVE';

-- One row per stripe, not per shard: 4 MiB of data cost one row of about 150 bytes.
create table stripe (
    blob_id   uuid not null references blob (id) on delete cascade,
    seq       int  not null,
    k         smallint not null,
    m         smallint not null,
    data_len  int  not null,
    shard_len int  not null,
    nodes     int[] not null,       -- nodes[i] holds shard i; 0: not written yet, a repair is waiting
    crcs      int[] not null,       -- CRC-32C of every shard, taken when the data arrived
    primary key (blob_id, seq)
);
create index stripe_by_node on stripe using gin (nodes);

create table object_version (
    id              bigint generated always as identity primary key,
    bucket_id       bigint not null references bucket (id),
    key             text collate "C" not null,       -- byte order: listings come out the same on every computer
    latest          boolean not null,
    delete_marker   boolean not null default false,
    size            bigint not null default 0,
    etag            text not null default '',
    content_type    text not null default 'application/octet-stream',
    user_metadata   text not null default '',
    idempotency_key text,
    created_at      timestamptz not null default now()
);
create unique index object_latest on object_version (bucket_id, key) where latest;       -- also the index behind every GET and listing
create index object_history on object_version (bucket_id, key, id desc);
create unique index object_idempotency on object_version (bucket_id, key, idempotency_key) where idempotency_key is not null;

create table object_part (
    version_id bigint not null references object_version (id) on delete cascade,
    part_no    int    not null,
    blob_id    uuid   not null references blob (id),
    start_at   bigint not null,
    size       bigint not null,
    primary key (version_id, part_no)
);
create index object_part_blob on object_part (blob_id);

create table multipart_upload (
    id           uuid primary key,
    bucket_id    bigint not null references bucket (id),
    key          text collate "C" not null,
    content_type text not null,
    state        text not null default 'OPEN' check (state in ('OPEN', 'COMPLETED', 'ABORTED')),
    version_id   bigint,
    created_at   timestamptz not null default now()
);
create table multipart_part (
    upload_id uuid not null references multipart_upload (id) on delete cascade,
    part_no   int  not null check (part_no between 1 and 10000),
    blob_id   uuid not null references blob (id),
    size      bigint not null,
    etag      text not null,
    primary key (upload_id, part_no)
);

create table repair_task (
    blob_id       uuid not null,
    seq           int  not null,
    shard         int  not null,
    reason        text not null,
    margin        int  not null,      -- how many more shards this stripe can lose; the smallest goes first
    attempts      int  not null default 0,
    not_before    timestamptz not null default now(),
    created_at    timestamptz not null default now(),
    primary key (blob_id, seq, shard),
    foreign key (blob_id, seq) references stripe (blob_id, seq) on delete cascade
);
create index repair_order on repair_task (margin, created_at);

create table gc_task (
    blob_id    uuid not null,
    node_id    int  not null references storage_node (id) on delete cascade,
    not_before timestamptz not null default now(),
    primary key (blob_id, node_id)
);

-- Change feed. tx orders the events by transaction, so that a reader never passes over one that commits late.
create table bucket_event (
    id         bigint generated always as identity primary key,
    tx         xid8 not null default pg_current_xact_id(),
    bucket_id  bigint not null references bucket (id) on delete cascade,
    type       text not null,
    key        text not null,
    version_id bigint not null,
    size       bigint not null,
    etag       text not null,
    created_at timestamptz not null default now()
);
create index bucket_event_order on bucket_event (bucket_id, tx, id);

create table job_lease (
    name  text primary key,
    until timestamptz not null
);
