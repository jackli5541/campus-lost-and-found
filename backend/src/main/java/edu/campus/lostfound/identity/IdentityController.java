package edu.campus.lostfound.identity;

import edu.campus.lostfound.common.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;

import static edu.campus.lostfound.identity.IdentityModels.*;

@RestController
@RequestMapping("/api/v1")
class IdentityController {
    private final IdentityService identity;

    IdentityController(IdentityService identity) {
        this.identity = identity;
    }

    @PostMapping(path = "/auth/challenges", consumes = "application/json")
    ApiResponses.Success<Challenge> challenge(@RequestBody ChallengeRequest input, HttpServletRequest request,
                                               HttpServletResponse response) {
        String binding = IdentityCookies.read(request, IdentityCookies.BINDING);
        if (!AuthTokens.valid(binding)) {
            binding = AuthTokens.generate();
        }
        var challenge = identity.challenge(binding, input.purpose(), request.getRemoteAddr());
        IdentityCookies.write(response, IdentityCookies.BINDING, binding, IdentityService.CHALLENGE_LIFETIME);
        return ApiResponses.success(request, challenge);
    }

    @PostMapping(path = "/auth/register", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponses.Success<Registration> register(@RequestBody RegisterRequest input, HttpServletRequest request) {
        var credentials = identity.consume(input.challengeId(), input.ciphertext(), Purpose.REGISTER,
                IdentityCookies.read(request, IdentityCookies.BINDING), request.getRemoteAddr());
        return ApiResponses.success(request, identity.register(credentials, input.nickname()));
    }

    @PostMapping(path = "/auth/login", consumes = "application/json")
    ApiResponses.Success<SessionView> login(@RequestBody LoginRequest input, HttpServletRequest request,
                                            HttpServletResponse response) {
        var credentials = identity.consume(input.challengeId(), input.ciphertext(), Purpose.LOGIN,
                IdentityCookies.read(request, IdentityCookies.BINDING), request.getRemoteAddr());
        var session = identity.login(credentials, IdentityCookies.read(request, IdentityCookies.SESSION));
        IdentityCookies.write(response, IdentityCookies.SESSION, session.token(),
                Duration.between(Instant.now(), session.view().expiresAt()).plusSeconds(1));
        return ApiResponses.success(request, session.view());
    }

    @GetMapping("/me")
    ApiResponses.Success<SessionView> me(@AuthenticationPrincipal CurrentActor actor, HttpServletRequest request) {
        return ApiResponses.success(request, new SessionView(actor.profile(), actor.csrfToken(), actor.expiresAt()));
    }

    @PatchMapping(path = "/me", consumes = "application/json")
    ApiResponses.Success<Profile> update(@RequestBody ProfilePatch input, @AuthenticationPrincipal CurrentActor actor,
                                         HttpServletRequest request) {
        return ApiResponses.success(request, identity.updateProfile(actor, input));
    }

    @PostMapping("/auth/logout")
    ApiResponses.Success<Logout> logout(@AuthenticationPrincipal CurrentActor actor, HttpServletRequest request,
                                        HttpServletResponse response) {
        identity.logout(actor);
        IdentityCookies.write(response, IdentityCookies.SESSION, "", Duration.ZERO);
        IdentityCookies.write(response, IdentityCookies.BINDING, "", Duration.ZERO);
        return ApiResponses.success(request, new Logout(true));
    }
}
