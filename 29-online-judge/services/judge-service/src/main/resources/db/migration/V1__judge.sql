-- Test data is stored by its content: the name of a blob is its SHA-256, so it can be cached everywhere and never goes stale.
create table blob (
    sha256  text primary key check (sha256 ~ '^[0-9a-f]{64}$'),
    content bytea not null
);

create table problem (
    id         bigint generated always as identity primary key,
    slug       text not null unique,
    title      text not null,
    statement  text not null,
    cpu_millis int  not null check (cpu_millis between 100 and 10000),
    memory_mb  int  not null check (memory_mb between 16 and 256),
    checker    text not null check (checker in ('TOKENS', 'NUMBERS')),
    epsilon    double precision not null default 0
);

create table test_case (
    problem_id   bigint not null references problem,
    no           int    not null check (no > 0),
    sample       boolean not null,
    input_sha    text not null references blob,
    expected_sha text not null references blob,
    primary key (problem_id, no)
);

create table contest (
    id              bigint generated always as identity primary key,
    name            text not null,
    starts_at       timestamptz not null,
    ends_at         timestamptz not null,
    freeze_at       timestamptz not null,
    penalty_minutes int not null default 20,
    revealed        boolean not null default false,
    check (starts_at < ends_at and freeze_at between starts_at and ends_at)
);

create table contest_problem (
    contest_id bigint not null references contest,
    label      text   not null,
    problem_id bigint not null references problem,
    primary key (contest_id, problem_id),
    unique (contest_id, label)
);

create table participant (
    contest_id bigint not null references contest,
    user_id    text   not null,
    primary key (contest_id, user_id)
);

create table submission (
    id              bigint generated always as identity primary key,
    user_id         text   not null,
    problem_id      bigint not null references problem,
    contest_id      bigint references contest,
    language        text   not null check (language in ('JAVA', 'PYTHON')),
    source          text   not null,
    idempotency_key text   not null,
    generation      int    not null default 1,          -- goes up with every rejudge; results of an older generation do not count
    state           text   not null default 'QUEUED' check (state in ('QUEUED', 'COMPILING', 'RUNNING', 'FINISHED')),
    verdict         text,
    failed_test     int,
    cpu_millis      bigint,
    memory_kb       bigint,
    message         text,
    submitted_at    timestamptz not null,
    finished_at     timestamptz,
    unique (user_id, idempotency_key),
    check ((state = 'FINISHED') = (verdict is not null))
);
create index submission_of_user on submission (user_id, id desc);
create index submission_pending on submission (user_id) where state <> 'FINISHED';
create index submission_of_cell on submission (contest_id, user_id, problem_id) where contest_id is not null;
create index submission_of_problem on submission (problem_id);

-- The queue. A row is work for one runner: one compilation, or a handful of test cases.
create table run_task (
    id            bigint generated always as identity primary key,
    submission_id bigint not null references submission,
    generation    int    not null,
    kind          text   not null check (kind in ('COMPILE', 'RUN')),
    chunk         int    not null,
    first_test    int    not null,
    last_test     int    not null,
    state         text   not null default 'QUEUED' check (state in ('QUEUED', 'LEASED', 'DONE', 'CANCELLED', 'FAILED')),
    start_tag     double precision not null,            -- the place in the fair order, see FairShare
    attempt       int    not null default 0,            -- fencing number: a result must name the current attempt
    runner        text,
    lease_until   timestamptz,
    created_at    timestamptz not null,
    started_at    timestamptz,
    finished_at   timestamptz,
    unique (submission_id, generation, kind, chunk)
);
create index run_task_next on run_task (start_tag, id) where state = 'QUEUED';      -- only what waits: stays small however long the history is
create index run_task_leases on run_task (lease_until) where state = 'LEASED';
create index run_task_finished on run_task (finished_at) where state = 'DONE';

create table fair_flow (
    flow       text primary key,
    finish_tag double precision not null
);
create table fair_clock (
    id  int primary key check (id = 1),
    now double precision not null
);
insert into fair_clock values (1, 0);

-- Compiled programs, kept only until the verdict.
create table artifact (
    submission_id bigint not null references submission,
    generation    int    not null,
    name          text   not null,
    content       bytea  not null,
    primary key (submission_id, generation, name)
);

create table test_result (
    submission_id bigint not null references submission,
    generation    int    not null,
    no            int    not null,
    verdict       text   not null,
    cpu_millis    bigint not null,
    wall_millis   bigint not null,
    memory_kb     bigint not null,
    runs          int    not null,
    detail        text,
    primary key (submission_id, generation, no)
);

-- One person, one problem, one contest. Written from the submissions, never counted up, so a repeated or late event cannot spoil it.
create table scoreboard_cell (
    contest_id     bigint not null references contest,
    user_id        text   not null,
    problem_id     bigint not null references problem,
    wrong          int    not null default 0,
    solved_minute  int,
    pending        int    not null default 0,
    public_wrong         int not null default 0,        -- the same three as the public sees them after the freeze
    public_solved_minute int,
    public_pending       int not null default 0,
    primary key (contest_id, user_id, problem_id)
);

create table fingerprint (
    submission_id bigint primary key references submission,
    contest_id    bigint not null,
    problem_id    bigint not null,
    user_id       text   not null,
    hashes        bigint[] not null
);
create index fingerprint_of_contest on fingerprint (contest_id, problem_id);
