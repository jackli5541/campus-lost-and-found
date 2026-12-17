ALTER TABLE lost_report
    ALTER COLUMN lost_start_at DROP NOT NULL,
    ALTER COLUMN lost_end_at DROP NOT NULL,
    ADD COLUMN photo_media_id uuid UNIQUE REFERENCES media_asset(id);

ALTER TABLE media_asset DROP CONSTRAINT media_asset_purpose_check;
ALTER TABLE media_asset ADD CONSTRAINT media_asset_purpose_check
    CHECK (purpose IN ('ITEM','AVATAR','MESSAGE','AI_IMAGE','AI_AUDIO','LOST_REPORT'));
