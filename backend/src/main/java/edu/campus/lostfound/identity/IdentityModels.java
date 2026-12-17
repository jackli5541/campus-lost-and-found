package edu.campus.lostfound.identity;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public final class IdentityModels {
    private IdentityModels() {}

    public enum Purpose { LOGIN, REGISTER }

    public record ChallengeRequest(String purpose) {}
    public record Challenge(UUID challengeId, String keyId, Map<String, Object> publicKey, Instant expiresAt) {}
    public record LoginRequest(UUID challengeId, String ciphertext) {}
    public record RegisterRequest(UUID challengeId, String ciphertext, String nickname) {}
    public record Credentials(UUID challengeId, Purpose purpose, String email, String password) {}
    public record Registration(UUID userId, String next) {}
    public record Profile(UUID id, String nickname, String avatarUrl, String email) {}
    public record ProfilePatch(String nickname, UUID avatarMediaId) {}
    public record SessionView(Profile profile, String csrfToken, Instant expiresAt) {}
    public record IssuedSession(String token, SessionView view) {}
    public record CurrentActor(UUID sessionId, Profile profile, String csrfToken, Instant expiresAt) {
        public UUID userId() {
            return profile.id();
        }
    }
    public record Logout(boolean loggedOut) {}
}
