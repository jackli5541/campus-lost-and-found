package edu.campus.lostfound.matching;

import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class LostNoticeController {
    private final LostNoticeService notices;
    LostNoticeController(LostNoticeService notices) { this.notices = notices; }

    @GetMapping("/notices")
    ApiResponses.Success<MatchModels.Page<LostNoticeService.PublicNotice>> list(
            @RequestParam(required = false) String q, @RequestParam(required = false) Integer categoryId,
            @RequestParam(required = false) Integer areaId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        return ApiResponses.success(request, notices.list(q, categoryId, areaId, cursor, limit));
    }

    @GetMapping("/notices/{id}")
    ApiResponses.Success<LostNoticeService.PublicNotice> detail(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponses.success(request, notices.detail(id));
    }

    @GetMapping("/me/reports/{reportId}/notice")
    ApiResponses.Success<LostNoticeService.Management> manage(@PathVariable UUID reportId,
            @AuthenticationPrincipal CurrentActor actor, HttpServletRequest request) {
        return ApiResponses.success(request, notices.manage(actor.userId(), reportId));
    }

    @PutMapping("/me/reports/{reportId}/notice")
    ApiResponses.Success<LostNoticeService.Management> publish(@PathVariable UUID reportId,
            @AuthenticationPrincipal CurrentActor actor, @RequestBody LostNoticeService.Input input, HttpServletRequest request) {
        return ApiResponses.success(request, notices.publish(actor.userId(), reportId, input));
    }

    @DeleteMapping("/me/reports/{reportId}/notice")
    ApiResponses.Success<LostNoticeService.Management> withdraw(@PathVariable UUID reportId,
            @AuthenticationPrincipal CurrentActor actor, HttpServletRequest request) {
        return ApiResponses.success(request, notices.withdraw(actor.userId(), reportId));
    }
}
