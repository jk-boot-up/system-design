-- Copy of the schema owned by url-service (db/migration/V1__links.sql). redirect-service only reads it; this copy is what the
-- integration test builds. If url-service changes the table, this contract and design/04-database-design.md change together.
CREATE TABLE IF NOT EXISTS links (
    key               varchar(32) COLLATE "C" PRIMARY KEY,
    target            text        NOT NULL,
    redirect_code     smallint    NOT NULL DEFAULT 302,
    delete_token_hash char(64)    NOT NULL,
    idempotency_key   varchar(64),
    created_at        timestamptz NOT NULL,
    expires_at        timestamptz,
    deleted_at        timestamptz
);
