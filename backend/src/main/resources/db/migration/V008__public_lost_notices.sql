CREATE TABLE lost_notice (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    report_id uuid NOT NULL UNIQUE REFERENCES lost_report(id),
    title text NOT NULL CHECK (char_length(title) BETWEEN 2 AND 80),
    description text NOT NULL CHECK (char_length(description) BETWEEN 5 AND 500),
    active boolean NOT NULL DEFAULT true,
    published_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX lost_notice_public_feed ON lost_notice(published_at DESC, id DESC) WHERE active;
