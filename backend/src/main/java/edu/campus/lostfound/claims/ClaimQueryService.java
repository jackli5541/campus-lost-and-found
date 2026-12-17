package edu.campus.lostfound.claims;

import edu.campus.lostfound.claims.ClaimModels.Detail;
import edu.campus.lostfound.claims.ClaimModels.Page;
import edu.campus.lostfound.claims.ClaimModels.Status;
import edu.campus.lostfound.claims.ClaimModels.Summary;
import edu.campus.lostfound.claims.ClaimRepository.View;
import edu.campus.lostfound.common.PrivateProofCipher;
import edu.campus.lostfound.items.ItemLifecycle;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
class ClaimQueryService {
    private final ClaimRepository claims;
    private final ItemLifecycle items;
    private final PrivateProofCipher cipher;

    ClaimQueryService(ClaimRepository claims, ItemLifecycle items, PrivateProofCipher cipher) {
        this.claims = claims;
        this.items = items;
        this.cipher = cipher;
    }

    public Page list(UUID actor, UUID item, String cursor, int limit) {
        if (item != null) {
            items.snapshot(item).filter(row -> row.publisher().equals(actor)).orElseThrow(ClaimService::notFound);
        }
        String scope = actor + "/" + (item == null ? "applicant" : item);
        var rows = claims.page(actor, item, ClaimCursor.decode(cursor, scope), ClaimCursor.fetchSize(limit));
        String next = null;
        if (rows.size() > limit) {
            var last = rows.get(limit - 1);
            var at = item == null ? last.updatedAt() : last.createdAt();
            next = new ClaimCursor(at, last.claim().id()).encode(scope);
        }
        return new Page(rows.stream().limit(limit).map(row -> summary(actor, row)).toList(), next);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID actor, UUID id) {
        var protectedView = claims.detail(id, actor).orElseThrow(ClaimService::notFound);
        var row = protectedView.view();
        var claim = row.claim();
        boolean applicant = actor.equals(claim.applicant());
        boolean active = claim.status() == Status.PENDING || claim.status() == Status.HANDOVER;
        UUID contact = active && !row.removed() ? (applicant ? row.publisher() : claim.applicant()) : null;
        String rejectionReason = claim.status() == Status.REJECTED ? protectedView.reason() : null;
        return new Detail(summary(actor, row), cipher.decrypt(id, protectedView.proof()), rejectionReason,
                applicant ? claim.report() : null, contact, !applicant, claims.timeline(id));
    }

    private static Summary summary(UUID actor, View row) {
        var actions = ClaimService.allowedActions(row.claim().status(), row.item().status(), row.removed(),
                actor.equals(row.publisher()));
        return new Summary(row.claim().state(), row.item(), row.itemName(), row.removed(), row.updatedAt(), actions);
    }
}
