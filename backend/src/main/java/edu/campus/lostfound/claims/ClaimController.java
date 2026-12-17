package edu.campus.lostfound.claims;

import edu.campus.lostfound.claims.ClaimModels.ActionInput;
import edu.campus.lostfound.claims.ClaimModels.ApplyInput;
import edu.campus.lostfound.claims.ClaimModels.Detail;
import edu.campus.lostfound.claims.ClaimModels.Page;
import edu.campus.lostfound.claims.ClaimModels.Receipt;
import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class ClaimController {
    private final ClaimService commands;
    private final ClaimQueryService queries;

    ClaimController(ClaimService commands, ClaimQueryService queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping(path = "/items/{id}/claims", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponses.Success<Receipt> apply(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody ApplyInput input,
            HttpServletRequest request) {
        return ApiResponses.success(request, commands.apply(actor.userId(), id, key, input));
    }

    @GetMapping("/me/claims")
    ApiResponses.Success<Page> mine(@AuthenticationPrincipal CurrentActor actor,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, queries.list(actor.userId(), null, cursor, limit));
    }

    @GetMapping("/me/items/{id}/claims")
    ApiResponses.Success<Page> received(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, queries.list(actor.userId(), id, cursor, limit));
    }

    @GetMapping("/me/claims/{id}")
    ApiResponses.Success<Detail> detail(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                                         HttpServletRequest request) {
        return ApiResponses.success(request, queries.detail(actor.userId(), id));
    }

    @PostMapping(path = "/me/claims/{id}/actions", consumes = "application/json")
    ApiResponses.Success<Receipt> action(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody ActionInput input,
            HttpServletRequest request) {
        return ApiResponses.success(request, commands.action(actor.userId(), id, key, input));
    }
}
