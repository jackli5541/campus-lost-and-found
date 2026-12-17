package edu.campus.lostfound.social;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.social.SocialModels.Page;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

final class SocialPaging {
    record Position(OffsetDateTime time, UUID id) {}

    private SocialPaging() {}

    static int fetchSize(int limit) {
        if (limit < 1 || limit > 50) {
            throw ApiFailure.validation("分页大小须介于 1 和 50");
        }
        return limit + 1;
    }

    static <T> Page<T> page(List<T> rows, int limit, String scope, Function<T, Position> position) {
        if (rows.size() <= limit) {
            return new Page<>(rows, null);
        }
        List<T> items = rows.subList(0, limit);
        return new Page<>(items, encode(position.apply(items.getLast()), scope));
    }

    static String encode(Position position, String scope) {
        String raw = position.time() + "|" + position.id() + "|" + scope;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static Position decode(String cursor, String scope) {
        if (cursor == null) {
            return null;
        }
        if (cursor.length() <= 200) {
            try {
                String[] values = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
                        .split("\\|", -1);
                if (values.length == 3 && scope.equals(values[2])) {
                    return new Position(OffsetDateTime.parse(values[0]), UUID.fromString(values[1]));
                }
            } catch (IllegalArgumentException | DateTimeParseException exception) {
                throw invalidCursor();
            }
        }
        throw invalidCursor();
    }

    static String scope(String query) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(query.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static ApiFailure invalidCursor() {
        return new ApiFailure(400, "CURSOR_INVALID", "分页已失效，请刷新后重试");
    }
}
