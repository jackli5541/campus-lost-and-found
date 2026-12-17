package edu.campus.lostfound.common;

public final class MapCoordinates {
    private MapCoordinates() {}
    public static void require(Double latitude, Double longitude) {
        if (latitude == null || longitude == null) throw ApiFailure.validation("请在地图上标记位置");
        validate(latitude, longitude);
    }
    public static void validate(Double latitude, Double longitude) {
        if (latitude == null && longitude == null) return;
        if (latitude == null || longitude == null || !Double.isFinite(latitude) || !Double.isFinite(longitude)
                || Math.abs(latitude) > 90 || Math.abs(longitude) > 180)
            throw ApiFailure.validation("地图标记坐标无效");
    }
}
