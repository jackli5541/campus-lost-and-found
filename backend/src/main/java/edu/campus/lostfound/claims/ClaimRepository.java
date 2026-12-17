package edu.campus.lostfound.claims;

import edu.campus.lostfound.claims.ClaimModels.ClaimState;
import edu.campus.lostfound.claims.ClaimModels.Event;
import edu.campus.lostfound.claims.ClaimModels.ItemState;
import edu.campus.lostfound.claims.ClaimModels.Status;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class ClaimRepository {
    private static final String VIEW = """
            SELECT c.id, c.item_id, c.applicant_id, c.lost_report_id, c.status, c.version,
                   c.created_at, c.updated_at, i.publisher_id, i.name, i.status AS item_status,
                   i.version AS item_version, i.removed_at IS NOT NULL AS removed
            """;
    private static final String VIEW_SOURCE = " FROM claim c JOIN found_item i ON i.id = c.item_id ";

    private final JdbcClient jdbc;

    ClaimRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record ClaimRow(UUID id, UUID itemId, UUID applicant, UUID report, Status status, long version) {
        ClaimState state() {
            return new ClaimState(id, status, Long.toString(version));
        }
    }

    record View(ClaimRow claim, ItemState item, UUID publisher, String itemName, boolean removed,
                OffsetDateTime createdAt, OffsetDateTime updatedAt) {}

    record ProtectedView(View view, byte[] proof, String reason) {}

    Optional<UUID> visibleItem(UUID id, UUID actor) {
        return jdbc.sql("SELECT i.id" + VIEW_SOURCE + """
                WHERE c.id = :id AND (c.applicant_id = :actor OR i.publisher_id = :actor)
                """).param("id", id).param("actor", actor).query(UUID.class).optional();
    }

    Optional<ProtectedView> detail(UUID id, UUID actor) {
        return jdbc.sql(VIEW + ", c.proof_cipher, c.resolution_reason" + VIEW_SOURCE + """
                WHERE c.id = :id AND (c.applicant_id = :actor OR i.publisher_id = :actor)
                """).param("id", id).param("actor", actor).query((rs, row) ->
                new ProtectedView(view(rs), rs.getBytes("proof_cipher"), rs.getString("resolution_reason"))).optional();
    }

    List<View> page(UUID actor, UUID item, ClaimCursor after, int size) {
        boolean publisher = item != null;
        String scope = publisher ? "c.item_id = :subject AND i.publisher_id = :actor" : "c.applicant_id = :actor";
        String time = publisher ? "c.created_at" : "c.updated_at";
        String query = VIEW + VIEW_SOURCE + """
                WHERE %s AND (CAST(:time AS timestamptz) IS NULL OR (%s, c.id) < (:time, :id))
                ORDER BY %s DESC, c.id DESC LIMIT :size
                """.formatted(scope, time, time);
        var statement = jdbc.sql(query).param("actor", actor).param("time", after == null ? null : after.at())
                .param("id", after == null ? null : after.id()).param("size", size);
        if (publisher) {
            statement.param("subject", item);
        }
        return statement.query((rs, row) -> view(rs)).list();
    }

    Optional<ClaimRow> lock(UUID id) {
        return jdbc.sql("""
                SELECT id, item_id, applicant_id, lost_report_id, status, version FROM claim
                WHERE id = :id FOR UPDATE
                """).param("id", id).query((rs, row) -> claim(rs)).optional();
    }

    List<ClaimRow> activeForItem(UUID item) {
        // The item lock protects this set while the caller acquires report locks.
        return jdbc.sql("""
                SELECT id, item_id, applicant_id, lost_report_id, status, version FROM claim
                WHERE item_id = :item AND status IN ('PENDING', 'HANDOVER') ORDER BY id
                """).param("item", item).query((rs, row) -> claim(rs)).list();
    }

    boolean hasActiveReport(UUID report) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM claim WHERE lost_report_id = :report
                    AND status IN ('PENDING', 'HANDOVER'))
                """).param("report", report).query(Boolean.class).single();
    }

    Optional<ClaimState> create(UUID id, UUID item, UUID actor, UUID report, UUID candidate, byte[] proof) {
        return jdbc.sql("""
                INSERT INTO claim (id, item_id, applicant_id, lost_report_id, candidate_id, proof_cipher)
                VALUES (:id, :item, :actor, :report, :candidate, :proof)
                ON CONFLICT DO NOTHING RETURNING id, status, version
                """).param("id", id).param("item", item).param("actor", actor).param("report", report)
                .param("candidate", candidate).param("proof", proof)
                .query((rs, row) -> state(rs)).optional();
    }

    ClaimState change(ClaimRow claim, Status status, String reason) {
        return jdbc.sql("""
                UPDATE claim SET status = :status, resolution_reason = :reason,
                    version = version + 1, updated_at = clock_timestamp()
                WHERE id = :id AND version = :version RETURNING id, status, version
                """).param("id", claim.id()).param("version", claim.version())
                .param("status", status.name()).param("reason", reason).query((rs, row) -> state(rs)).single();
    }

    void event(UUID item, UUID claim, UUID report, UUID actor, String action,
               String from, String to, String code) {
        jdbc.sql("""
                INSERT INTO status_event (item_id, claim_id, report_id, actor_id, action, from_status, to_status, reason_code)
                VALUES (:item, :claim, :report, :actor, :action, :from, :to, :code)
                """).param("item", item).param("claim", claim).param("report", report).param("actor", actor)
                .param("action", action).param("from", from).param("to", to).param("code", code).update();
    }

    List<Event> timeline(UUID claim) {
        return jdbc.sql("""
                SELECT action, from_status, to_status, reason_code, created_at
                FROM status_event WHERE claim_id = :claim ORDER BY id
                """).param("claim", claim).query(Event.class).list();
    }

    private static View view(ResultSet rs) throws SQLException {
        var claim = claim(rs);
        boolean removed = rs.getBoolean("removed");
        String status = rs.getString("item_status");
        return new View(claim, new ItemState(claim.itemId(), status, rs.getString("item_version"),
                "CLAIMED".equals(status)), rs.getObject("publisher_id", UUID.class),
                removed ? null : rs.getString("name"), removed, rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static ClaimRow claim(ResultSet rs) throws SQLException {
        return new ClaimRow(rs.getObject("id", UUID.class), rs.getObject("item_id", UUID.class),
                rs.getObject("applicant_id", UUID.class), rs.getObject("lost_report_id", UUID.class),
                Status.valueOf(rs.getString("status")), rs.getLong("version"));
    }

    private static ClaimState state(ResultSet rs) throws SQLException {
        return new ClaimState(rs.getObject("id", UUID.class), Status.valueOf(rs.getString("status")),
                rs.getString("version"));
    }
}
