-- The report API reads with a role of its own. It can never change a count, whatever is wrong with its code.
CREATE ROLE reporter LOGIN PASSWORD 'reporter-local-only';
GRANT USAGE ON SCHEMA public TO reporter;
ALTER DEFAULT PRIVILEGES FOR ROLE clicks IN SCHEMA public GRANT SELECT ON TABLES TO reporter;
