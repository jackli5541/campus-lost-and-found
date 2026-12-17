package edu.campus.lostfound.matching;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class MatchModels {
    private MatchModels() {}

    record Page<T>(List<T> items, String nextCursor) {}
    record Label(int id, String label) {}
    record ReportInput(Integer categoryId, Integer areaId, String lostStartAt, String lostEndAt,
                       List<String> publicTags, String privateProof, UUID photoMediaId, Double latitude, Double longitude) {}
    record ReportFields(int categoryId, int areaId, OffsetDateTime lostStartAt, OffsetDateTime lostEndAt,
                        List<String> publicTags, String privateProof, Double latitude, Double longitude) {}
    record Report(UUID id, String version, String status, Label category, Label area,
                  OffsetDateTime lostStartAt, OffsetDateTime lostEndAt, List<String> publicTags,
                  OffsetDateTime updatedAt, Double latitude, Double longitude) {}
    record Detail(Report report, String privateProof, String photoUrl) {}
    record Receipt(UUID id, String version, String status) {}
    record CloseInput(String expectedVersion) {}

    record Reason(int ruleVersion, boolean categoryMatched, boolean areaMatched,
                  List<String> matchedTags, boolean foundTimeUnknown) {}
    record Evaluation(String status, Reason reason, int score, String invalidCode) {}
    record PublicItem(UUID id, String name, String description, String coverUrl, String status,
                      String areaLabel, OffsetDateTime publishedAt) {}
    record LostSummary(String areaLabel, LocalDate lostFromDate, LocalDate lostToDate, List<String> matchedTags) {}
    record Candidate(UUID id, String status, boolean canApply, int score, Reason reason, String unavailableReason,
                     OffsetDateTime readAt, OffsetDateTime ignoredAt, PublicItem item, LostSummary loss) {}
    record FeedbackInput(String action) {}
    record Feedback(OffsetDateTime readAt, OffsetDateTime ignoredAt) {}
}
