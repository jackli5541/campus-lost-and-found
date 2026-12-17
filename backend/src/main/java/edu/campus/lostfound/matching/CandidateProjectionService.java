package edu.campus.lostfound.matching;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.matching.MatchCursor.Position;
import edu.campus.lostfound.matching.MatchModels.Candidate;
import edu.campus.lostfound.matching.MatchModels.Feedback;
import edu.campus.lostfound.matching.MatchModels.LostSummary;
import edu.campus.lostfound.matching.MatchModels.Page;
import edu.campus.lostfound.matching.MatchModels.PublicItem;
import edu.campus.lostfound.matching.MatchModels.Reason;
import edu.campus.lostfound.media.MediaService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Service
class CandidateProjectionService {
    private static final ZoneId CAMPUS_TIME = ZoneId.of("Asia/Shanghai");
    private static final String VIEW = """
            SELECT c.id, c.score, c.reason::text AS reason, c.invalid_code, i.id AS item_id,
                   i.name, i.description, i.cover_media_id, i.status AS item_status, i.published_at,
                   ia.label AS item_area, ra.label AS report_area, r.lost_start_at, r.lost_end_at,
                   CASE
                       WHEN i.removed_at IS NOT NULL THEN 'ITEM_REMOVED'
                       WHEN i.status = 'CLAIMED' OR r.status IN ('FOUND', 'CLOSED') THEN 'NO_LONGER_OPEN'
                       WHEN NOT coalesce(category.active, false) OR i.category_id IS DISTINCT FROM r.category_id
                           THEN 'CRITERIA_CHANGED'
                       WHEN i.status = 'HANDOVER' OR r.status = 'VERIFYING' THEN 'IN_VERIFICATION'
                       WHEN c.item_version <> i.version OR c.report_version <> r.version THEN 'REFRESHING'
                       WHEN c.status = 'ACTIVE' THEN NULL
                       ELSE coalesce(c.invalid_code, 'CRITERIA_CHANGED')
                   END AS blocked,
                   (c.item_version = i.version AND c.report_version = r.version) AS fresh,
                   CASE WHEN r.owner_id = :actor THEN 'SEEKER' ELSE 'FINDER' END AS perspective,
                   f.read_at, f.ignored_at
            FROM match_candidate c JOIN found_item i ON i.id = c.item_id
            JOIN lost_report r ON r.id = c.lost_report_id
            LEFT JOIN campus_category category ON category.id = i.category_id
            LEFT JOIN campus_area ia ON ia.id = i.area_id
            JOIN campus_area ra ON ra.id = r.area_id
            LEFT JOIN match_feedback f ON f.candidate_id = c.id
                AND f.perspective = CASE WHEN r.owner_id = :actor THEN 'SEEKER' ELSE 'FINDER' END
            """;

    private enum Perspective {
        SEEKER, FINDER
    }

    private enum Filter {
        NEW, READ, IGNORED, UNAVAILABLE
    }

    private record CandidateRow(Candidate view, Position position) {}
    private record Pair(UUID report) {}
    private record VisibleFeedback(String perspective, String blocked) {}

    private final JdbcClient jdbc;
    private final LostReportRepository reports;
    private final ObjectMapper json;

