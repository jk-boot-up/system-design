-- A link is a one-sided wish. Two people are friends when both links exist, so nobody can watch somebody who did not agree.
CREATE TABLE friend_links (
    from_user  text NOT NULL,
    to_user    text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (from_user, to_user),
    CHECK (from_user <> to_user)
);

-- epoch grows with every change of the setting. It travels with each position; Redis refuses a position with an old one (ADR 0008).
CREATE TABLE sharing (
    user_id text   PRIMARY KEY,
    mode    text   NOT NULL CHECK (mode IN ('EXACT', 'APPROXIMATE', 'OFF')),
    epoch   bigint NOT NULL
);

-- No table holds positions. The latest one lives in Redis for two minutes; the path a person took is not kept at all.
