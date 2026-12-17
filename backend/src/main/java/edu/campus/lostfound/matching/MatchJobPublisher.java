package edu.campus.lostfound.matching;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class MatchJobPublisher {
    private final JdbcClient jdbc;

    MatchJobPublisher(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void itemChanged(UUID id, long version) {
        publish("ITEM", id, version);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reportChanged(UUID id, long version) {
        publish("REPORT", id, version);
    }

    private void publish(String kind, UUID id, long version) {
        jdbc.sql("""
                INSERT INTO match_job(subject_kind, subject_id, subject_version)
                VALUES (:kind, :id, :version)
                ON CONFLICT (subject_kind, subject_id, subject_version) DO NOTHING
                """).param("kind", kind).param("id", id).param("version", version).update();
    }
}
