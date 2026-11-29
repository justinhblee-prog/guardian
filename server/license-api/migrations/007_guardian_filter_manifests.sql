CREATE TABLE IF NOT EXISTS guardian_filter_manifests (
    source_id TEXT PRIMARY KEY CHECK (source_id ~ '^[A-Za-z0-9_-]{1,64}$'),
    source_version TEXT NOT NULL CHECK (source_version ~ '^[A-Fa-f0-9]{40,64}$'),
    generated_at BIGINT NOT NULL CHECK (generated_at > 0),
    sha256 CHAR(64) NOT NULL CHECK (sha256 ~ '^[A-Fa-f0-9]{64}$'),
    bytes INTEGER NOT NULL CHECK (bytes > 0),
    rule_count INTEGER NOT NULL CHECK (rule_count >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS guardian_filter_manifests_updated_at_idx
    ON guardian_filter_manifests (updated_at DESC);
