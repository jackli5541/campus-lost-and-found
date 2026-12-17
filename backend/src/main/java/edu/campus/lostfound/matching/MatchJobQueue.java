package edu.campus.lostfound.matching;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Repository
class MatchJobQueue {
    record Job(long id, String kind, UUID subject, UUID token, int attempt) {}
    record Backlog(long pending, long failed, long oldestWaitSeconds) {}

    private static final int MAX_ATTEMPTS = 5;
    private static final int LEASE_SECONDS = 60;
    private final JdbcClient jdbc;

    MatchJobQueue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    int failExhaustedLeases() {
        return jdbc.sql("""
                WITH expired AS (
                    SELECT id FROM match_job WHERE status = 'LEASED' AND lease_until <= clock_timestamp()
                      AND attempts >= :max
                    ORDER BY lease_until, id LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE match_job j SET status = 'FAILED', last_error_code = 'LEASE_EXPIRED',
                    lease_until = NULL, lease_token = NULL FROM expired WHERE j.id = expired.id
                """).param("max", MAX_ATTEMPTS).update();
    }

    Optional<Job> claim() {
        return jdbc.sql("""
                WITH ready AS (
                    SELECT id FROM match_job WHERE attempts < :max AND (
                        (status = 'READY' AND available_at <= clock_timestamp()) OR
                        (status = 'LEASED' AND lease_until <= clock_timestamp())
                    )
                    ORDER BY available_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE match_job j SET status = 'LEASED', attempts = attempts + 1,
                    lease_token = gen_random_uuid(), lease_until = clock_timestamp() + :seconds * interval '1 second'
                FROM ready WHERE j.id = ready.id
                RETURNING j.id, j.subject_kind, j.subject_id, j.lease_token, j.attempts
                """).param("max", MAX_ATTEMPTS).param("seconds", LEASE_SECONDS)
                .query((rs, row) -> new Job(rs.getLong("id"), rs.getString("subject_kind"),
                        rs.getObject("subject_id", UUID.class), rs.getObject("lease_token", UUID.class),
                        rs.getInt("attempts"))).optional();
    }

    boolean renew(Job job) {
        return owned("""
                UPDATE match_job SET lease_until = clock_timestamp() + :seconds * interval '1 second'
                """, job).param("seconds", LEASE_SECONDS).update() == 1;
    }

    void complete(Job job) {
        owned("""
                UPDATE match_job SET status = 'DONE', lease_until = NULL, lease_token = NULL, last_error_code = NULL
                """, job).update();
    }

    boolean retry(Job job) {
        boolean exhausted = job.attempt() >= MAX_ATTEMPTS;
        int delay = (5 << (job.attempt() - 1)) + ThreadLocalRandom.current().nextInt(5);
        return owned("""
                UPDATE match_job SET status = :status, lease_until = NULL, lease_token = NULL,
                    last_error_code = 'MATCH_PROCESSING_FAILED',
                    available_at = clock_timestamp() + :delay * interval '1 second'
                """, job).param("status", exhausted ? "FAILED" : "READY").param("delay", delay).update() == 1;
    }

    private JdbcClient.StatementSpec owned(String command, Job job) {
        return jdbc.sql(command + """
                WHERE id = :id AND lease_token = :token AND status = 'LEASED' AND lease_until > clock_timestamp()
                """).param("id", job.id()).param("token", job.token());
    }

    Backlog backlog() {
        return jdbc.sql("""
                WITH waiting AS (
                    SELECT available_at AS due FROM match_job WHERE status = 'READY' AND available_at <= now()
                    UNION ALL
                    SELECT lease_until AS due FROM match_job WHERE status = 'LEASED' AND lease_until <= now()
                )
                SELECT count(*) AS pending, (SELECT count(*) FROM match_job WHERE status = 'FAILED') AS failed,
                    COALESCE(floor(EXTRACT(EPOCH FROM now() - min(due))), 0) AS oldest_wait_seconds
                FROM waiting
                """).query((rs, row) -> new Backlog(rs.getLong("pending"), rs.getLong("failed"),
                        rs.getLong("oldest_wait_seconds"))).single();
    }
}
