#!/bin/sh
# One PostgreSQL server for both services, but a database and a user for each: neither can read the other's tables.
set -e
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres <<'SQL'
CREATE USER friends PASSWORD 'friends';
CREATE DATABASE friends OWNER friends;
REVOKE CONNECT ON DATABASE friends FROM PUBLIC;
REVOKE CONNECT ON DATABASE places FROM PUBLIC;
SQL
