package edu.campus.lostfound.social;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.media.MediaService;
import edu.campus.lostfound.social.SocialModels.Conversation;
import edu.campus.lostfound.social.SocialModels.ConversationRef;
import edu.campus.lostfound.social.SocialModels.Message;
import edu.campus.lostfound.social.SocialModels.MessageInput;
import edu.campus.lostfound.social.SocialModels.MessagePage;
import edu.campus.lostfound.social.SocialModels.MessagePreview;
import edu.campus.lostfound.social.SocialModels.Page;
import edu.campus.lostfound.social.SocialModels.Person;
import edu.campus.lostfound.social.SocialModels.SentMessage;
import edu.campus.lostfound.social.SocialPaging.Position;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

@Service
class ConversationService {
    private static final String MESSAGE_FIELDS = """
            SELECT m.id, m.client_msg_id, m.body, m.image_media_id, m.created_at,
                   u.id AS user_id, u.nickname, u.avatar_media_id
            FROM message m JOIN app_user u ON u.id = m.sender_id
            WHERE m.conversation_id = :id
            """;
    private final JdbcClient jdbc;
    private final MediaService media;

    ConversationService(JdbcClient jdbc, MediaService media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    @Transactional
    ConversationRef start(UUID actor, UUID peer) {
        if (peer == null || actor.equals(peer)) {
            throw ApiFailure.validation("请选择另一位用户留言");
        }
        String pair = """
                LEAST(CAST(:actor AS uuid), CAST(:peer AS uuid)),
                GREATEST(CAST(:actor AS uuid), CAST(:peer AS uuid))
                """;
        jdbc.sql("""
                INSERT INTO conversation(user_low_id, user_high_id)
                SELECT %s FROM app_user WHERE id = :peer
                ON CONFLICT (user_low_id, user_high_id) DO NOTHING
                """.formatted(pair)).param("actor", actor).param("peer", peer).update();
        UUID id = jdbc.sql("""
                SELECT id FROM conversation WHERE (user_low_id, user_high_id) = (%s)
                """.formatted(pair)).param("actor", actor).param("peer", peer).query(UUID.class).optional()
                .orElseThrow(() -> new ApiFailure(404, "NOT_FOUND", "找不到这位用户"));
        return new ConversationRef(id);
    }

    Page<Conversation> list(UUID actor, String cursor, int limit) {
        String scope = SocialPaging.scope("conversations:" + actor);
        Position position = SocialPaging.decode(cursor, scope);
        var rows = jdbc.sql("""
                SELECT c.id, c.last_message_at, m.body, m.image_media_id IS NOT NULL AS has_image,
                       u.id AS user_id, u.nickname, u.avatar_media_id
                FROM conversation c
                JOIN message m ON m.conversation_id = c.id AND m.id = c.last_message_id
                JOIN app_user u ON u.id = CASE WHEN c.user_low_id = :actor THEN c.user_high_id ELSE c.user_low_id END
                WHERE :actor IN (c.user_low_id, c.user_high_id)
                  AND (CAST(:time AS timestamptz) IS NULL OR (c.last_message_at, c.id) < (:time, :position))
                ORDER BY c.last_message_at DESC, c.id DESC
                LIMIT :limit
                """).param("actor", actor)
                .param("time", position == null ? null : position.time())
                .param("position", position == null ? null : position.id())
                .param("limit", SocialPaging.fetchSize(limit))
                .query((rs, row) -> new Conversation(rs.getObject("id", UUID.class), SocialRows.person(rs),
                        new MessagePreview(rs.getString("body"), rs.getBoolean("has_image")),
                        rs.getObject("last_message_at", OffsetDateTime.class))).list();
        return SocialPaging.page(rows, limit, scope, group -> new Position(group.updatedAt(), group.id()));
    }

    MessagePage messages(UUID actor, UUID id, String cursor, String after, int limit) {
        Person peer = peer(actor, id, false);
        if (cursor != null && after != null) {
            throw ApiFailure.validation("历史分页和增量分页不能同时使用");
        }
        boolean incremental = after != null;
        String scope = SocialPaging.scope("messages:" + actor + ":" + id);
        Position position = SocialPaging.decode(incremental ? after : cursor, scope);
        String boundary = incremental
                ? " AND (m.created_at, m.id) > (:time, :position) ORDER BY m.created_at, m.id"
                : " AND (CAST(:time AS timestamptz) IS NULL OR (m.created_at, m.id) < (:time, :position))"
                  + " ORDER BY m.created_at DESC, m.id DESC";
        var rows = jdbc.sql(MESSAGE_FIELDS + boundary + " LIMIT :limit")
                .param("id", id)
                .param("time", position == null ? null : position.time())
                .param("position", position == null ? null : position.id())
                .param("limit", SocialPaging.fetchSize(limit))
                .query((rs, row) -> message(rs)).list();
        var page = SocialPaging.page(rows, limit, scope, ConversationService::position);
        var sorted = page.items().stream()
                .sorted(Comparator.comparing(Message::createdAt).thenComparing(message -> message.id().toString()))
                .toList();
        String latest = sorted.isEmpty() ? after : SocialPaging.encode(position(sorted.getLast()), scope);
        return new MessagePage(sorted, page.nextCursor(), latest, peer);
    }

    @Transactional
    SentMessage send(UUID actor, UUID id, MessageInput input) {
        peer(actor, id, true);
        String body = input.body() == null ? null : input.body().strip();
        if (body != null && body.isEmpty()) {
            body = null;
        }
        UUID imageId = input.imageMediaId();
        if (input.clientMsgId() == null || (body == null && imageId == null)
                || (body != null && (body.codePointCount(0, body.length()) > 1000 || body.indexOf(0) >= 0))) {
            throw ApiFailure.validation("请填写 1～1000 个字符的留言或添加一张图片");
        }
        var existing = jdbc.sql(MESSAGE_FIELDS + " AND m.sender_id = :actor AND m.client_msg_id = :client")
                .param("id", id).param("actor", actor).param("client", input.clientMsgId())
                .query((rs, row) -> message(rs)).optional();
        if (existing.isPresent()) {
            Message saved = existing.get();
            if (!Objects.equals(saved.body(), body) || !Objects.equals(saved.imageUrl(), SocialRows.imageUrl(imageId))) {
                throw new ApiFailure(409, "IDEMPOTENCY_MISMATCH", "这条留言的重试内容与首次提交不一致");
            }
            return new SentMessage(saved, false);
        }
        if (imageId != null) {
            media.bindMessageImage(actor, imageId);
        }
        Message saved = jdbc.sql("""
                WITH inserted AS (
                    INSERT INTO message(conversation_id, sender_id, client_msg_id, body, image_media_id, created_at)
                    SELECT id, :actor, :client, :body, :image,
                           GREATEST(clock_timestamp(), last_message_at + interval '1 microsecond')
                    FROM conversation WHERE id = :id
                    RETURNING *
                )
                SELECT m.*, u.id AS user_id, u.nickname, u.avatar_media_id
                FROM inserted m JOIN app_user u ON u.id = m.sender_id
                """).param("id", id).param("actor", actor).param("client", input.clientMsgId())
                .param("body", body).param("image", imageId).query((rs, row) -> message(rs)).single();
        jdbc.sql("""
                UPDATE conversation SET last_message_id = :message, last_message_at = :time WHERE id = :id
                """).param("message", saved.id()).param("time", saved.createdAt()).param("id", id).update();
        return new SentMessage(saved, true);
    }

    private Person peer(UUID actor, UUID id, boolean lock) {
        String sql = """
                SELECT u.id AS user_id, u.nickname, u.avatar_media_id
                FROM conversation c
                JOIN app_user u ON u.id = CASE WHEN c.user_low_id = :actor THEN c.user_high_id ELSE c.user_low_id END
                WHERE c.id = :id AND :actor IN (c.user_low_id, c.user_high_id)
                """;
        return jdbc.sql(lock ? sql + " FOR UPDATE OF c" : sql).param("id", id).param("actor", actor)
                .query((rs, row) -> SocialRows.person(rs)).optional()
                .orElseThrow(() -> new ApiFailure(404, "NOT_FOUND", "找不到这条会话"));
    }

    private static Position position(Message message) {
        return new Position(message.createdAt(), message.id());
    }

    private static Message message(ResultSet rs) throws SQLException {
        return new Message(rs.getObject("id", UUID.class), rs.getObject("client_msg_id", UUID.class),
                SocialRows.person(rs), rs.getString("body"), SocialRows.imageUrl(rs.getObject("image_media_id", UUID.class)),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}
