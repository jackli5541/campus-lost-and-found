CREATE INDEX found_item_map_viewport ON found_item(map_longitude, map_latitude)
    WHERE status = 'OPEN' AND removed_at IS NULL AND map_latitude IS NOT NULL AND map_longitude IS NOT NULL;
CREATE INDEX lost_report_map_viewport ON lost_report(map_longitude, map_latitude)
    WHERE status = 'OPEN' AND map_latitude IS NOT NULL AND map_longitude IS NOT NULL;