    CandidateProjectionService(JdbcClient jdbc, LostReportRepository reports, ObjectMapper json) {
        this.jdbc = jdbc;
        this.reports = reports;
        this.json = json;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<Candidate> forReport(UUID actor, UUID report, String filter, String cursor, int limit) {
        reports.requireOwner(actor, report);
        return list(actor, report, Perspective.SEEKER, filter, cursor, limit);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<Candidate> forItem(UUID actor, UUID item, String filter, String cursor, int limit) {
        jdbc.sql("SELECT id FROM found_item WHERE id = :id AND publisher_id = :actor")
                .param("id", item).param("actor", actor).query(UUID.class).optional()
                .orElseThrow(() -> new ApiFailure(404, "NOT_FOUND", "找不到这条拾获物信息"));
        return list(actor, item, Perspective.FINDER, filter, cursor, limit);
    }

    @Transactional
    Feedback feedback(UUID actor, UUID id, String action) {
        var pair = jdbc.sql("""
                SELECT r.id AS report FROM match_candidate c
                JOIN found_item i ON i.id = c.item_id JOIN lost_report r ON r.id = c.lost_report_id
                WHERE c.id = :id AND :actor IN (i.publisher_id, r.owner_id)
                FOR UPDATE OF i
                """).param("id", id).param("actor", actor)
                .query((rs, row) -> new Pair(rs.getObject("report", UUID.class)))
                .optional().orElseThrow(CandidateProjectionService::candidateNotFound);
        jdbc.sql("SELECT id FROM lost_report WHERE id = :id FOR UPDATE").param("id", pair.report())
                .query(UUID.class).single();
        var current = jdbc.sql("""
                SELECT perspective, blocked FROM (%s WHERE c.id = :id) v
                """.formatted(VIEW)).param("actor", actor).param("id", id)
                .query((rs, row) -> new VisibleFeedback(rs.getString("perspective"), rs.getString("blocked"))).single();
        if (action == null || !switch (action) {
            case "MARK_READ", "IGNORE", "RESTORE" -> true;
            default -> false;
        }) {
            throw ApiFailure.validation("线索操作无效");
        }
        if (action.equals("RESTORE") && current.blocked() != null) {
            throw new ApiFailure(409, "STATE_CONFLICT", "线索当前不可恢复");
        }
        return jdbc.sql("""
                INSERT INTO match_feedback AS feedback(candidate_id, perspective, read_at, ignored_at)
                VALUES (:id, :perspective,
                        CASE WHEN :action = 'MARK_READ' THEN clock_timestamp() END,
                        CASE WHEN :action = 'IGNORE' THEN clock_timestamp() END)
                ON CONFLICT (candidate_id, perspective) DO UPDATE SET
                    read_at = coalesce(feedback.read_at, excluded.read_at),
                    ignored_at = CASE WHEN :action = 'RESTORE' THEN NULL
                                      ELSE coalesce(feedback.ignored_at, excluded.ignored_at) END
                RETURNING read_at, ignored_at
                """).param("id", id).param("perspective", current.perspective()).param("action", action)
                .query(Feedback.class).single();
    }

    private Page<Candidate> list(UUID actor, UUID subject, Perspective perspective, String rawFilter, String cursor,
                                 int limit) {
        Filter filter = filter(rawFilter);
        String scope = actor + ":" + subject + ":" + perspective + ":" + filter;
        Position position = MatchCursor.decode(cursor, scope);
        String visibility = perspective == Perspective.SEEKER
                ? " WHERE r.id = :subject AND r.owner_id = :actor"
                : " WHERE i.id = :subject AND i.publisher_id = :actor";
        String filterSql = switch (filter) {
            case NEW -> "blocked IS NULL AND read_at IS NULL AND ignored_at IS NULL";
            case READ -> "blocked IS NULL AND read_at IS NOT NULL AND ignored_at IS NULL";
            case IGNORED -> "ignored_at IS NOT NULL";
            case UNAVAILABLE -> "blocked IS NOT NULL AND blocked <> 'REFRESHING'";
        };
        var rows = jdbc.sql("""
                SELECT * FROM (%s %s) v WHERE %s
                  AND (CAST(:at AS timestamptz) IS NULL OR (score, published_at, item_id, id)
                       < (:score, :at, :item, :candidate))
                ORDER BY score DESC, published_at DESC, item_id DESC, id DESC
                LIMIT :limit
                """.formatted(VIEW, visibility, filterSql)).param("actor", actor).param("subject", subject)
                .param("at", position == null ? null : position.at())
                .param("score", position == null ? null : position.score())
                .param("item", position == null ? null : position.id())
                .param("candidate", position == null ? null : position.tie())
                .param("limit", MatchCursor.fetchSize(limit))
                .query((rs, row) -> candidate(rs, perspective)).list();
        return MatchCursor.page(rows, limit, scope, CandidateRow::position, CandidateRow::view);
    }

    private CandidateRow candidate(ResultSet rs, Perspective perspective) throws SQLException {
        UUID itemId = rs.getObject("item_id", UUID.class);
        UUID candidateId = rs.getObject("id", UUID.class);
        OffsetDateTime publishedAt = rs.getObject("published_at", OffsetDateTime.class);
        String blocked = rs.getString("blocked");
        boolean active = blocked == null;
        boolean paused = "IN_VERIFICATION".equals(blocked) || "REFRESHING".equals(blocked);
        boolean detailsVisible = (active || "IN_VERIFICATION".equals(blocked)) && rs.getBoolean("fresh");
        Reason reason = detailsVisible ? parseReason(rs.getString("reason")) : null;
        PublicItem item = null;
        LostSummary loss = null;
        if (detailsVisible && perspective == Perspective.SEEKER) {
            item = new PublicItem(itemId, rs.getString("name"), rs.getString("description"),
                    MediaService.contentUrl(rs.getObject("cover_media_id", UUID.class)), rs.getString("item_status"),
                    rs.getString("item_area"), publishedAt);
        } else if (detailsVisible) {
            loss = new LostSummary(reason.areaMatched() ? rs.getString("report_area") : null,
                    campusDate(rs.getObject("lost_start_at", OffsetDateTime.class)),
                    campusDate(rs.getObject("lost_end_at", OffsetDateTime.class)),
                    reason.matchedTags());
        }
        int score = rs.getInt("score");
        var feedback = new Feedback(rs.getObject("read_at", OffsetDateTime.class),
                rs.getObject("ignored_at", OffsetDateTime.class));
        var view = new Candidate(candidateId, active ? "ACTIVE" : paused ? "PAUSED" : "INVALID",
                active && perspective == Perspective.SEEKER && feedback.ignoredAt() == null,
                detailsVisible ? score : 0, reason, blocked, feedback.readAt(), feedback.ignoredAt(), item, loss);
        return new CandidateRow(view, new Position(score, publishedAt, itemId, candidateId));
    }

    private static LocalDate campusDate(OffsetDateTime value) {
        return value == null ? null : value.atZoneSameInstant(CAMPUS_TIME).toLocalDate();
    }

    private Reason parseReason(String raw) {
        try {
            return json.readValue(raw, Reason.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid matching reason");
        }
    }

    private static Filter filter(String raw) {
        if (raw == null) {
            return Filter.NEW;
        }
        try {
            return Filter.valueOf(raw);
        } catch (IllegalArgumentException exception) {
            throw ApiFailure.validation("线索筛选条件无效");
        }
    }

    private static ApiFailure candidateNotFound() {
        return new ApiFailure(404, "NOT_FOUND", "找不到这条线索");
    }
}
