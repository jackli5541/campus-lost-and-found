package edu.campus.lostfound.identity;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.media.MediaService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static edu.campus.lostfound.identity.IdentityModels.*;

@Service
class IdentityService {
    static final Duration CHALLENGE_LIFETIME = Duration.ofMinutes(2);
    private static final Pattern EMAIL = Pattern.compile("[^\\s@\\p{Cntrl}]+@[^\\s@\\p{Cntrl}]+\\.[^\\s@\\p{Cntrl}]+");
    private final IdentityRepository repository;
    private final CredentialEnvelope envelope;
    private final MediaService media;
    private final Argon2PasswordEncoder passwords = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String dummyHash = passwords.encode(AuthTokens.generate());
    private final int challengeLimit;
    private final int sourceLimit;
    private final int accountLimit;

    IdentityService(IdentityRepository repository, CredentialEnvelope envelope, MediaService media,
                    @Value("${app.identity.challenge-limit}") int challengeLimit,
                    @Value("${app.identity.source-limit}") int sourceLimit,
                    @Value("${app.identity.account-limit}") int accountLimit) {
        if (challengeLimit < 1 || sourceLimit < 1 || accountLimit < 1) {
            throw new IllegalArgumentException("Authentication limits must be positive");
        }
        this.repository = repository;
        this.envelope = envelope;
        this.media = media;
        this.challengeLimit = challengeLimit;
        this.sourceLimit = sourceLimit;
        this.accountLimit = accountLimit;
    }

    Challenge challenge(String binding, String purposeValue, String source) {
        rateLimit("challenge", source, challengeLimit);
        Purpose purpose = switch (purposeValue == null ? "" : purposeValue) {
            case "LOGIN" -> Purpose.LOGIN;
            case "REGISTER" -> Purpose.REGISTER;
            default -> throw ApiFailure.validation("认证用途无效");
        };
        var id = UUID.randomUUID();
        var expiresAt = Instant.now().plus(CHALLENGE_LIFETIME);
        repository.issueChallenge(id, purpose, AuthTokens.hash(binding), envelope.keyId(), expiresAt);
        return new Challenge(id, envelope.keyId(), envelope.publicKey(), expiresAt);
    }

    Credentials consume(UUID id, String ciphertext, Purpose purpose, String binding, String source) {
        rateLimit("credentials", source, sourceLimit);
        if (id == null || !AuthTokens.valid(binding)) {
            throw challengeUnavailable();
        }
        String keyId = repository.consumeChallenge(id, purpose, AuthTokens.hash(binding))
                .orElseThrow(IdentityService::challengeUnavailable);
        Credentials credentials = envelope.open(keyId, ciphertext);
        if (!id.equals(credentials.challengeId()) || purpose != credentials.purpose()) {
            throw CredentialEnvelope.invalidEnvelope();
        }
        String email = credentials.email() == null ? "" : credentials.email().strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw ApiFailure.validation("请输入有效邮箱");
        }
        rateLimit("account", email, accountLimit);
        String password = credentials.password();
        if (!validLength(password, 8, 64)) {
            throw ApiFailure.validation("密码须为 8～64 个字符");
        }
        return new Credentials(id, purpose, email, password);
    }

    Registration register(Credentials credentials, String nickname) {
        UUID id = repository.register(credentials.email(), cleanNickname(nickname), passwords.encode(credentials.password()))
                .orElseThrow(() -> new ApiFailure(409, "EMAIL_ALREADY_REGISTERED", "该邮箱已注册，可以直接登录"));
        return new Registration(id, "LOGIN");
    }

    @Transactional
    public IssuedSession login(Credentials credentials, String previousToken) {
        var account = repository.account(credentials.email());
        var passwordHash = account.map(IdentityRepository.Account::passwordHash).orElse(dummyHash);
        if (!passwords.matches(credentials.password(), passwordHash) || account.isEmpty()) {
            throw new ApiFailure(401, "AUTH_INVALID", "邮箱或密码不正确");
        }
        if (AuthTokens.valid(previousToken)) {
            repository.revokeToken(AuthTokens.hash(previousToken));
        }
        var profile = account.get().profile();
        var token = AuthTokens.generate();
        var csrf = AuthTokens.csrf(token);
        Instant expiresAt = repository.issueSession(profile.id(), AuthTokens.hash(token), AuthTokens.hash(csrf));
        return new IssuedSession(token, new SessionView(profile, csrf, expiresAt));
    }

    Optional<CurrentActor> actor(String token) {
        if (!AuthTokens.valid(token)) {
            return Optional.empty();
        }
        String csrf = AuthTokens.csrf(token);
        byte[] csrfHash = AuthTokens.hash(csrf);
        return repository.session(AuthTokens.hash(token))
                .filter(session -> MessageDigest.isEqual(session.csrfHash(), csrfHash))
                .map(session -> new CurrentActor(session.id(), session.profile(), csrf, session.expiresAt()));
    }

    @Transactional
    public Profile updateProfile(CurrentActor actor, ProfilePatch patch) {
        String nickname = patch.nickname() == null ? null : cleanNickname(patch.nickname());
        if (patch.avatarMediaId() != null) {
            media.bindAvatar(actor.userId(), patch.avatarMediaId());
        } else if (nickname == null) {
            throw ApiFailure.validation("请填写要修改的资料");
        }
        return repository.updateProfile(actor.userId(), nickname, patch.avatarMediaId())
                .orElseThrow(ApiFailure::authRequired);
    }

    void logout(CurrentActor actor) {
        repository.revokeSession(actor.sessionId());
    }

    private void rateLimit(String scope, String subject, int limit) {
        var window = repository.countAttempt(scope, AuthTokens.hash(subject), limit);
        if (window.attempts() > limit) {
            throw new ApiFailure(429, "RATE_LIMITED", "请求过于频繁，请稍后再试", window.retryAfter());
        }
    }

    private static String cleanNickname(String nickname) {
        String value = nickname == null ? "" : nickname.strip();
        if (!validLength(value, 1, 20)) {
            throw ApiFailure.validation("昵称须为 1～20 个字符");
        }
        return value;
    }

    private static boolean validLength(String value, int min, int max) {
        if (value == null || value.indexOf(0) >= 0 || value.length() > max * 2) {
            return false;
        }
        int length = value.codePointCount(0, value.length());
        return length >= min && length <= max;
    }

    private static ApiFailure challengeUnavailable() {
        return new ApiFailure(400, "CHALLENGE_UNAVAILABLE", "验证请求已失效，请重新提交");
    }
}
