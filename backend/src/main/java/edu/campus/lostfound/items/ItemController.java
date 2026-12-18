package edu.campus.lostfound.items;

import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

import static edu.campus.lostfound.items.ItemModels.*;

@RestController
@RequestMapping("/api/v1")
class ItemController {
    private final ItemQueryService query;
    private final ItemWriteService write;

    ItemController(ItemQueryService query, ItemWriteService write) {
        this.query = query;
        this.write = write;
    }

    @GetMapping("/items")
    ApiResponses.Success<Page<Card>> feed(@RequestParam(required = false) String q,
            @RequestParam(required = false) Integer areaId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        return ApiResponses.success(request, query.feed(q, areaId, status, cursor, limit));
    }

    @GetMapping("/items/{id}")
    ApiResponses.Success<Detail> detail(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponses.success(request, query.publicDetail(id));
    }

    @GetMapping("/catalog/categories")
    ApiResponses.Success<List<Category>> categories(HttpServletRequest request) {
        return ApiResponses.success(request, query.categories());
    }

    @GetMapping("/catalog/areas")
    ApiResponses.Success<List<Area>> areas(HttpServletRequest request) {
        return ApiResponses.success(request, query.areas());
    }

    @GetMapping("/me/items")
    ApiResponses.Success<Page<ManagedCard>> mine(@AuthenticationPrincipal CurrentActor actor,
            @RequestParam(required = false) String q, @RequestParam(required = false) Integer areaId,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, query.mine(actor.userId(), q, areaId, cursor, limit));
    }

    @GetMapping("/me/items/{id}")
    ApiResponses.Success<Editor> editor(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                                        HttpServletRequest request) {
        return ApiResponses.success(request, query.editor(actor.userId(), id));
    }

    @PostMapping(path = "/items", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponses.Success<Receipt> publish(@AuthenticationPrincipal CurrentActor actor, @RequestBody ItemInput input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, HttpServletRequest request) {
        return ApiResponses.success(request, write.publish(actor.userId(), key, input));
    }

    @PatchMapping(path = "/items/{id}", consumes = "application/json")
    ApiResponses.Success<Editor> edit(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                                      @RequestBody ObjectNode patch, HttpServletRequest request) {
        return ApiResponses.success(request, write.edit(actor.userId(), id, patch));
    }

    @PostMapping(path = "/items/{id}/actions", consumes = "application/json")
    ApiResponses.Success<Receipt> action(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestBody Action action, @RequestHeader(value = "Idempotency-Key", required = false) String key,
            HttpServletRequest request) {
        return ApiResponses.success(request, write.changeState(actor.userId(), id, key, action));
    }

    @DeleteMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                @RequestHeader(value = "Idempotency-Key", required = false) String key,
                @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        write.remove(actor.userId(), id, key, ifMatch);
    }
}
