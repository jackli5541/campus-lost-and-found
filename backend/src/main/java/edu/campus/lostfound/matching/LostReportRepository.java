package edu.campus.lostfound.matching;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.matching.MatchCursor.Position;
import edu.campus.lostfound.matching.MatchModels.Label;
import edu.campus.lostfound.matching.MatchModels.Receipt;
import edu.campus.lostfound.matching.MatchModels.Report;
import edu.campus.lostfound.matching.MatchModels.ReportFields;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Repository
class LostReportRepository {
    private static final String SUMMARY = """
            r.id, r.version, r.status, r.category_id, r.area_id, r.lost_start_at, r.lost_end_at,
            r.public_tags, r.updated_at, r.map_latitude, r.map_longitude, c.label AS category_label, a.label AS area_label
            """;
    private static final String SOURCE = """
            FROM lost_report r JOIN campus_category c ON c.id = r.category_id
            JOIN campus_area a ON a.id = r.area_id
            """;

    record OwnReport(Report report, byte[] proof, UUID photoId) {}

    private final JdbcClient jdbc;

    LostReportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Report> list(UUID owner, Position position, int limit) {
        return jdbc.sql("SELECT " + SUMMARY + SOURCE + """
                WHERE r.owner_id = :owner
                  AND (CAST(:at AS timestamptz) IS NULL OR (r.updated_at, r.id) < (:at, :id))
                ORDER BY r.updated_at DESC, r.id DESC LIMIT :limit
                """).param("owner", owner)
                .param("at", position == null ? null : position.at())
                .param("id", position == null ? null : position.id())
                .param("limit", limit)
                .query(LostReportRepository::summary).list();
    }

    OwnReport owned(UUID owner, UUID id, boolean lock) {
        String sql = "SELECT " + SUMMARY.stripTrailing() + ", r.private_proof_cipher, r.photo_media_id " + SOURCE
                + " WHERE r.owner_id = :owner AND r.id = :id";
        return jdbc.sql(lock ? sql + " FOR UPDATE OF r" : sql)
                .param("owner", owner).param("id", id)
                .query((rs, row) -> new OwnReport(summary(rs, row), rs.getBytes("private_proof_cipher"),
                        rs.getObject("photo_media_id", UUID.class)))
                .optional().orElseThrow(LostReportRepository::notFound);
    }

    void requireOwner(UUID owner, UUID id) {
        jdbc.sql("SELECT id FROM lost_report WHERE id = :id AND owner_id = :owner")
                .param("id", id).param("owner", owner).query(UUID.class).optional()
                .orElseThrow(LostReportRepository::notFound);
    }

    Receipt insert(UUID id, UUID owner, ReportFields input, byte[] proof, UUID photoId) {
        return fields("""
                INSERT INTO lost_report(id, owner_id, category_id, area_id, lost_start_at, lost_end_at,
                                        public_tags, private_proof_cipher, photo_media_id, map_latitude, map_longitude)
                VALUES (:id, :owner, :category, :area, :start, :end, :tags, :proof, :photo, :latitude, :longitude)
                RETURNING id, version, status
                """, id, input, proof, photoId).param("owner", owner).query(Receipt.class).single();
    }

    Receipt update(UUID id, ReportFields input, byte[] proof, UUID photoId) {
        return fields("""
                UPDATE lost_report SET category_id = :category, area_id = :area, lost_start_at = :start,
                    lost_end_at = :end, public_tags = :tags, private_proof_cipher = :proof, photo_media_id = :photo, map_latitude = :latitude, map_longitude = :longitude,
                    version = version + 1, updated_at = clock_timestamp()
                WHERE id = :id
                RETURNING id, version, status
                """, id, input, proof, photoId).query(Receipt.class).single();
    }

    Receipt close(UUID id) {
        return jdbc.sql("""
                UPDATE lost_report SET status = 'CLOSED', version = version + 1, updated_at = clock_timestamp()
                WHERE id = :id
                RETURNING id, version, status
                """).param("id", id).query(Receipt.class).single();
    }

    boolean hasActiveClaim(UUID id) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM claim WHERE lost_report_id = :id AND status IN ('PENDING','HANDOVER'))
                """).param("id", id).query(Boolean.class).single();
    }

    void requireSelectable(int category, int area, Report previous) {
        if ((previous == null || previous.category().id() != category) && jdbc.sql("""
                SELECT id FROM campus_category WHERE id = :id AND active FOR SHARE
                """).param("id", category).query(Integer.class).optional().isEmpty()) {
            throw ApiFailure.validation("所选类别不可用，请重新选择");
        }
        if ((previous == null || previous.area().id() != area) && jdbc.sql("""
                SELECT id FROM campus_area WHERE id = :id AND active FOR SHARE
                """).param("id", area).query(Integer.class).optional().isEmpty()) {
            throw ApiFailure.validation("所选校园区域不可用，请重新选择");
        }
    }

    private JdbcClient.StatementSpec fields(String sql, UUID id, ReportFields input, byte[] proof, UUID photoId) {
        return jdbc.sql(sql).param("id", id).param("category", input.categoryId()).param("area", input.areaId())
                .param("start", input.lostStartAt()).param("end", input.lostEndAt())
                .param("tags", input.publicTags().toArray(String[]::new)).param("proof", proof).param("photo", photoId).param("latitude", input.latitude()).param("longitude", input.longitude());
    }

    static List<String> tags(ResultSet rs, String field) throws SQLException {
        return Arrays.asList((String[]) rs.getArray(field).getArray());
    }

    private static Report summary(ResultSet rs, int row) throws SQLException {
        return new Report(rs.getObject("id", UUID.class), rs.getString("version"), rs.getString("status"),
                new Label(rs.getInt("category_id"), rs.getString("category_label")),
                new Label(rs.getInt("area_id"), rs.getString("area_label")),
                rs.getObject("lost_start_at", OffsetDateTime.class), rs.getObject("lost_end_at", OffsetDateTime.class),
                tags(rs, "public_tags"), rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("map_latitude", Double.class), rs.getObject("map_longitude", Double.class));
    }

    static ApiFailure notFound() {
        return new ApiFailure(404, "NOT_FOUND", "找不到这条寻物登记");
    }
}
