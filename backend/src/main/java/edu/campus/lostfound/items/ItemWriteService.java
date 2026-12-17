package edu.campus.lostfound.items;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campus.lostfound.claims.ClaimService;
import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.common.PublicText;
import edu.campus.lostfound.common.idempotency.IdempotencyGuard;
import edu.campus.lostfound.matching.MatchJobPublisher;
import edu.campus.lostfound.media.MediaService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static edu.campus.lostfound.items.ItemModels.*;

@Service
class ItemWriteService {
    private final ItemRepository items;
    private final ItemLifecycle lifecycle;
    private final ClaimService claims;
    private final MatchJobPublisher jobs;
    private final IdempotencyGuard idempotency;
    private final MediaService media;
    private final ObjectMapper json;

    ItemWriteService(ItemRepository items, ItemLifecycle lifecycle, ClaimService claims, IdempotencyGuard idempotency,
                     MediaService media, ObjectMapper json, MatchJobPublisher jobs) {
        this.items = items;
        this.lifecycle = lifecycle;
        this.claims = claims;
        this.jobs = jobs;
        this.idempotency = idempotency;
        this.media = media;
        this.json = json;
    }

    @Transactional
    public Receipt publish(UUID actor, String key, ItemInput raw) {
        ItemInput input = validate(raw);
        edu.campus.lostfound.common.MapCoordinates.require(input.latitude(), input.longitude());
        return idempotency.execute(actor, "ITEM_PUBLISH", key, input, Receipt.class, 201,
                receipt -> owned(actor, receipt.id(), false, false), () -> {
                    validateCatalog(input, null);
                    media.bindItemCover(actor, input.coverMediaId());
                    UUID id = items.create(actor, input);
                    jobs.itemChanged(id, 1);
                    return receipt(id, 1, "OPEN");
                });
    }

    @Transactional
    public Editor edit(UUID actor, UUID id, ObjectNode patch) {
        long expected = version(patch.path("expectedVersion").isTextual() ? patch.path("expectedVersion").asText() : null);
        var lock = owned(actor, id, true, false);
        verifyVersion(expected, lock);
        var old = items.find(id).orElseThrow(ItemQueryService::notFound);
        if (patch.size() < 2) throw ApiFailure.validation("请选择要修改的内容");
        var result = (ObjectNode) json.valueToTree(old.fields());
        patch.properties().forEach(entry -> {
            if (!"expectedVersion".equals(entry.getKey())) result.set(entry.getKey(), entry.getValue());
        });
        ItemInput input;
        try {
            input = validate(json.treeToValue(result, ItemInput.class));
        } catch (JsonProcessingException exception) {
            throw ApiFailure.validation("修改字段或字段类型无效");
        }
        validateCatalog(input, old.fields());
        if (!input.coverMediaId().equals(old.fields().coverMediaId())) {
            media.bindItemCover(actor, input.coverMediaId());
        }
        items.update(id, input);
        jobs.itemChanged(id, lock.version() + 1);
        return ItemQueryService.editor(items.find(id).orElseThrow(ItemQueryService::notFound));
    }

    @Transactional
    public Receipt changeState(UUID actor, UUID id, String key, Action action) {
        owned(actor, id, false, false);
        String type = action.type();
        if (!"MARK_CLAIMED".equals(type) && !"REOPEN".equals(type)) {
            throw ApiFailure.validation("物品操作无效");
        }
        long expected = version(action.expectedVersion());
        String reason = action.reason() == null ? null : action.reason().strip();
        if ("REOPEN".equals(type) || reason != null) {
            reason = PublicText.bounded(reason, "操作理由", 1, 200);
        }
        var input = new Action(type, Long.toString(expected), reason);
        return idempotency.execute(actor, "ITEM_ACTION:" + id, key, input, Receipt.class, 200,
                receipt -> owned(actor, id, false, false), () -> {
                    var lock = owned(actor, id, true, false);
                    verifyVersion(expected, lock);
                    String status;
                    String reasonCode;
                    if ("MARK_CLAIMED".equals(type) && "OPEN".equals(lock.status())) {
                        status = "CLAIMED";
                        reasonCode = "CLAIMED_OFFLINE";
                        claims.closeApplications(actor, id, reasonCode);
                    } else if ("REOPEN".equals(type) && "CLAIMED".equals(lock.status())) {
                        status = "OPEN";
                        reasonCode = "OWNER_REOPENED";
                    } else {
                        throw new ApiFailure(409, "STATE_CONFLICT", "当前状态无法执行此操作");
                    }
                    items.updateState(id, status, false);
                    lifecycle.event(actor, id, type, lock.status(), status, reasonCode, input.reason());
                    jobs.itemChanged(id, lock.version() + 1);
                    return receipt(id, lock.version() + 1, status);
                });
    }

