package edu.campus.lostfound.media;

import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import jakarta.servlet.http.HttpServletRequest;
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
                                   @RequestParam(defaultValue = "full") String size) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .body(media.content(id, actor == null ? null : actor.userId(), "thumbnail".equals(size)));
    }
}
