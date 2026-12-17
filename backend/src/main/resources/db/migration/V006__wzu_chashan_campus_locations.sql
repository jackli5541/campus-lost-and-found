-- GCJ-02 coordinates for public landmarks at Wenzhou University's Chashan campus.
-- Update only the original sample coordinates, preserving area IDs and curated deployments.
UPDATE campus_area AS area
SET latitude = location.latitude, longitude = location.longitude
FROM (VALUES
    ('图书馆',     30.002, 120.002, 27.926791, 120.704311), -- North campus library
    ('教学楼',     30.002, 120.000, 27.924971, 120.704824), -- School of Humanities
    ('食堂',       30.000, 120.001, 27.919462, 120.706906), -- Xingyuan canteen
    ('运动场',     30.000, 120.003, 27.928753, 120.704393), -- North campus running track
    ('校门服务点', 29.999, 120.000, 27.923752, 120.704227)  -- North campus access road
) AS location(label, sample_latitude, sample_longitude, latitude, longitude)
WHERE area.label = location.label
  AND area.latitude = location.sample_latitude
  AND area.longitude = location.sample_longitude;
