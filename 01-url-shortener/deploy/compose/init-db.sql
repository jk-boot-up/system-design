-- Runs once, as the superuser, on first start. One server, three owners: each service gets its own database or role.
CREATE ROLE urlshortener LOGIN PASSWORD 'urlshortener';
CREATE DATABASE urlshortener OWNER urlshortener;
CREATE ROLE clicks LOGIN PASSWORD 'clicks';
CREATE DATABASE clicks OWNER clicks;
-- redirect-service reads the links table through a role that can do nothing else (ADR 0003).
CREATE ROLE redirect_ro LOGIN PASSWORD 'redirect_ro';
GRANT CONNECT ON DATABASE urlshortener TO redirect_ro;
\connect urlshortener
GRANT USAGE ON SCHEMA public TO redirect_ro;
ALTER DEFAULT PRIVILEGES FOR ROLE urlshortener IN SCHEMA public GRANT SELECT ON TABLES TO redirect_ro;
