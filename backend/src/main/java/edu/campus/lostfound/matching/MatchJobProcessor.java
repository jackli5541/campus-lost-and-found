package edu.campus.lostfound.matching;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.matching.MatchJobQueue.Job;
import edu.campus.lostfound.matching.MatchModels.Evaluation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

@Component
class MatchJobProcessor {
    private static final Logger LOGGER = LoggerFactory.getLogger(MatchJobProcessor.class);
    private static final int PAIR_BATCH = 100;
    private static final int JOBS_PER_TICK = 10;

    private final JdbcClient jdbc;
    private final MatchJobQueue queue;
    private final ClaimReportLifecycle lifecycle;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final boolean workerEnabled;

    MatchJobProcessor(JdbcClient jdbc, MatchJobQueue queue, ClaimReportLifecycle lifecycle,
                      TransactionTemplate transactions, ObjectMapper json,
                      @Value("${app.match-worker-enabled}") boolean workerEnabled) {
        this.jdbc = jdbc;
        this.queue = queue;
        this.lifecycle = lifecycle;
        this.transactions = transactions;
        this.json = json;
        this.workerEnabled = workerEnabled;
    }

    @Scheduled(fixedDelayString = "${app.match-job-delay-ms:2000}")
    void processAvailable() {
        if (!workerEnabled) {
            return;
        }
        int exhausted = queue.failExhaustedLeases();
        if (exhausted > 0) {
            LOGGER.warn("Matching jobs failed code=LEASE_EXPIRED count={}", exhausted);
        }
        for (int count = 0; count < JOBS_PER_TICK; count++) {
            var job = queue.claim();
            if (job.isEmpty()) {
                return;
            }
            process(job.get());
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void observeBacklog() {
        var backlog = queue.backlog();
        LOGGER.info("Matching queue workerEnabled={} pending={} oldestWaitSeconds={} failed={}",
                workerEnabled, backlog.pending(), backlog.oldestWaitSeconds(), backlog.failed());
    }

    private void process(Job job) {
        boolean forItem = job.kind().equals("ITEM");
        UUID after = null;
        try {
            while (true) {
                List<UUID> batch = oppositeSubjects(job, after, forItem);
                for (UUID opposite : batch) {
                    UUID item = forItem ? job.subject() : opposite;
                    UUID report = forItem ? opposite : job.subject();
                    if (!Boolean.TRUE.equals(transactions.execute(status -> project(job, item, report)))) {
                        return;
                    }
                }
                if (batch.size() < PAIR_BATCH) {
                    queue.complete(job);
                    return;
                }
                after = batch.getLast();
            }
        } catch (RuntimeException failure) {
            boolean scheduled = queue.retry(job);
            LOGGER.warn("Matching job {} attempt {} failed with {} (lease updated: {})",
                    job.id(), job.attempt(), failure.getClass().getSimpleName(), scheduled);
        }
    }

    private List<UUID> oppositeSubjects(Job job, UUID after, boolean forItem) {
        String source = forItem ? """
                    SELECT r.id FROM found_item i JOIN lost_report r ON r.category_id = i.category_id
                    WHERE i.id = :id AND i.removed_at IS NULL AND i.status IN ('OPEN', 'HANDOVER')
                      AND r.status IN ('OPEN', 'VERIFYING')
                    UNION
                    SELECT lost_report_id FROM match_candidate WHERE item_id = :id
                """ : """
                    SELECT i.id FROM lost_report r JOIN found_item i ON i.category_id = r.category_id
                    WHERE r.id = :id AND r.status IN ('OPEN', 'VERIFYING') AND i.removed_at IS NULL
                      AND i.status IN ('OPEN', 'HANDOVER')
                    UNION
                    SELECT item_id FROM match_candidate WHERE lost_report_id = :id
                """;
        return jdbc.sql("""
                SELECT id FROM (%s) AS subjects
                WHERE CAST(:after AS uuid) IS NULL OR id > :after ORDER BY id LIMIT :limit
                """.formatted(source)).param("id", job.subject()).param("after", after).param("limit", PAIR_BATCH)
                .query(UUID.class).list();
    }

    private boolean project(Job job, UUID itemId, UUID reportId) {
        var item = lifecycle.lockFound(itemId);
        var report = lifecycle.lockLost(reportId);
        if (!queue.renew(job)) {
            return false;
        }
        if (item.isPresent() && report.isPresent()) {
            var found = item.get();
            var lost = report.get();
            var evaluation = CandidatePolicy.evaluate(found, lost);
            save(itemId, reportId, found.version(), lost.version(), evaluation);
        }
        return true;
    }

    private void save(UUID item, UUID report, long itemVersion, long reportVersion, Evaluation match) {
        jdbc.sql("""
                INSERT INTO match_candidate AS current
                    (item_id, lost_report_id, item_version, report_version, status, reason, score, invalid_code)
                SELECT :item, :report, :itemVersion, :reportVersion, :status, CAST(:reason AS jsonb), :score, :code
                WHERE :status = 'ACTIVE' OR EXISTS (
                    SELECT 1 FROM match_candidate WHERE item_id = :item AND lost_report_id = :report
                )
                ON CONFLICT (lost_report_id, item_id) DO UPDATE SET status = excluded.status,
                    reason = excluded.reason, score = excluded.score, item_version = excluded.item_version,
                    report_version = excluded.report_version, invalid_code = excluded.invalid_code,
                    updated_at = clock_timestamp()
                WHERE (current.status, current.reason, current.score, current.item_version, current.report_version,
                       current.invalid_code) IS DISTINCT FROM
                      (excluded.status, excluded.reason, excluded.score, excluded.item_version, excluded.report_version,
                       excluded.invalid_code)
                """).param("item", item).param("report", report).param("itemVersion", itemVersion)
                .param("reportVersion", reportVersion).param("status", match.status()).param("reason", reason(match))
                .param("score", match.score()).param("code", match.invalidCode()).update();
    }

    private String reason(Evaluation match) {
        try {
            return json.writeValueAsString(match.reason());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not encode matching reason", exception);
        }
    }
}
