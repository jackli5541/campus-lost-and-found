package edu.campus.lostfound.common.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.common.ApiFailure;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Component
public class IdempotencyGuard {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    private record Previous(byte[] hash, String receipt, boolean expired) {}

    IdempotencyGuard(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T execute(UUID actor, String operation, String key, Object input, Class<T> receiptType,
                         int status, Consumer<T> authorizeReplay, Supplier<T> write) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ApiFailure(400, "IDEMPOTENCY_KEY_INVALID", "请提供有效的提交标识");
        }
        byte[] hash = digest(input);
        int inserted = jdbc.sql("""
                INSERT INTO idempotency_record(actor_id, operation, request_key, input_hash, expires_at)
                VALUES (:actor, :operation, :key, :hash, clock_timestamp() + interval '7 days')
                ON CONFLICT (actor_id, operation, request_key) DO NOTHING
                """).param("actor", actor).param("operation", operation).param("key", key).param("hash", hash).update();
        if (inserted == 0) {
            var previous = row("""
                    SELECT input_hash, response_meta::text AS receipt, expires_at <= clock_timestamp() AS expired
                    FROM idempotency_record WHERE actor_id = :actor AND operation = :operation AND request_key = :key
                    FOR UPDATE
                    """, actor, operation, key).query((rs, row) -> new Previous(rs.getBytes("input_hash"),
                    rs.getString("receipt"), rs.getBoolean("expired"))).optional();
            if (previous.isEmpty() || previous.get().expired()) {
                throw new ApiFailure(409, "IDEMPOTENCY_EXPIRED", "提交标识已过期，请先检查已保存的结果");
            }
            if (!MessageDigest.isEqual(hash, previous.get().hash())) {
                throw new ApiFailure(409, "IDEMPOTENCY_MISMATCH", "同一个提交标识不能用于不同内容");
            }
            T receipt = read(previous.get().receipt(), receiptType);
            authorizeReplay.accept(receipt);
            return receipt;
        }
        T receipt = write.get();
        row("""
                UPDATE idempotency_record SET response_status = :status, response_meta = CAST(:receipt AS jsonb)
                WHERE actor_id = :actor AND operation = :operation AND request_key = :key
                """, actor, operation, key).param("status", status).param("receipt", encode(receipt)).update();
        return receipt;
    }

    @Scheduled(fixedDelay = 3_600_000)
    void purgeExpiredReceipts() {
        jdbc.sql("DELETE FROM idempotency_record WHERE expires_at <= clock_timestamp()").update();
    }

    private JdbcClient.StatementSpec row(String sql, UUID actor, String operation, String key) {
        return jdbc.sql(sql).param("actor", actor).param("operation", operation).param("key", key);
    }

    private byte[] digest(Object input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input));
        } catch (NoSuchAlgorithmException | JsonProcessingException exception) {
            throw new IllegalStateException("Cannot hash idempotency input", exception);
        }
    }

    private String encode(Object receipt) {
        try {
            return json.writeValueAsString(receipt);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode idempotency receipt", exception);
        }
    }

    private <T> T read(String receipt, Class<T> type) {
        try {
            return json.readValue(receipt, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot read idempotency receipt", exception);
        }
    }
}
