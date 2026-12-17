package edu.campus.lostfound.identity;

import edu.campus.lostfound.media.MediaService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static edu.campus.lostfound.identity.IdentityModels.Profile;
import static edu.campus.lostfound.identity.IdentityModels.Purpose;

@Repository
class IdentityRepository {
    private final JdbcClient jdbc;

    IdentityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Account(Profile profile, String passwordHash) {}
    record StoredSession(UUID id, Profile profile, byte[] csrfHash, Instant expiresAt) {}
    record RateWindow(int attempts, long retryAfter) {}

    void issueChallenge(UUID id, Purpose purpose, byte[] clientHash, String keyId, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO auth_challenge(id, purpose, client_hash, public_key_id, expires_at)
                VALUES (:id, :purpose, :client, :key, :expires)
                """).param("id", id).param("purpose", purpose.name()).param("client", clientHash)
                .param("key", keyId).param("expires", expiresAt.atOffset(ZoneOffset.UTC)).update();
    }

    Optional<String> consumeChallenge(UUID id, Purpose purpose, byte[] clientHash) {
        return jdbc.sql("""
                UPDATE auth_challenge SET used_at = clock_timestamp()
                WHERE id = :id AND purpose = :purpose AND client_hash = :client
                  AND used_at IS NULL AND expires_at > clock_timestamp()
                RETURNING public_key_id
                """).param("id", id).param("purpose", purpose.name()).param("client", clientHash)
                .query(String.class).optional();
    }

    Optional<UUID> register(String email, String nickname, String hash) {
        return jdbc.sql("""
                INSERT INTO app_user(email, nickname, password_hash) VALUES (:email, :nickname, :hash)
                ON CONFLICT (email) DO NOTHING RETURNING id
                """).param("email", email).param("nickname", nickname).param("hash", hash)
                .query(UUID.class).optional();
    }

    Optional<Account> account(String email) {
        return jdbc.sql("SELECT id, email, nickname, avatar_media_id, password_hash FROM app_user WHERE email = :email")
                .param("email", email)
                .query((rs, row) -> new Account(profile(rs), rs.getString("password_hash"))).optional();
    }

    Instant issueSession(UUID user, byte[] tokenHash, byte[] csrfHash) {
        return jdbc.sql("""
                INSERT INTO auth_session(user_id, token_hash, csrf_hash, expires_at)
                VALUES (:user, :token, :csrf, now() + interval '8 hours')
                RETURNING expires_at
                """).param("user", user).param("token", tokenHash).param("csrf", csrfHash)
                .query(OffsetDateTime.class).single().toInstant();
    }

    Optional<StoredSession> session(byte[] tokenHash) {
        return jdbc.sql("""
                SELECT s.id AS session_id, s.csrf_hash, s.expires_at, u.id, u.email, u.nickname, u.avatar_media_id
                FROM auth_session s JOIN app_user u ON u.id = s.user_id
                WHERE s.token_hash = :token AND s.revoked_at IS NULL AND s.expires_at > clock_timestamp()
                """).param("token", tokenHash).query((rs, row) -> new StoredSession(
                rs.getObject("session_id", UUID.class), profile(rs), rs.getBytes("csrf_hash"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant())).optional();
    }

    void revokeSession(UUID id) {
        jdbc.sql("UPDATE auth_session SET revoked_at = now() WHERE id = :id AND revoked_at IS NULL")
                .param("id", id).update();
    }

    void revokeToken(byte[] tokenHash) {
        jdbc.sql("UPDATE auth_session SET revoked_at = now() WHERE token_hash = :token AND revoked_at IS NULL")
                .param("token", tokenHash).update();
    }

    Optional<Profile> updateProfile(UUID id, String nickname, UUID avatar) {
        return jdbc.sql("""
                UPDATE app_user SET nickname = coalesce(:nickname, nickname),
                  avatar_media_id = coalesce(CAST(:avatar AS uuid), avatar_media_id), updated_at = now()
                WHERE id = :id RETURNING id, email, nickname, avatar_media_id
                """).param("id", id).param("nickname", nickname).param("avatar", avatar)
                .query((rs, row) -> profile(rs)).optional();
    }

    RateWindow countAttempt(String scope, byte[] subject, int limit) {
        return jdbc.sql("""
                WITH tick AS (SELECT floor(extract(epoch FROM clock_timestamp()))::bigint AS seconds),
                attempt AS (
                    INSERT INTO auth_rate_limit(scope, subject_hash, window_start, attempts)
                    SELECT :scope, :subject, seconds / 300, 1 FROM tick
                    ON CONFLICT (scope, subject_hash, window_start) DO UPDATE
                    SET attempts = least(auth_rate_limit.attempts + 1, :cap)
                    RETURNING attempts
                )
                SELECT attempts, 300 - (seconds % 300) AS retry_after FROM attempt CROSS JOIN tick
                """).param("scope", scope).param("subject", subject).param("cap", limit + 1)
                .query((rs, row) -> new RateWindow(rs.getInt("attempts"), rs.getLong("retry_after"))).single();
    }

    @Scheduled(fixedDelay = 300_000)
    void purgeExpiredAuthenticationData() {
        jdbc.sql("DELETE FROM auth_challenge WHERE expires_at <= now()").update();
        jdbc.sql("DELETE FROM auth_session WHERE expires_at <= now()").update();
        jdbc.sql("DELETE FROM auth_rate_limit WHERE window_start < floor(extract(epoch FROM now()) / 300)").update();
    }

    private static Profile profile(ResultSet rs) throws SQLException {
        UUID avatar = rs.getObject("avatar_media_id", UUID.class);
        return new Profile(rs.getObject("id", UUID.class), rs.getString("nickname"),
                avatar == null ? null : MediaService.contentUrl(avatar), rs.getString("email"));
    }
}
