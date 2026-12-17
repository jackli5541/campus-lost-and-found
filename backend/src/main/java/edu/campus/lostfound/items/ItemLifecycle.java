package edu.campus.lostfound.items;

import edu.campus.lostfound.matching.MatchJobPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Component
public class ItemLifecycle {
    private final JdbcClient jdbc;
    private final ItemRepository items;
    private final MatchJobPublisher jobs;

    public record Snapshot(UUID publisher, String status, long version, boolean removed) {}

    ItemLifecycle(JdbcClient jdbc, ItemRepository items, MatchJobPublisher jobs) {
        this.jdbc = jdbc;
        this.items = items;
        this.jobs = jobs;
    }

    public Optional<Snapshot> snapshot(UUID item) {
        return state(item, false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Snapshot> lock(UUID item) {
        return state(item, true);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void change(UUID actor, UUID item, Snapshot before, String status, String action) {
        items.updateState(item, status, false);
        event(actor, item, action, before.status(), status, null, null);
        jobs.itemChanged(item, before.version() + 1);
    }

    void event(UUID actor, UUID item, String action, String before, String after, String reasonCode, String reasonText) {
        jdbc.sql("""
                INSERT INTO status_event(item_id, actor_id, action, from_status, to_status, reason_code, reason_text)
                VALUES (:item, :actor, :action, :before, :after, :code, :reason)
                """).param("item", item).param("actor", actor).param("action", action).param("before", before)
                .param("after", after).param("code", reasonCode).param("reason", reasonText).update();
    }

    private Optional<Snapshot> state(UUID item, boolean lock) {
        return items.ownerState(item, lock)
                .map(row -> new Snapshot(row.publisher(), row.status(), row.version(), row.removed()));
    }
}
