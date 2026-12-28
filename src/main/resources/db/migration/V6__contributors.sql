-- Reports and votes come from Vault accounts. The only trace of the account is a code the
-- Vault computes: this service never receives the username or the account id.
-- Side-channel tables like the others: written only by pocket-nutrition-api, never part of the knowledge pipeline.

-- NULL for reports sent before accounts were required.
ALTER TABLE feedback_report ADD COLUMN IF NOT EXISTS contributor_code TEXT;

-- One row per accepted report or vote, only to apply the quotas. Purged daily: nothing older than a day counts.
CREATE TABLE IF NOT EXISTS contribution_event (
    id                BIGSERIAL   PRIMARY KEY,
    contributor_code  TEXT        NOT NULL,
    kind              TEXT        NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_contribution_event_quota
    ON contribution_event (contributor_code, kind, created_at DESC);

-- The current vote of each account on each link, so that voting again replaces it. The tallies stay in
-- mapping_vote_tally and relationship_vote_tally, and keep the votes cast before accounts were required.
CREATE TABLE IF NOT EXISTS contributor_vote (
    contributor_code  TEXT        NOT NULL,
    link_key          TEXT        NOT NULL,
    direction         TEXT        NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (contributor_code, link_key)
);
