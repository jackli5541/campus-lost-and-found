CREATE TABLE auth_rate_limit (
    scope text NOT NULL,
    subject_hash bytea NOT NULL,
    window_start bigint NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (scope, subject_hash, window_start)
);

CREATE INDEX auth_rate_limit_window ON auth_rate_limit(window_start);
CREATE INDEX auth_session_expiry ON auth_session(expires_at);
