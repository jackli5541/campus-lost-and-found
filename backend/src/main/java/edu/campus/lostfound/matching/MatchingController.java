package edu.campus.lostfound.matching;

import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import edu.campus.lostfound.matching.MatchModels.Candidate;
import edu.campus.lostfound.matching.MatchModels.CloseInput;
import edu.campus.lostfound.matching.MatchModels.Detail;
import edu.campus.lostfound.matching.MatchModels.Feedback;
import edu.campus.lostfound.matching.MatchModels.FeedbackInput;
import edu.campus.lostfound.matching.MatchModels.Page;
import edu.campus.lostfound.matching.MatchModels.Receipt;
import edu.campus.lostfound.matching.MatchModels.Report;
import edu.campus.lostfound.matching.MatchModels.ReportInput;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@RequestMapping("/api/v1/me")
class MatchingController {
    private final LostReportService reports;
    private final CandidateProjectionService candidates;

    MatchingController(LostReportService reports, CandidateProjectionService candidates) {
        this.reports = reports;
        this.candidates = candidates;
    }

    @PostMapping("/reports")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponses.Success<Receipt> create(@AuthenticationPrincipal CurrentActor actor,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody ReportInput input, HttpServletRequest request) {
        return ApiResponses.success(request, reports.create(actor.userId(), key, input));
    }

    @GetMapping("/reports")
    ApiResponses.Success<Page<Report>> list(@AuthenticationPrincipal CurrentActor actor,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, reports.list(actor.userId(), cursor, limit));
    }

    @GetMapping("/reports/{id}")
    ApiResponses.Success<Detail> detail(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            HttpServletRequest request) {
        return ApiResponses.success(request, reports.detail(actor.userId(), id));
    }

    @PatchMapping("/reports/{id}")
    ApiResponses.Success<Receipt> edit(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestBody ObjectNode input, HttpServletRequest request) {
        return ApiResponses.success(request, reports.edit(actor.userId(), id, input));
    }

    @PostMapping("/reports/{id}/close")
    ApiResponses.Success<Receipt> close(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody CloseInput input, HttpServletRequest request) {
        return ApiResponses.success(request, reports.close(actor.userId(), id, key, input.expectedVersion()));
    }

    @GetMapping("/reports/{id}/candidates")
    ApiResponses.Success<Page<Candidate>> reportCandidates(@AuthenticationPrincipal CurrentActor actor,
            @PathVariable UUID id, @RequestParam(required = false) String filter,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, candidates.forReport(actor.userId(), id, filter, cursor, limit));
    }

    @GetMapping("/items/{id}/candidates")
    ApiResponses.Success<Page<Candidate>> itemCandidates(@AuthenticationPrincipal CurrentActor actor,
            @PathVariable UUID id, @RequestParam(required = false) String filter,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, candidates.forItem(actor.userId(), id, filter, cursor, limit));
    }

    @PatchMapping("/candidates/{id}/feedback")
    ApiResponses.Success<Feedback> feedback(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestBody FeedbackInput input, HttpServletRequest request) {
        return ApiResponses.success(request, candidates.feedback(actor.userId(), id, input.action()));
    }
}
