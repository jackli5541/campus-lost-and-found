package edu.campus.lostfound.matching;

import edu.campus.lostfound.matching.MatchModels.Evaluation;
import edu.campus.lostfound.matching.MatchModels.Reason;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class CandidatePolicy {
    record Found(UUID owner, long version, Integer category, Integer area, OffsetDateTime foundEnd,
                 List<String> tags, String status, boolean removed, boolean activeCategory) {}
    record Lost(UUID owner, long version, int category, int area, OffsetDateTime lostStart,
                List<String> tags, String status) {}

    private CandidatePolicy() {}

    static Evaluation evaluate(Found item, Lost report) {
        boolean unknownTime = item.foundEnd() == null;
        if (item.removed()) {
            return invalid("ITEM_REMOVED", unknownTime);
        }
        if (item.status().equals("CLAIMED") || report.status().equals("FOUND") || report.status().equals("CLOSED")) {
            return invalid("NO_LONGER_OPEN", unknownTime);
        }
        if (item.owner().equals(report.owner()) || !item.activeCategory() || !Objects.equals(item.category(), report.category())) {
            return invalid("CRITERIA_CHANGED", unknownTime);
        }
        if (!unknownTime && report.lostStart() != null && item.foundEnd().isBefore(report.lostStart())) {
            return invalid("FOUND_TOO_EARLY", false);
        }
        boolean areaMatched = Objects.equals(item.area(), report.area());
        var matchedTags = report.tags().stream().filter(item.tags()::contains).distinct().sorted().toList();
        int score = matchedTags.size() + (areaMatched ? 1 : 0);
        if (score == 0) {
            return invalid("CRITERIA_CHANGED", unknownTime);
        }
        var reason = new Reason(1, true, areaMatched, matchedTags, unknownTime);
        if (item.status().equals("HANDOVER") || report.status().equals("VERIFYING")) {
            return new Evaluation("PAUSED", reason, score, "IN_VERIFICATION");
        }
        return new Evaluation("ACTIVE", reason, score, null);
    }

    private static Evaluation invalid(String code, boolean unknownTime) {
        return new Evaluation("INVALID", new Reason(1, false, false, List.of(), unknownTime), 0, code);
    }
}
