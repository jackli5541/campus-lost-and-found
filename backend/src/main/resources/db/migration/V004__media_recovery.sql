ALTER TABLE media_asset DROP CONSTRAINT media_asset_stage_check;
ALTER TABLE media_asset ADD CONSTRAINT media_asset_stage_check
    CHECK (stage IN ('UPLOADING', 'STAGED', 'BOUND', 'EXPIRED'));

UPDATE media_asset SET expires_at = clock_timestamp()
WHERE stage = 'EXPIRED' AND expires_at IS NULL;
ALTER TABLE media_asset ADD CONSTRAINT media_asset_recovery_time_check
    CHECK (stage NOT IN ('UPLOADING', 'EXPIRED') OR expires_at IS NOT NULL);

DROP INDEX media_expiry;
CREATE INDEX media_expiry ON media_asset(expires_at, id) WHERE stage IN ('UPLOADING', 'STAGED');
CREATE INDEX media_cleanup_due ON media_asset(expires_at, id) WHERE stage = 'EXPIRED';
CREATE INDEX match_job_failed ON match_job(id) WHERE status = 'FAILED';
