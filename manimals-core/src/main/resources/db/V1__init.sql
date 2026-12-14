-- The pedigree, the owners index and the life journal of v0.3 (P3-03).
CREATE TABLE IF NOT EXISTS pedigree (
    child VARCHAR(36) NOT NULL PRIMARY KEY,
    sire VARCHAR(36) NULL,
    dam VARCHAR(36) NULL,
    species VARCHAR(128) NOT NULL,
    breed VARCHAR(128) NULL,
    born_tick BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS pedigree_sire ON pedigree (sire);
CREATE INDEX IF NOT EXISTS pedigree_dam ON pedigree (dam);

CREATE TABLE IF NOT EXISTS owners_index (
    animal VARCHAR(36) NOT NULL PRIMARY KEY,
    owner VARCHAR(36) NOT NULL,
    since_tick BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS owners_index_owner ON owners_index (owner);

CREATE TABLE IF NOT EXISTS life_journal (
    animal VARCHAR(36) NOT NULL,
    seq INT NOT NULL,
    tick BIGINT NOT NULL,
    kind VARCHAR(32) NOT NULL,
    detail VARCHAR(512) NOT NULL,
    PRIMARY KEY (animal, seq)
);

CREATE INDEX IF NOT EXISTS life_journal_tick ON life_journal (animal, tick);
