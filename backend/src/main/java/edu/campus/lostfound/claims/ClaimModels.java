package edu.campus.lostfound.claims;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class ClaimModels {
    private ClaimModels() {}

    enum Status {
        PENDING, HANDOVER, COMPLETED, REJECTED, WITHDRAWN, CLOSED
    }

    enum Action {
        SELECT, REJECT, WITHDRAW, CANCEL_HANDOVER, COMPLETE
    }

    record ApplyInput(String expectedItemVersion, String proof, UUID candidateId) {}

    record ActionInput(String type, String expectedVersion, String expectedItemVersion, String reason) {}

    record ClaimState(UUID id, Status status, String version) {}

    record ItemState(UUID id, String status, String version, boolean isClaimed) {}

    record ReportState(UUID id, String status, String version) {}

    record Receipt(ClaimState claim, ItemState item, ReportState report) {}

    record Summary(ClaimState claim, ItemState item, String itemName, boolean itemRemoved,
                   OffsetDateTime updatedAt, List<Action> allowedActions) {}

    record Event(String action, String fromStatus, String toStatus, String reasonCode, OffsetDateTime createdAt) {}

    record Detail(Summary summary, String proof, String rejectionReason, UUID reportId,
                  UUID contactUserId, boolean publisher, List<Event> timeline) {}

    record Page(List<Summary> items, String nextCursor) {}
}
