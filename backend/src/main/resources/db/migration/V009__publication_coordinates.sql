ALTER TABLE found_item ADD COLUMN map_latitude double precision, ADD COLUMN map_longitude double precision;
ALTER TABLE lost_report ADD COLUMN map_latitude double precision, ADD COLUMN map_longitude double precision;
ALTER TABLE found_item ADD CHECK ((map_latitude IS NULL AND map_longitude IS NULL) OR (map_latitude IS NOT NULL AND map_longitude IS NOT NULL AND map_latitude BETWEEN -90 AND 90 AND map_longitude BETWEEN -180 AND 180));
ALTER TABLE lost_report ADD CHECK ((map_latitude IS NULL AND map_longitude IS NULL) OR (map_latitude IS NOT NULL AND map_longitude IS NOT NULL AND map_latitude BETWEEN -90 AND 90 AND map_longitude BETWEEN -180 AND 180));
