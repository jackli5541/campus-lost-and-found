package edu.campus.lostfound.matching;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.matching.MatchModels.Page;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

final class MatchCursor {
    record Position(int score, OffsetDateTime at, UUID id, UUID tie) {}

    private MatchCursor() {}

    static int fetchSize(int limit) {
        if (limit < 1 || limit > 50) {
            throw ApiFailure.validation("分页大小须介于 1 和 50");
        }
        return limit + 1;
    }

    static <S, T> Page<T> page(List<S> rows, int limit, String scope,
                               Function<S, Position> position, Function<S, T> view) {
        var items = rows.stream().limit(limit).map(view).toList();
        String next = rows.size() > limit ? encode(position.apply(rows.get(limit - 1)), scope) : null;
        return new Page<>(items, next);
    }

    private static String encode(Position position, String scope) {
        String raw = String.join("|", scope, Integer.toString(position.score()), position.at().toString(),
                position.id().toString(), position.tie().toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static Position decode(String cursor, String scope) {
        if (cursor == null) {
            return null;
        }
        if (cursor.length() <= 420) {
            try {
                var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
                if (parts.length == 5 && scope.equals(parts[0])) {
                    return new Position(Integer.parseInt(parts[1]), OffsetDateTime.parse(parts[2]),
                            UUID.fromString(parts[3]), UUID.fromString(parts[4]));
                }
            } catch (IllegalArgumentException | DateTimeParseException exception) {
                throw invalid();
            }
        }
        throw invalid();
    }

    private static ApiFailure invalid() {
        return new ApiFailure(400, "CURSOR_INVALID", "分页已失效，请刷新后重试");
    }
}
