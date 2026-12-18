package edu.campus.lostfound.media;

import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.context.request.WebRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/media")
class MediaController {
    private final MediaService media;

    MediaController(MediaService media) {
        this.media = media;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponses.Success<MediaService.Upload> upload(@AuthenticationPrincipal CurrentActor actor,
            @RequestParam String purpose, @RequestParam MultipartFile file, HttpServletRequest request) {
        return ApiResponses.success(request, media.upload(actor.userId(), purpose, file));
    }

    @GetMapping("/{id}/content")
    ResponseEntity<byte[]> content(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                                   @RequestParam(defaultValue = "full") String size,
                                   WebRequest request, HttpServletResponse response) {
        boolean thumbnail = "thumbnail".equals(size);
        var readable = media.authorizeContent(id, actor == null ? null : actor.userId());
        if (!readable.publicCacheable()) {
            return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                    .body(media.content(id, readable, thumbnail));
        }
        // Asset IDs are immutable. Revalidate permissions on every request, including cache hits.
        String etag = "\"" + id + (thumbnail ? "-thumb480-v1" : "-full-v1") + "\"";
        var cache = CacheControl.noCache().cachePrivate().mustRevalidate();
        response.setHeader("Cache-Control", cache.getHeaderValue());
        if (request.checkNotModified(etag)) return null;
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(cache).eTag(etag)
                .body(media.content(id, readable, thumbnail));
    }
}
