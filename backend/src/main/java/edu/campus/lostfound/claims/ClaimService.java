package edu.campus.lostfound.claims;

import edu.campus.lostfound.claims.ClaimModels.Action;
import edu.campus.lostfound.claims.ClaimModels.ActionInput;
import edu.campus.lostfound.claims.ClaimModels.ApplyInput;
import edu.campus.lostfound.claims.ClaimModels.ClaimState;
import edu.campus.lostfound.claims.ClaimModels.ItemState;
import edu.campus.lostfound.claims.ClaimModels.Receipt;
import edu.campus.lostfound.claims.ClaimModels.ReportState;
import edu.campus.lostfound.claims.ClaimModels.Status;
import edu.campus.lostfound.claims.ClaimRepository.ClaimRow;
import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.common.PrivateProofCipher;
import edu.campus.lostfound.common.PublicText;
import edu.campus.lostfound.common.idempotency.IdempotencyGuard;
import edu.campus.lostfound.items.ItemLifecycle;
import edu.campus.lostfound.items.ItemLifecycle.Snapshot;
import edu.campus.lostfound.matching.ClaimReportLifecycle;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class ClaimService {
    private final ClaimRepository claims;
    private final ItemLifecycle items;
    private final ClaimReportLifecycle reports;
    private final PrivateProofCipher cipher;
    private final IdempotencyGuard idempotency;

    private record ApplyDigest(long version, String proofFingerprint, UUID candidateId) {}

    ClaimService(ClaimRepository claims, ItemLifecycle items, ClaimReportLifecycle reports,
                 PrivateProofCipher cipher, IdempotencyGuard idempotency) {
        this.claims = claims;
        this.items = items;
        this.reports = reports;
        this.cipher = cipher;
        this.idempotency = idempotency;
    }

    @Transactional
    public Receipt apply(UUID actor, UUID item, String key, ApplyInput input) {
        requireApplicant(actor, items.snapshot(item).orElseThrow(ClaimService::notFound));
        long expected = version(input.expectedItemVersion());
        String proof = PublicText.bounded(input.proof(), "核验特征", 10, 500);
        var digest = new ApplyDigest(expected, cipher.fingerprint(proof), input.candidateId());
        return idempotency.execute(actor, "CLAIM_APPLY:" + item, key, digest, Receipt.class, 201,
                receipt -> visibleItem(receipt.claim().id(), actor), () -> {
                    Snapshot current = items.lock(item).orElseThrow(ClaimService::notFound);
                    requireApplicant(actor, current);
                    verifyVersion(expected, current.version());
                    if (current.removed() || !"OPEN".equals(current.status())) {
                        throw stateConflict();
                    }
                    UUID report = eligibleReport(actor, item, input.candidateId());
                    UUID id = UUID.randomUUID();
                    var claim = claims.create(id, item, actor, report, input.candidateId(), cipher.encrypt(id, proof))
                            .orElseThrow(ClaimService::duplicate);
                    claims.event(item, id, report, actor, "APPLY", null, Status.PENDING.name(), null);
                    var updatedReport = changeReport(actor, item, report, "OPEN", "VERIFYING", "APPLY");
                    return new Receipt(claim, itemState(item, current.status(), current.version()), updatedReport);
                });
    }

    @Transactional
    public Receipt action(UUID actor, UUID id, String key, ActionInput raw) {
        UUID item = visibleItem(id, actor);
        Action action = parseAction(raw.type());
        authorizeAction(actor, items.snapshot(item).orElseThrow(ClaimService::notFound), action);
        long expected = version(raw.expectedVersion());
        long expectedItem = version(raw.expectedItemVersion());
        String reason = action == Action.REJECT ? PublicText.bounded(raw.reason(), "拒绝理由", 1, 200) : null;
        if (action != Action.REJECT && raw.reason() != null) {
            throw ApiFailure.validation("此操作无需填写理由");
        }
        var input = new ActionInput(action.name(), Long.toString(expected), Long.toString(expectedItem), reason);
        return idempotency.execute(actor, "CLAIM_ACTION:" + id, key, input, Receipt.class, 200,
                receipt -> visibleItem(id, actor),
                () -> perform(actor, id, item, action, expected, expectedItem, reason));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void closeApplications(UUID actor, UUID item, String reasonCode) {
        // ItemWriteService holds the item lock before calling this method.
        var active = claims.activeForItem(item);
        lockReports(active);
        closeOthers(actor, active, null, reasonCode);
    }

    private Receipt perform(UUID actor, UUID id, UUID item, Action action, long expected, long expectedItem,
                            String reason) {
        Snapshot current = items.lock(item).orElseThrow(ClaimService::notFound);
        authorizeAction(actor, current, action);
        verifyVersion(expectedItem, current.version());
        var active = claims.activeForItem(item);
        var affected = action == Action.COMPLETE ? active : active.stream().filter(row -> row.id().equals(id)).toList();
        lockReports(affected);
        ClaimRow claim = claims.lock(id).orElseThrow(ClaimService::notFound);
        verifyVersion(expected, claim.version());
        if (!allowedActions(claim.status(), current.status(), current.removed(), current.publisher().equals(actor))
                .contains(action)) {
            throw stateConflict();
        }

        return switch (action) {
            case SELECT -> finish(actor, claim, current, action, Status.HANDOVER, "HANDOVER", null, null, null);
            case REJECT -> finish(actor, claim, current, action, Status.REJECTED, null, "OPEN", reason, null);
            case WITHDRAW -> finish(actor, claim, current, action, Status.WITHDRAWN,
                    claim.status() == Status.HANDOVER ? "OPEN" : null, "OPEN", null, null);
            case CANCEL_HANDOVER -> finish(actor, claim, current, action, Status.CLOSED,
                    "OPEN", "OPEN", null, "HANDOVER_CANCELLED");
            case COMPLETE -> {
                var receipt = finish(actor, claim, current, action, Status.COMPLETED, "CLAIMED", "FOUND", null, null);
                closeOthers(actor, active, id, "OTHER_CLAIM_COMPLETED");
                yield receipt;
            }
        };
    }

    private Receipt finish(UUID actor, ClaimRow claim, Snapshot item, Action action, Status status,
                           String itemStatus, String reportStatus, String reason, String code) {
        ClaimState updated;
        try {
            updated = changeClaim(actor, claim, action.name(), status, reason, code);
        } catch (DuplicateKeyException exception) {
            // Re-throw immediately so the rejected database transaction rolls back.
            throw stateConflict();
        }
        UUID itemId = claim.itemId();
        var report = reportStatus == null ? null
                : changeReport(actor, itemId, claim.report(), "VERIFYING", reportStatus, action.name());
        ItemState currentItem = itemState(itemId, item.status(), item.version());
        if (itemStatus != null) {
            items.change(actor, itemId, item, itemStatus, action.name());
            currentItem = itemState(itemId, itemStatus, item.version() + 1);
        }
        return new Receipt(updated, currentItem, actor.equals(claim.applicant()) ? report : null);
    }

    private void closeOthers(UUID actor, List<ClaimRow> active, UUID excluded, String code) {
        for (ClaimRow claim : active) {
            if (!claim.id().equals(excluded)) {
                changeClaim(actor, claim, "CLOSE", Status.CLOSED, null, code);
                changeReport(actor, claim.itemId(), claim.report(), "VERIFYING", "OPEN", "CLOSE");
            }
        }
    }

    private ClaimState changeClaim(UUID actor, ClaimRow claim, String action, Status status, String reason, String code) {
        ClaimState result = claims.change(claim, status, reason);
        claims.event(claim.itemId(), claim.id(), claim.report(), actor, action, claim.status().name(), status.name(), code);
        return result;
    }

    private ReportState changeReport(UUID actor, UUID item, UUID report, String from, String to, String action) {
        if (report == null) {
            return null;
        }
        long version = reports.change(report, from, to);
        claims.event(item, null, report, actor, action, from, to, null);
        return new ReportState(report, to, Long.toString(version));
    }

    private UUID eligibleReport(UUID actor, UUID item, UUID candidate) {
        if (candidate == null) {
            return null;
        }
        UUID report = reports.ownedCandidate(actor, item, candidate);
        reports.lockReports(List.of(report));
        if (claims.hasActiveReport(report)) {
            throw duplicate();
        }
        if (!reports.eligible(item, report)) {
            throw new ApiFailure(409, "STATE_CONFLICT", "这条匹配线索当前不可申请，请刷新后重试");
        }
        return report;
    }

    private void lockReports(List<ClaimRow> affected) {
        reports.lockReports(affected.stream().map(ClaimRow::report).filter(Objects::nonNull).distinct().toList());
    }

    static List<Action> allowedActions(Status claim, String item, boolean removed, boolean publisher) {
        if (removed) {
            return List.of();
        }
        if (claim == Status.PENDING) {
            if (publisher) {
                return "OPEN".equals(item) ? List.of(Action.SELECT, Action.REJECT) : List.of(Action.REJECT);
            }
            return List.of(Action.WITHDRAW);
        }
        if (claim == Status.HANDOVER && "HANDOVER".equals(item)) {
            return publisher ? List.of(Action.COMPLETE, Action.CANCEL_HANDOVER) : List.of(Action.WITHDRAW);
        }
        return List.of();
    }

    private UUID visibleItem(UUID claim, UUID actor) {
        return claims.visibleItem(claim, actor).orElseThrow(ClaimService::notFound);
    }

    private static void authorizeAction(UUID actor, Snapshot item, Action action) {
        boolean publisher = item.publisher().equals(actor);
        boolean permitted = action == Action.WITHDRAW ? !publisher : publisher;
        if (!permitted) {
            throw notFound();
        }
    }

    private static void requireApplicant(UUID actor, Snapshot item) {
        if (item.publisher().equals(actor)) {
            throw new ApiFailure(403, "FORBIDDEN", "不能认领自己发布的拾获物");
        }
    }

    private static ItemState itemState(UUID id, String status, long version) {
        return new ItemState(id, status, Long.toString(version), "CLAIMED".equals(status));
    }

    private static Action parseAction(String action) {
        if (action != null) {
            try {
                return Action.valueOf(action);
            } catch (IllegalArgumentException ignored) {
                throw ApiFailure.validation("认领操作无效");
            }
        }
        throw ApiFailure.validation("请选择认领操作");
    }

    private static long version(String raw) {
        if (raw != null && raw.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException ignored) {
                // The version exceeds the range of the database column.
            }
        }
        throw ApiFailure.validation("版本无效，请刷新后重试");
    }

    private static void verifyVersion(long expected, long current) {
        if (current != expected) {
            throw new ApiFailure(409, "VERSION_CONFLICT", "信息已更新，请刷新后重试", null,
                    Map.of("currentVersion", Long.toString(current)));
        }
    }

    static ApiFailure notFound() {
        return new ApiFailure(404, "NOT_FOUND", "认领记录或拾获物不存在");
    }

    private static ApiFailure stateConflict() {
        return new ApiFailure(409, "STATE_CONFLICT", "当前状态无法执行此操作，请刷新后重试");
    }

    private static ApiFailure duplicate() {
        return new ApiFailure(409, "DUPLICATE_ACTIVE_CLAIM", "已有进行中的申请，请查看我的认领");
    }
}
