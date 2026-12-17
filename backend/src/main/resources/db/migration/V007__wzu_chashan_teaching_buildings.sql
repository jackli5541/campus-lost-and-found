-- Public AMap POIs for identifiable teaching and laboratory buildings. Coordinates are GCJ-02.
INSERT INTO campus_area(label, latitude, longitude) VALUES
    ('北校区人文楼',                 27.924976, 120.704649), -- B02410WIX8
    ('北校区音乐楼',                 27.925445, 120.703249), -- B02410WWW4
    ('北校区3号教学楼',              27.926175, 120.705775), -- B0MDXL0QTJ
    ('北校区外国语学院',             27.926171, 120.703291), -- B02410WWW7
    ('北校区法学院',                 27.925562, 120.704963), -- B0L64SSTH3
    ('北校区兴乐商学院',             27.927090, 120.705986), -- B0FFHN78J1
    ('北校区教师教育实验教学中心',   27.928714, 120.706206), -- B0FFHN78MB
    ('南校区5号楼B座',               27.915743, 120.696057), -- B0FFH19KP8
    ('南校区7号楼',                  27.916883, 120.693704), -- B02410YIEE
    ('南校区11号楼A座',              27.919694, 120.693158), -- B0FFHRSLIY
    ('南校区11号楼B座',              27.919569, 120.692351), -- B0FFH1WQDO
    ('南校区机电楼',                 27.916362, 120.695406), -- B02410YIGJ
    ('南校区数理学院',               27.916283, 120.697256), -- B0LGTAVIZB
    ('南校区物理实验教学中心',       27.916725, 120.697225), -- B0HR0GQBDL
    ('南校区服装楼',                 27.916076, 120.698952), -- B02410YIGQ
    ('南校区美术与设计学院实训中心', 27.916402, 120.699021), -- B0FFHN0674
    ('南校区化材楼',                 27.919557, 120.692162), -- B02410YIFG
    ('南校区生物实验教学中心',       27.919425, 120.694225), -- B0HRV1D4RD
    ('南校区学前教育实验教学中心',   27.916711, 120.699007), -- B0HRV1CRZ1
    ('南校区科技综合大楼',           27.914407, 120.698237)  -- B0FFKE16VN
ON CONFLICT (label) DO NOTHING;

-- Keep the original area available to existing reports and items with an unknown building.
UPDATE campus_area AS area
SET active = false
WHERE area.label = '教学楼' AND area.latitude = 27.924971 AND area.longitude = 120.704824
  AND NOT EXISTS (SELECT 1 FROM found_item WHERE area_id = area.id)
  AND NOT EXISTS (SELECT 1 FROM lost_report WHERE area_id = area.id);