    @Transactional
    public void remove(UUID actor, UUID id, String key, String ifMatch) {
        owned(actor, id, false, true);
        if (ifMatch == null || !ifMatch.matches("\"[1-9][0-9]{0,18}\"")) {
            throw new ApiFailure(400, "VERSION_REQUIRED", "下架前须提供当前物品版本");
        }
        long expected = version(ifMatch.substring(1, ifMatch.length() - 1));
        idempotency.execute(actor, "ITEM_REMOVE:" + id, key, expected, Receipt.class, 204,
                receipt -> owned(actor, id, false, true), () -> {
                    var lock = owned(actor, id, true, false);
                    verifyVersion(expected, lock);
                    claims.closeApplications(actor, id, "ITEM_REMOVED");
                    String status = "HANDOVER".equals(lock.status()) ? "OPEN" : lock.status();
                    items.updateState(id, status, true);
                    lifecycle.event(actor, id, "REMOVE", lock.status(), "REMOVED", "ITEM_REMOVED", null);
                    jobs.itemChanged(id, lock.version() + 1);
                    return receipt(id, lock.version() + 1, status);
                });
    }

    private ItemLock owned(UUID actor, UUID id, boolean lock, boolean allowRemoved) {
        var state = items.ownerState(id, lock).filter(row -> row.publisher().equals(actor))
                .orElseThrow(ItemQueryService::notFound);
        if (!allowRemoved && state.removed()) throw ItemQueryService.removed();
        return state;
    }

    private static void verifyVersion(long expected, ItemLock current) {
        if (current.version() != expected) {
            throw new ApiFailure(409, "VERSION_CONFLICT", "信息已更新，请刷新后重试", null,
                    Map.of("currentVersion", Long.toString(current.version())));
        }
    }

    private static Receipt receipt(UUID id, long version, String status) {
        return new Receipt(id, Long.toString(version), status, "/items/" + id);
    }

    private void validateCatalog(ItemInput input, ItemInput old) {
        if (input.categoryId() != null && (old == null || !Objects.equals(input.categoryId(), old.categoryId()))
                && !items.activeCategory(input.categoryId())) {
            throw ApiFailure.validation("所选类别不可用，请重新选择");
        }
        if (input.areaId() != null && (old == null || !Objects.equals(input.areaId(), old.areaId()))
                && !items.activeArea(input.areaId())) {
            throw ApiFailure.validation("所选校园区域不可用，请重新选择");
        }
    }

    private static ItemInput validate(ItemInput input) {
        if (input.coverMediaId() == null) throw ApiFailure.validation("请选择主图");
        String name = PublicText.validate(input.name(), "名称", 2, 40);
        String description = PublicText.validate(input.description(), "描述", 5, 500);
        String place = PublicText.validate(input.pickupPlace(), "领取地点", 1, 100);
        String contact = PublicText.validate(input.contactLabel(), "联系说明", 1, 40);
        if (!validId(input.categoryId()) || !validId(input.areaId())) throw ApiFailure.validation("类别或校园区域无效");
        if ((input.foundStartAt() == null) != (input.foundEndAt() == null) ||
                input.foundEndAt() != null && (input.foundStartAt().isAfter(input.foundEndAt())
                        || input.foundEndAt().isAfter(Instant.now()))) {
            throw ApiFailure.validation("请填写成对的拾获时间，且结束时间不能晚于现在");
        }
        edu.campus.lostfound.common.MapCoordinates.validate(input.latitude(), input.longitude());
        return new ItemInput(name, description, place, contact, input.coverMediaId(), input.categoryId(),
                input.areaId(), PublicText.tags(input.publicTags()), input.foundStartAt(), input.foundEndAt(), input.latitude(), input.longitude());
    }

    private static boolean validId(Integer id) {
        return id == null || id > 0 && id <= Short.MAX_VALUE;
    }

    private static long version(String number) {
        if (number != null && number.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(number);
            } catch (NumberFormatException ignored) {
                // It exceeds the range of the database version column.
            }
        }
        throw ApiFailure.validation("物品版本无效，请刷新后重试");
    }
}
