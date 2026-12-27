CREATE TABLE IF NOT EXISTS companions (
    animal VARCHAR(36) NOT NULL PRIMARY KEY,
    owner VARCHAR(36) NOT NULL,
    species VARCHAR(128) NOT NULL,
    profile VARCHAR(128) NOT NULL,
    variant VARCHAR(128),
    grant_key VARCHAR(128) UNIQUE,
    buyer VARCHAR(36),
    body VARCHAR(36),
    revision BIGINT NOT NULL,
    ready_at BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    data BLOB
);
