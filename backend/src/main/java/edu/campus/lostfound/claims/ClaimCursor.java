package edu.campus.lostfound.claims;

import edu.campus.lostfound.common.ApiFailure;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

record ClaimCursor(OffsetDateTime at, UUID id) {
    static int fetchSize(int limit) {
        if (limit < 1 || limit > 50) {
            throw ApiFailure.validation("分页大小须介于 1 和 50");
        }
        return limit + 1;
    }

    String encode(String scope) {
        String raw = String.join("|", scope, at.toString(), id.toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static ClaimCursor decode(String cursor, String scope) {
        if (cursor == null) {
            return null;
        }
        if (cursor.length() <= 220) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
                        .split("\\|", -1);
                if (parts.length == 3 && scope.equals(parts[0])) {
                    return new ClaimCursor(OffsetDateTime.parse(parts[1]), UUID.fromString(parts[2]));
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
