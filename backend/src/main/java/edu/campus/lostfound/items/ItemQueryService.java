package edu.campus.lostfound.items;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.media.MediaService;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static edu.campus.lostfound.items.ItemModels.*;

@Service
class ItemQueryService {
    private final ItemRepository items;

    ItemQueryService(ItemRepository items) {
        this.items = items;
    }

    Page<Card> feed(String q, Integer area, String cursor, int limit) {
        return page(null, q, area, cursor, limit, ItemQueryService::card);
    }

    Page<ManagedCard> mine(UUID owner, String q, Integer area, String cursor, int limit) {
        return page(owner, q, area, cursor, limit,
                row -> new ManagedCard(card(row), Long.toString(row.version()), actions(row.status())));
    }

    Detail publicDetail(UUID id) {
        var row = items.find(id).orElseThrow(ItemQueryService::notFound);
        if (row.removed()) throw removed();
        return detail(row);
    }

    Editor editor(UUID actor, UUID id) {
        var row = items.find(id).filter(item -> item.publisher().id().equals(actor))
                .orElseThrow(ItemQueryService::notFound);
        if (row.removed()) throw removed();
        return editor(row);
    }

    List<Category> categories() {
        return items.categories();
    }

    List<Area> areas() {
        return items.areas();
    }

    static Editor editor(ItemRow row) {
        return new Editor(detail(row), row.fields().coverMediaId(), actions(row.status()));
    }

    private <T> Page<T> page(UUID owner, String rawQuery, Integer area, String cursor, int limit, Function<ItemRow, T> view) {
        var q = rawQuery == null ? "" : rawQuery.strip();
        if (q.codePointCount(0, q.length()) > 100 || q.indexOf(0) >= 0) {
            throw ApiFailure.validation("搜索关键词最多 100 个字符");
        }
        if (limit < 1 || limit > 50 || area != null && (area < 1 || area > Short.MAX_VALUE)) {
            throw ApiFailure.validation("分页大小或校园区域无效");
        }
        String fingerprint = fingerprint(owner, q, area);
        Position position = cursor == null ? null : decode(cursor, fingerprint);
        String pattern = q.isEmpty() ? null : "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var found = items.list(owner, pattern, area, position, limit + 1);
        String next = found.size() > limit ? encode(found.get(limit - 1), fingerprint) : null;
        return new Page<>(found.stream().limit(limit).map(view).toList(), next);
    }

    private static Card card(ItemRow row) {
        var fields = row.fields();
        String summary = fields.description() + "\n领取地点：" + fields.pickupPlace()
                + "\n站内联系人：" + row.publisher().nickname() + "（" + fields.contactLabel() + "）";
        return new Card(row.id(), fields.name(), fields.description(), summary,
                MediaService.contentUrl(fields.coverMediaId()), row.publishedAt(), row.publisher(), row.status(),
                "CLAIMED".equals(row.status()), row.area(), fields.latitude(), fields.longitude(), fields.categoryId());
    }

    private static Detail detail(ItemRow row) {
        var fields = row.fields();
        return new Detail(card(row), Long.toString(row.version()), fields.pickupPlace(), fields.contactLabel(),
                row.category(), fields.publicTags(), fields.foundStartAt(), fields.foundEndAt());
    }

    private static List<String> actions(String status) {
        return switch (status) {
            case "OPEN" -> List.of("EDIT", "MARK_CLAIMED", "REMOVE");
            case "CLAIMED" -> List.of("EDIT", "REOPEN", "REMOVE");
            default -> List.of("EDIT", "REMOVE");
        };
    }

    private static String encode(ItemRow item, String fingerprint) {
        String raw = String.join("|", item.publishedAt().toString(), item.id().toString(), fingerprint);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static Position decode(String cursor, String fingerprint) {
        if (cursor.length() > 200) throw invalidCursor();
        try {
            String[] values = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
            if (values.length != 3 || !fingerprint.equals(values[2])) throw invalidCursor();
            return new Position(Instant.parse(values[0]), UUID.fromString(values[1]));
        } catch (IllegalArgumentException | DateTimeParseException exception) {
            throw invalidCursor();
        }
    }

    private static String fingerprint(UUID owner, String q, Integer area) {
        try {
            String filters = owner + "|" + area + "|" + q;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(filters.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static ApiFailure removed() {
        return new ApiFailure(410, "ITEM_REMOVED", "这条拾获物信息已下架");
    }

    static ApiFailure notFound() {
        return new ApiFailure(404, "NOT_FOUND", "找不到这条拾获物信息");
    }

    private static ApiFailure invalidCursor() {
        return new ApiFailure(400, "CURSOR_INVALID", "列表分页已失效，请重新搜索");
    }
}
