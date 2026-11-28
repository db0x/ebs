-- Settings made in the GNOME menu that should survive a restart of the
-- backend. Deliberately key-value: every further switch is then a new key
-- instead of a schema change. Types and valid ranges live in the respective
-- domain, not here.
--
-- For settings only. Should real domain data ever come along (a history of
-- the daily figures, say), it gets a table of its own, properly typed.
--
-- IF NOT EXISTS only because this table predates Flyway: a database from
-- back then is baselined, not migrated (see spring.flyway in
-- application.yml). Later migrations are plain DDL.
CREATE TABLE IF NOT EXISTS setting (
    key        TEXT PRIMARY KEY,
    value      TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
