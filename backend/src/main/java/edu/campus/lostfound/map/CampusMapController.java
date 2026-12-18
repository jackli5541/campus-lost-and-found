package edu.campus.lostfound.map;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.common.MapCoordinates;
import edu.campus.lostfound.media.MediaService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/map")
class CampusMapController {
    private static final int LIMIT = 200;
    private final JdbcClient jdbc;
    CampusMapController(JdbcClient jdbc) { this.jdbc = jdbc; }

    record Point(UUID id, String type, String title, String text, double latitude, double longitude,
                 String href, String image, Integer categoryId, OffsetDateTime publishedAt, String area,
                 String publisher, List<String> tags, LocalDate lostFromDate, LocalDate lostToDate) {}
    record Result(List<Point> points, boolean truncated) {}

    @GetMapping("/points")
    ApiResponses.Success<Result> points(@RequestParam double south, @RequestParam double north,
            @RequestParam double west, @RequestParam double east,
            @RequestParam(defaultValue = "") String q, @RequestParam(required = false) Integer categoryId,
            @RequestParam(defaultValue = "all") String type, HttpServletRequest request) {
        MapCoordinates.validate(south, west);
        MapCoordinates.validate(north, east);
        if (south >= north || west >= east || q.codePointCount(0, q.length()) > 100 || q.indexOf(0) >= 0
                || categoryId != null && (categoryId < 1 || categoryId > Short.MAX_VALUE)
                || !List.of("all", "found", "lost").contains(type))
            throw ApiFailure.validation("地图查询条件无效");
        String pattern = q.isBlank() ? null : "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var rows = jdbc.sql("""
                SELECT * FROM (
                  SELECT i.id, 'found' AS type, i.name AS title, i.description AS text, i.map_latitude AS latitude,
                      i.map_longitude AS longitude, i.cover_media_id, i.category_id, i.published_at, a.label AS area,
                      u.nickname AS publisher, i.public_tags AS tags, NULL::date AS lost_from, NULL::date AS lost_to
                  FROM found_item i JOIN app_user u ON u.id = i.publisher_id
                  LEFT JOIN campus_area a ON a.id = i.area_id LEFT JOIN campus_category c ON c.id = i.category_id
                  WHERE :type <> 'lost' AND i.status = 'OPEN' AND i.removed_at IS NULL
                    AND i.map_latitude BETWEEN :south AND :north AND i.map_longitude BETWEEN :west AND :east
                    AND (CAST(:category AS smallint) IS NULL OR i.category_id = :category)
                    AND (CAST(:pattern AS text) IS NULL OR concat_ws(' ', i.name, i.description, a.label, c.label,
                         array_to_string(i.public_tags, ' ')) ILIKE :pattern)
                  UNION ALL
                  SELECT n.id, 'lost', n.title, n.description, r.map_latitude, r.map_longitude, r.photo_media_id,
                      r.category_id, n.published_at, a.label, u.nickname, r.public_tags,
                      (r.lost_start_at AT TIME ZONE 'Asia/Shanghai')::date,
                      (r.lost_end_at AT TIME ZONE 'Asia/Shanghai')::date
                  FROM lost_notice n JOIN lost_report r ON r.id = n.report_id
                  JOIN app_user u ON u.id = r.owner_id JOIN campus_area a ON a.id = r.area_id
                  JOIN campus_category c ON c.id = r.category_id
                  WHERE :type <> 'found' AND n.active AND r.status = 'OPEN'
                    AND r.map_latitude BETWEEN :south AND :north AND r.map_longitude BETWEEN :west AND :east
                    AND (CAST(:category AS smallint) IS NULL OR r.category_id = :category)
                    AND (CAST(:pattern AS text) IS NULL OR concat_ws(' ', n.title, n.description, a.label, c.label,
                         array_to_string(r.public_tags, ' ')) ILIKE :pattern)
                ) points ORDER BY published_at DESC, id DESC, type LIMIT :limit
                """).param("type", type).param("south", south).param("north", north).param("west", west).param("east", east)
                .param("category", categoryId).param("pattern", pattern).param("limit", LIMIT + 1)
                .query((rs, row) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    String kind = rs.getString("type");
                    UUID cover = rs.getObject("cover_media_id", UUID.class);
                    var tags = rs.getArray("tags");
                    List<String> publicTags;
                    try { publicTags = List.of((String[]) tags.getArray()); } finally { tags.free(); }
                    return new Point(id, kind, rs.getString("title"), rs.getString("text"),
                            rs.getDouble("latitude"), rs.getDouble("longitude"),
                            (kind.equals("found") ? "/items/" : "/notices/") + id,
                            cover == null ? null : MediaService.contentUrl(cover),
                            rs.getObject("category_id", Integer.class), rs.getObject("published_at", OffsetDateTime.class),
                            rs.getString("area"), rs.getString("publisher"), publicTags,
                            rs.getObject("lost_from", LocalDate.class), rs.getObject("lost_to", LocalDate.class));
                }).list();
        return ApiResponses.success(request, new Result(rows.subList(0, Math.min(LIMIT, rows.size())), rows.size() > LIMIT));
    }
}
