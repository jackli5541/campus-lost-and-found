package edu.campus.lostfound.matching;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.common.PublicText;
import edu.campus.lostfound.common.SearchTerms;
import edu.campus.lostfound.matching.MatchCursor.Position;
import edu.campus.lostfound.matching.MatchModels.Label;
import edu.campus.lostfound.matching.MatchModels.Page;
import edu.campus.lostfound.media.MediaService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
class LostNoticeService {
    record Input(String title, String description) {}
    record OwnerNotice(UUID id, String title, String description, boolean active, boolean visible,
                       OffsetDateTime publishedAt, OffsetDateTime updatedAt) {}
    record Management(OwnerNotice notice) {}
    record Publisher(UUID id, String nickname) {}
    record PublicNotice(UUID id, String title, String description, Label category, Label area,
                        LocalDate lostFromDate, LocalDate lostToDate, List<String> publicTags,
                        Publisher publisher, OffsetDateTime publishedAt, Double latitude, Double longitude, String photoUrl) {}

    private static final String PUBLIC_SELECT = """
            SELECT n.id, n.title, n.description, n.published_at, r.category_id, c.label AS category_label,
                r.area_id, a.label AS area_label, r.public_tags, r.map_latitude, r.map_longitude, r.photo_media_id,
                (r.lost_start_at AT TIME ZONE 'Asia/Shanghai')::date AS lost_from_date,
                (r.lost_end_at AT TIME ZONE 'Asia/Shanghai')::date AS lost_to_date,
                u.id AS publisher_id, u.nickname
            FROM lost_notice n
            JOIN lost_report r ON r.id = n.report_id
            JOIN campus_category c ON c.id = r.category_id
            JOIN campus_area a ON a.id = r.area_id
            JOIN app_user u ON u.id = r.owner_id
            WHERE n.active AND r.status = 'OPEN'
            """;

    private final JdbcClient jdbc;
    private final LostReportRepository reports;

    LostNoticeService(JdbcClient jdbc, LostReportRepository reports) {
        this.jdbc = jdbc;
        this.reports = reports;
    }

    Page<PublicNotice> list(String rawQuery, Integer categoryId, Integer areaId, String cursor, int limit) {
        String q = rawQuery == null ? "" : rawQuery.strip();
        if (q.codePointCount(0, q.length()) > 100 || q.indexOf(0) >= 0
                || categoryId != null && (categoryId < 1 || categoryId > Short.MAX_VALUE)
                || areaId != null && (areaId < 1 || areaId > Short.MAX_VALUE))
            throw ApiFailure.validation("搜索条件无效");
        String scope = "notices:" + UUID.nameUUIDFromBytes((q + "\n" + categoryId + "\n" + areaId).getBytes(StandardCharsets.UTF_8));
        var position = MatchCursor.decode(cursor, scope);
        String pattern = q.isEmpty() ? null : "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String candidate = SearchTerms.candidate(q);
        boolean indexed = pattern != null && !candidate.isEmpty();
        String candidatePattern = candidate.isEmpty() ? null : "%" + candidate.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<PublicNotice> rows;
        if (indexed) {
            rows = listRows(candidate, candidatePattern, pattern, categoryId, areaId, position, limit, true, false);
            if (rows.size() < MatchCursor.fetchSize(limit))
                rows = listRows(candidate, candidatePattern, pattern, categoryId, areaId, position, limit, false, true);
        } else rows = listRows(candidate, candidatePattern, pattern, categoryId, areaId, position, limit, false, false);
        return MatchCursor.page(rows, limit, scope,
                n -> new Position(0, n.publishedAt(), n.id(), n.id()), n -> n);
    }

