package edu.campus.lostfound.social;

import edu.campus.lostfound.common.ApiResponses;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import edu.campus.lostfound.social.SocialModels.Comment;
import edu.campus.lostfound.social.SocialModels.CommentInput;
import edu.campus.lostfound.social.SocialModels.Conversation;
import edu.campus.lostfound.social.SocialModels.ConversationRef;
import edu.campus.lostfound.social.SocialModels.Message;
import edu.campus.lostfound.social.SocialModels.MessageInput;
import edu.campus.lostfound.social.SocialModels.MessagePage;
import edu.campus.lostfound.social.SocialModels.OwnComment;
import edu.campus.lostfound.social.SocialModels.Page;
import edu.campus.lostfound.social.SocialModels.StartConversation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class SocialController {
    private final CommentService comments;
    private final ConversationService conversations;

    SocialController(CommentService comments, ConversationService conversations) {
        this.comments = comments;
        this.conversations = conversations;
    }

    @GetMapping("/items/{id}/comments")
    ApiResponses.Success<Page<Comment>> comments(@PathVariable UUID id,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, comments.forItem(id, cursor, limit));
    }

    @PostMapping("/items/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponses.Success<Comment> postComment(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestBody CommentInput input, HttpServletRequest request) {
        return ApiResponses.success(request, comments.post(actor.userId(), id, input.body()));
    }

    @GetMapping("/me/comments")
    ApiResponses.Success<Page<OwnComment>> myComments(@AuthenticationPrincipal CurrentActor actor,
            @RequestParam(required = false) String q, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        return ApiResponses.success(request, comments.mine(actor.userId(), q, cursor, limit));
    }

    @DeleteMapping("/me/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteComment(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id) {
        comments.delete(actor.userId(), id);
    }

    @GetMapping("/me/conversations")
    ApiResponses.Success<Page<Conversation>> conversations(@AuthenticationPrincipal CurrentActor actor,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        return ApiResponses.success(request, conversations.list(actor.userId(), cursor, limit));
    }

    @PostMapping("/me/conversations")
    ApiResponses.Success<ConversationRef> start(@AuthenticationPrincipal CurrentActor actor,
            @RequestBody StartConversation input, HttpServletRequest request) {
        return ApiResponses.success(request, conversations.start(actor.userId(), input.peerUserId()));
    }

    @GetMapping("/me/conversations/{id}/messages")
    ApiResponses.Success<MessagePage> messages(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String after,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        return ApiResponses.success(request, conversations.messages(actor.userId(), id, cursor, after, limit));
    }

    @PostMapping("/me/conversations/{id}/messages")
    ResponseEntity<ApiResponses.Success<Message>> send(@AuthenticationPrincipal CurrentActor actor,
            @PathVariable UUID id, @RequestBody MessageInput input, HttpServletRequest request) {
        var sent = conversations.send(actor.userId(), id, input);
        return ResponseEntity.status(sent.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponses.success(request, sent.message()));
    }
}
