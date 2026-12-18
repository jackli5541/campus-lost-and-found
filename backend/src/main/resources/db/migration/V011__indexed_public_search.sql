-- Character and adjacent-character tokens support literal Chinese substring searches,
-- including one- and two-character queries. The API still verifies matches with ILIKE.
CREATE FUNCTION campus_search_grams(value text) RETURNS text[]
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT COALESCE(array_agg(DISTINCT token), ARRAY[]::text[])
    FROM (
        SELECT substr(lower(value), pos, 1) AS token FROM generate_series(1, char_length(value)) AS pos
        UNION ALL
        SELECT substr(lower(value), pos, 2) FROM generate_series(1, char_length(value) - 1) AS pos
    ) tokens
$$;

CREATE FUNCTION campus_tags_text(tags text[]) RETURNS text
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT array_to_string(tags, ' ')
$$;

CREATE INDEX found_item_search_grams ON found_item USING gin
    (campus_search_grams(name || ' ' || description || ' ' || pickup_place || ' ' || contact_label))
    WHERE removed_at IS NULL;
CREATE INDEX app_user_nickname_search_grams ON app_user USING gin (campus_search_grams(nickname));
CREATE INDEX lost_notice_search_grams ON lost_notice USING gin (campus_search_grams(title || ' ' || description))
    WHERE active;
CREATE INDEX lost_report_tags_search_grams ON lost_report USING gin
    (campus_search_grams(campus_tags_text(public_tags))) WHERE status = 'OPEN';
CREATE INDEX found_item_area_feed ON found_item(area_id, published_at DESC, id DESC) WHERE removed_at IS NULL;
CREATE INDEX found_item_status_feed ON found_item(status, published_at DESC, id DESC) WHERE removed_at IS NULL;
CREATE INDEX found_item_area_status_feed ON found_item(area_id, status, published_at DESC, id DESC) WHERE removed_at IS NULL;
CREATE INDEX lost_report_public_area_category ON lost_report(area_id, category_id, id) WHERE status = 'OPEN';