    private List<PublicNotice> listRows(String q, String candidatePattern, String pattern, Integer categoryId, Integer areaId,
                                       Position position, int limit, boolean recentOnly, boolean indexed) {
        var sql = new StringBuilder(PUBLIC_SELECT);
        if (categoryId != null) sql.append(" AND r.category_id = :category");
        if (areaId != null) sql.append(" AND r.area_id = :area");
        if (recentOnly) {
            sql.append(" AND n.id IN (SELECT x.id FROM lost_notice x WHERE x.active");
            if (position != null) sql.append(" AND (x.published_at, x.id) < (:at, :id)");
            sql.append(" ORDER BY x.published_at DESC, x.id DESC LIMIT 200)");
        }
        if (indexed) sql.append("\n").append("""
                AND n.id IN (
                    SELECT x.id FROM lost_notice x WHERE x.active
                        AND campus_search_grams(x.title || ' ' || x.description) @> campus_search_grams(:query)
                    UNION ALL
                    SELECT x.id FROM lost_report y JOIN lost_notice x ON x.report_id = y.id
                        WHERE x.active AND y.status = 'OPEN'
                          AND campus_search_grams(campus_tags_text(y.public_tags)) @> campus_search_grams(:query)
                    UNION ALL
                    SELECT x.id FROM lost_report y JOIN lost_notice x ON x.report_id = y.id
                        JOIN campus_category z ON z.id = y.category_id JOIN campus_area w ON w.id = y.area_id
                        WHERE x.active AND y.status = 'OPEN'
                          AND (z.label ILIKE :candidatePattern OR w.label ILIKE :candidatePattern)
                )
                """);
        if (pattern != null) sql.append("\n").append("""
                AND (n.title || ' ' || n.description || ' ' ||
                    c.label || ' ' || a.label || ' ' || array_to_string(r.public_tags, ' ')) ILIKE :pattern
                """);
        if (position != null) sql.append(" AND (n.published_at, n.id) < (:at, :id)");
        sql.append(" ORDER BY n.published_at DESC, n.id DESC LIMIT :limit");
        var statement = jdbc.sql(sql.toString()).param("limit", MatchCursor.fetchSize(limit));
        if (categoryId != null) statement.param("category", categoryId);
        if (areaId != null) statement.param("area", areaId);
        if (indexed) statement.param("query", q).param("candidatePattern", candidatePattern);
        if (pattern != null) statement.param("pattern", pattern);
        if (position != null) statement.param("at", position.at()).param("id", position.id());
        return statement.query(LostNoticeService::publicView).list();
    }

    PublicNotice detail(UUID id) {
        return jdbc.sql(PUBLIC_SELECT + " AND n.id = :id").param("id", id)
                .query(LostNoticeService::publicView).optional()
                .orElseThrow(() -> new ApiFailure(404, "NOT_FOUND", "这条寻物启事已不可见"));
    }

    Management manage(UUID actor, UUID reportId) {
        reports.requireOwner(actor, reportId);
        return management(reportId);
    }

    @Transactional
    Management publish(UUID actor, UUID reportId, Input input) {
        var report = reports.owned(actor, reportId, true).report();
        if (!"OPEN".equals(report.status()))
            throw new ApiFailure(409, "REPORT_NOT_OPEN", "只有正在寻物的登记可以发布启事");
        if (input == null) throw ApiFailure.validation("请填写公开启事");
        String title = PublicText.validate(input.title(), "启事标题", 2, 80);
        String description = PublicText.validate(input.description(), "公开说明", 5, 500);
        jdbc.sql("""
                INSERT INTO lost_notice(report_id, title, description) VALUES (:report, :title, :description)
                ON CONFLICT(report_id) DO UPDATE SET
                    title = EXCLUDED.title, description = EXCLUDED.description, active = true,
                    published_at = CASE WHEN lost_notice.active THEN lost_notice.published_at ELSE clock_timestamp() END,
                    updated_at = clock_timestamp()
                WHERE NOT lost_notice.active OR (lost_notice.title, lost_notice.description)
                    IS DISTINCT FROM (EXCLUDED.title, EXCLUDED.description)
                """).param("report", reportId).param("title", title).param("description", description).update();
        return management(reportId);
    }

    @Transactional
    Management withdraw(UUID actor, UUID reportId) {
        reports.owned(actor, reportId, true);
        jdbc.sql("UPDATE lost_notice SET active = false, updated_at = clock_timestamp() WHERE report_id = :report AND active")
                .param("report", reportId).update();
        return management(reportId);
    }

    private Management management(UUID reportId) {
        return new Management(jdbc.sql("""
                SELECT n.id, n.title, n.description, n.active, n.published_at, n.updated_at,
                    n.active AND r.status = 'OPEN' AS visible
                FROM lost_notice n JOIN lost_report r ON r.id = n.report_id
                WHERE n.report_id = :report
                """).param("report", reportId).query((rs, row) -> new OwnerNotice(
                rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("description"),
                rs.getBoolean("active"), rs.getBoolean("visible"), rs.getObject("published_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class))).optional().orElse(null));
    }

    private static PublicNotice publicView(ResultSet rs, int row) throws SQLException {
        UUID photo = rs.getObject("photo_media_id", UUID.class);
        return new PublicNotice(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("description"),
                new Label(rs.getInt("category_id"), rs.getString("category_label")),
                new Label(rs.getInt("area_id"), rs.getString("area_label")),
                rs.getObject("lost_from_date", LocalDate.class), rs.getObject("lost_to_date", LocalDate.class),
                LostReportRepository.tags(rs, "public_tags"),
                new Publisher(rs.getObject("publisher_id", UUID.class), rs.getString("nickname")),
                rs.getObject("published_at", OffsetDateTime.class), rs.getObject("map_latitude", Double.class),
                rs.getObject("map_longitude", Double.class), photo == null ? null : MediaService.contentUrl(photo));
    }
}
