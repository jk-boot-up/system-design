-- Source of truth for the feed: users (with a follower counter used to decide push vs pull), the follow graph, and posts.
-- Everything in Redis (timelines) can be rebuilt from these tables.

CREATE TABLE users (
    id               text PRIMARY KEY,
    follower_count   integer NOT NULL DEFAULT 0,
    following_count  integer NOT NULL DEFAULT 0,
    created_at       timestamptz NOT NULL
);

CREATE TABLE follows (
    follower    text NOT NULL,
    followee    text NOT NULL,
    created_at  timestamptz NOT NULL,
    PRIMARY KEY (follower, followee),
    CHECK (follower <> followee)
);
CREATE INDEX follows_by_followee ON follows (followee, follower);     -- who follows X: the fan-out query

CREATE TABLE posts (
    id          bigint PRIMARY KEY,                                   -- Snowflake id: time-ordered
    author      text NOT NULL,
    body        text NOT NULL,
    created_at  timestamptz NOT NULL,
    deleted     boolean NOT NULL DEFAULT false
);
CREATE INDEX posts_by_author ON posts (author, id DESC);              -- a profile, and the pull side of the feed
