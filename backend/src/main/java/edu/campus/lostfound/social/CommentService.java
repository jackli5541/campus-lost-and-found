package edu.campus.lostfound.social;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.social.SocialModels.Comment;
import edu.campus.lostfound.social.SocialModels.CommentItem;
import edu.campus.lostfound.social.SocialModels.OwnComment;
import edu.campus.lostfound.social.SocialModels.Page;
import edu.campus.lostfound.social.SocialPaging.Position;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
class CommentService {
    private final JdbcClient jdbc;

    CommentService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<Comment> forItem(UUID item, String cursor, int limit) {
        requireVisibleItem(item, false);
        String scope = SocialPaging.scope("item-comments:" + item);
        Position position = SocialPaging.decode(cursor, scope);
        var rows = jdbc.sql("""
                SELECT c.id, c.body, c.created_at, u.id AS user_id, u.nickname, u.avatar_media_id
                FROM item_comment c
                JOIN found_item i ON i.id = c.item_id AND i.removed_at IS NULL
                JOIN app_user u ON u.id = c.author_id
                WHERE c.item_id = :item AND c.deleted_at IS NULL
                  AND (CAST(:time AS timestamptz) IS NULL OR (c.created_at, c.id) < (:time, :position))
                ORDER BY c.created_at DESC, c.id DESC
                LIMIT :limit
                """).param("item", item)
                .param("time", position == null ? null : position.time())
                .param("position", position == null ? null : position.id())
                .param("limit", SocialPaging.fetchSize(limit))
                .query((rs, row) -> new Comment(rs.getObject("id", UUID.class), rs.getString("body"),
                        SocialRows.person(rs), rs.getObject("created_at", OffsetDateTime.class))).list();
        return SocialPaging.page(rows, limit, scope, comment -> new Position(comment.createdAt(), comment.id()));
    }

    @Transactional
    Comment post(UUID actor, UUID item, String rawBody) {
        String body = rawBody == null ? "" : rawBody.strip();
        if (body.isEmpty() || body.codePointCount(0, body.length()) > 300 || body.indexOf(0) >= 0) {
            throw ApiFailure.validation("评论须为 1～300 个字符");
        }
        requireVisibleItem(item, true);
        return jdbc.sql("""
                WITH inserted AS (
                    INSERT INTO item_comment(item_id, author_id, body, created_at)
                    VALUES (:item, :actor, :body, clock_timestamp())
                    RETURNING id, body, created_at
                )
                SELECT c.*, u.id AS user_id, u.nickname, u.avatar_media_id
                FROM inserted c JOIN app_user u ON u.id = :actor
                """).param("item", item).param("actor", actor).param("body", body)
                .query((rs, row) -> new Comment(rs.getObject("id", UUID.class), rs.getString("body"),
                        SocialRows.person(rs), rs.getObject("created_at", OffsetDateTime.class))).single();
    }

    Page<OwnComment> mine(UUID actor, String query, String cursor, int limit) {
        String keyword = query == null ? "" : query.strip();
        if (keyword.codePointCount(0, keyword.length()) > 100 || keyword.indexOf(0) >= 0) {
            throw ApiFailure.validation("搜索关键词最多 100 个字符");
        }
        String scope = SocialPaging.scope("own-comments:" + actor + ":" + keyword);
        Position position = SocialPaging.decode(cursor, scope);
        String pattern = "%" + keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var rows = jdbc.sql("""
                SELECT c.id, c.body, c.created_at, i.id AS item_id,
                       CASE WHEN i.removed_at IS NULL THEN i.name END AS item_name,
                       i.removed_at IS NOT NULL AS removed
                FROM item_comment c JOIN found_item i ON i.id = c.item_id
                WHERE c.author_id = :actor AND c.deleted_at IS NULL
                  AND (c.body ILIKE :pattern OR (i.removed_at IS NULL AND i.name ILIKE :pattern))
                  AND (CAST(:time AS timestamptz) IS NULL OR (c.created_at, c.id) < (:time, :position))
                ORDER BY c.created_at DESC, c.id DESC
                LIMIT :limit
                """).param("actor", actor).param("pattern", pattern)
                .param("time", position == null ? null : position.time())
                .param("position", position == null ? null : position.id())
                .param("limit", SocialPaging.fetchSize(limit))
                .query((rs, row) -> new OwnComment(rs.getObject("id", UUID.class), rs.getString("body"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        new CommentItem(rs.getObject("item_id", UUID.class), rs.getString("item_name"),
                                rs.getBoolean("removed")))).list();
        return SocialPaging.page(rows, limit, scope, comment -> new Position(comment.createdAt(), comment.id()));
    }

    @Transactional
    void delete(UUID actor, UUID id) {
        int updated = jdbc.sql("""
                UPDATE item_comment SET deleted_at = clock_timestamp()
                WHERE id = :id AND author_id = :actor AND deleted_at IS NULL
                """).param("id", id).param("actor", actor).update();
        if (updated == 0 && jdbc.sql("""
                SELECT id FROM item_comment WHERE id = :id AND author_id = :actor
                """).param("id", id).param("actor", actor).query(UUID.class).optional().isEmpty()) {
            throw new ApiFailure(404, "NOT_FOUND", "找不到这条评论");
        }
    }

    private void requireVisibleItem(UUID item, boolean lock) {
        String sql = "SELECT removed_at IS NOT NULL FROM found_item WHERE id = :item";
        boolean removed = jdbc.sql(lock ? sql + " FOR UPDATE" : sql).param("item", item)
                .query(Boolean.class).optional()
                .orElseThrow(() -> new ApiFailure(404, "NOT_FOUND", "找不到这条拾获物信息"));
        if (removed) {
            throw new ApiFailure(410, "ITEM_REMOVED", "这条拾获物信息已下架");
        }
    }
}
