INSERT INTO campus_category(label) VALUES
    ('电子设备'), ('证件卡片'), ('书籍文具'), ('雨伞水杯'), ('衣物配饰'), ('其他')
ON CONFLICT (label) DO NOTHING;

ALTER TABLE status_event ADD COLUMN reason_text text
    CHECK (reason_text IS NULL OR length(reason_text) BETWEEN 1 AND 200);

-- Development layout for an illustrative campus. Replace with approved public landmarks for deployment.
INSERT INTO campus_area(label, latitude, longitude) VALUES
    ('图书馆', 30.002, 120.002),
    ('教学楼', 30.002, 120.000),
    ('食堂', 30.000, 120.001),
    ('运动场', 30.000, 120.003),
    ('校门服务点', 29.999, 120.000)
ON CONFLICT (label) DO NOTHING;
