-- Animals kept in items (P4-03); a row is deleted when the animal is let out, so an item works once.
CREATE TABLE IF NOT EXISTS stored_animals (
    token VARCHAR(36) NOT NULL PRIMARY KEY,
    owner VARCHAR(36) NOT NULL,
    species VARCHAR(128) NOT NULL,
    name VARCHAR(64) NULL,
    data BLOB NOT NULL,
    tick BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS stored_animals_owner ON stored_animals (owner);
