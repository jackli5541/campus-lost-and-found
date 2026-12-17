package edu.campus.lostfound.social;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class SocialModels {
    private SocialModels() {}

    record Person(UUID id, String nickname, String avatarUrl) {}
    record Comment(UUID id, String body, Person author, OffsetDateTime createdAt) {}
    record CommentInput(String body) {}
    record CommentItem(UUID id, String name, boolean removed) {}
    record OwnComment(UUID id, String body, OffsetDateTime createdAt, CommentItem item) {}

    record Page<T>(List<T> items, String nextCursor) {}
    record StartConversation(UUID peerUserId) {}
    record ConversationRef(UUID id) {}
    record Conversation(UUID id, Person peer, MessagePreview lastMessage, OffsetDateTime updatedAt) {}
    record MessagePreview(String body, boolean hasImage) {}
    record MessageInput(UUID clientMsgId, String body, UUID imageMediaId) {}
    record Message(UUID id, UUID clientMsgId, Person sender, String body, String imageUrl, OffsetDateTime createdAt) {}
    record MessagePage(List<Message> items, String nextCursor, String latestCursor, Person peer) {}
    record SentMessage(Message message, boolean created) {}
}
