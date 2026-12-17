package edu.campus.lostfound.matching;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.matching.CandidatePolicy.Found;
import edu.campus.lostfound.matching.CandidatePolicy.Lost;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class ClaimReportLifecycle {
    private final JdbcClient jdbc;
    private final MatchJobPublisher jobs;

    ClaimReportLifecycle(JdbcClient jdbc, MatchJobPublisher jobs) {
        this.jdbc = jdbc;
        this.jobs = jobs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID ownedCandidate(UUID actor, UUID item, UUID candidate) {
        return jdbc.sql("""
                SELECT r.id FROM match_candidate c JOIN lost_report r ON r.id = c.lost_report_id
                WHERE c.id = :candidate AND c.item_id = :item AND r.owner_id = :actor
                """).param("candidate", candidate).param("item", item).param("actor", actor)
                .query(UUID.class).optional().orElseThrow(() -> new ApiFailure(404, "NOT_FOUND", "匹配线索不存在"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean eligible(UUID item, UUID report) {
        var found = lockFound(item);
        var lost = lockLost(report);
        return found.isPresent() && lost.isPresent()
                && "ACTIVE".equals(CandidatePolicy.evaluate(found.get(), lost.get()).status());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockReports(Collection<UUID> reports) {
        if (!reports.isEmpty()) {
            jdbc.sql("SELECT id FROM lost_report WHERE id IN (:reports) ORDER BY id FOR UPDATE")
                    .param("reports", reports).query(UUID.class).list();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long change(UUID report, String from, String to) {
        long version = jdbc.sql("""
                UPDATE lost_report SET status = :to, version = version + 1, updated_at = clock_timestamp()
                WHERE id = :id AND status = :from RETURNING version
                """).params(Map.of("id", report, "from", from, "to", to)).query(Long.class).optional()
                .orElseThrow(() -> new ApiFailure(409, "STATE_CONFLICT", "寻物登记状态已变化，请刷新后重试"));
        jobs.reportChanged(report, version);
        return version;
    }

    Optional<Found> lockFound(UUID item) {
        return jdbc.sql("""
                SELECT i.publisher_id, i.version, i.category_id, i.area_id, i.found_end_at, i.public_tags,
                       i.status, i.removed_at IS NOT NULL AS removed, coalesce(c.active, false) AS active_category
                FROM found_item i LEFT JOIN campus_category c ON c.id = i.category_id
                WHERE i.id = :id FOR UPDATE OF i
                """).param("id", item)
                .query((rs, row) -> new Found(rs.getObject("publisher_id", UUID.class), rs.getLong("version"),
                        rs.getObject("category_id", Integer.class), rs.getObject("area_id", Integer.class),
                        rs.getObject("found_end_at", OffsetDateTime.class), LostReportRepository.tags(rs, "public_tags"),
                        rs.getString("status"), rs.getBoolean("removed"), rs.getBoolean("active_category"))).optional();
    }

    Optional<Lost> lockLost(UUID report) {
        return jdbc.sql("""
                SELECT owner_id, version, category_id, area_id, lost_start_at, public_tags, status
                FROM lost_report WHERE id = :id FOR UPDATE
                """).param("id", report)
                .query((rs, row) -> new Lost(rs.getObject("owner_id", UUID.class), rs.getLong("version"),
                        rs.getInt("category_id"), rs.getInt("area_id"), rs.getObject("lost_start_at", OffsetDateTime.class),
                        LostReportRepository.tags(rs, "public_tags"), rs.getString("status"))).optional();
    }
}
