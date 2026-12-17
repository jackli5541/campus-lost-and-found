package edu.campus.lostfound.matching;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.common.PrivateProofCipher;
import edu.campus.lostfound.common.PublicText;
import edu.campus.lostfound.common.idempotency.IdempotencyGuard;
import edu.campus.lostfound.matching.MatchCursor.Position;
import edu.campus.lostfound.matching.MatchModels.Detail;
import edu.campus.lostfound.matching.MatchModels.Page;
import edu.campus.lostfound.matching.MatchModels.Receipt;
import edu.campus.lostfound.matching.MatchModels.Report;
import edu.campus.lostfound.matching.MatchModels.ReportFields;
import edu.campus.lostfound.matching.MatchModels.ReportInput;
import edu.campus.lostfound.media.MediaService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

@Service
class LostReportService {
    private static final Set<String> EDITABLE_FIELDS = Set.of(
            "categoryId", "areaId", "lostStartAt", "lostEndAt", "publicTags", "privateProof", "photoMediaId", "latitude", "longitude"
    );

    private final LostReportRepository reports;
    private final MatchJobPublisher jobs;
    private final IdempotencyGuard idempotency;
    private final PrivateProofCipher proofCipher;
    private final ObjectMapper json;
    private final MediaService media;

    private record CreateWithPhoto(ReportFields fields, UUID photoMediaId) {}

    LostReportService(LostReportRepository reports, MatchJobPublisher jobs, IdempotencyGuard idempotency,
                      PrivateProofCipher proofCipher, ObjectMapper json, MediaService media) {
        this.reports = reports;
        this.jobs = jobs;
        this.idempotency = idempotency;
        this.proofCipher = proofCipher;
        this.json = json;
        this.media = media;
    }

    Page<Report> list(UUID actor, String cursor, int limit) {
        String scope = "reports:" + actor;
        Position position = MatchCursor.decode(cursor, scope);
        var rows = reports.list(actor, position, MatchCursor.fetchSize(limit));
        return MatchCursor.page(rows, limit, scope,
                report -> new Position(0, report.updatedAt(), report.id(), report.id()), Function.identity());
    }

    Detail detail(UUID actor, UUID id) {
        var row = reports.owned(actor, id, false);
        return new Detail(row.report(), proofCipher.decrypt(id, row.proof()),
                row.photoId() == null ? null : MediaService.contentUrl(row.photoId()));
    }

    @Transactional
    Receipt create(UUID actor, String key, ReportInput raw) {
        ReportFields input = validate(raw);
        edu.campus.lostfound.common.MapCoordinates.require(input.latitude(), input.longitude());
        var digestInput = new ReportFields(input.categoryId(), input.areaId(), input.lostStartAt(), input.lostEndAt(),
                input.publicTags(), proofCipher.fingerprint(input.privateProof()), input.latitude(), input.longitude());
        UUID photoId = raw.photoMediaId();
        Object digest = photoId == null ? digestInput : new CreateWithPhoto(digestInput, photoId);
        return idempotency.execute(actor, "REPORT_CREATE", key, digest, Receipt.class, 201,
                receipt -> reports.requireOwner(actor, receipt.id()), () -> {
                    reports.requireSelectable(input.categoryId(), input.areaId(), null);
                    UUID id = UUID.randomUUID();
                    if (photoId != null) media.bindLostReportPhoto(actor, photoId);
                    var saved = reports.insert(id, actor, input, proofCipher.encrypt(id, input.privateProof()), photoId);
                    jobs.reportChanged(id, Long.parseLong(saved.version()));
                    return saved;
                });
    }

    @Transactional
    Receipt edit(UUID actor, UUID id, ObjectNode patch) {
        var row = reports.owned(actor, id, true);
        var report = row.report();
        requireOpen(report, version(patch.path("expectedVersion").textValue()));
        boolean changesProof = patch.has("privateProof");
        var original = new ReportInput(report.category().id(), report.area().id(),
                Objects.toString(report.lostStartAt(), null), Objects.toString(report.lostEndAt(), null),
                report.publicTags(), null, row.photoId(), report.latitude(), report.longitude());
        ObjectNode merged = json.valueToTree(original);
        patch.properties().forEach(entry -> {
            String field = entry.getKey();
            if (EDITABLE_FIELDS.contains(field)) {
                merged.set(field, entry.getValue());
            } else if (!field.equals("expectedVersion")) {
                throw ApiFailure.validation("寻物登记含有无法修改的字段");
            }
        });
        ReportInput edited;
        try {
            edited = json.treeToValue(merged, ReportInput.class);
        } catch (JsonProcessingException exception) {
            throw ApiFailure.validation("寻物登记字段格式有误");
        }
        ReportFields input = validate(edited);
        UUID photoId = edited.photoMediaId();
        boolean photoChanged = !Objects.equals(photoId, row.photoId());
        reports.requireSelectable(input.categoryId(), input.areaId(), report);
        if (photoChanged && photoId != null) media.bindLostReportPhoto(actor, photoId);
        byte[] proof = changesProof ? proofCipher.encrypt(id, input.privateProof()) : row.proof();
        var saved = reports.update(id, input, proof, photoId);
        if (photoChanged && row.photoId() != null) media.expireLostReportPhoto(actor, row.photoId());
        jobs.reportChanged(id, Long.parseLong(saved.version()));
        return saved;
    }

    @Transactional
    Receipt close(UUID actor, UUID id, String key, String expectedVersion) {
        reports.requireOwner(actor, id);
        String expected = version(expectedVersion);
        return idempotency.execute(actor, "REPORT_CLOSE:" + id, key, expected, Receipt.class, 200,
                receipt -> reports.requireOwner(actor, receipt.id()), () -> {
                    var report = reports.owned(actor, id, true).report();
                    requireOpen(report, expected);
                    if (reports.hasActiveClaim(id)) {
                        throw new ApiFailure(409, "STATE_CONFLICT", "请先处理此登记关联的认领申请");
                    }
                    var saved = reports.close(id);
                    jobs.reportChanged(id, Long.parseLong(saved.version()));
                    return saved;
                });
    }

    private static ReportFields validate(ReportInput input) {
        if (!catalogId(input.categoryId()) || !catalogId(input.areaId())) {
            throw ApiFailure.validation("请选择类别和校园区域");
        }
        OffsetDateTime start = date(input.lostStartAt());
        OffsetDateTime end = date(input.lostEndAt());
        Instant now = Instant.now();
        if ((start != null && start.toInstant().isAfter(now)) || (end != null && end.toInstant().isAfter(now))
                || (start != null && end != null && start.isAfter(end))) {
            throw ApiFailure.validation("遗失时间不得晚于现在，开始时间不得晚于结束时间");
        }
        var tags = PublicText.tags(input.publicTags());
        if (tags.isEmpty()) {
            throw ApiFailure.validation("请填写至少一个公开特征");
        }
        String proof = input.privateProof() == null || input.privateProof().isBlank() ? null : input.privateProof().strip();
        edu.campus.lostfound.common.MapCoordinates.validate(input.latitude(), input.longitude());
        return new ReportFields(input.categoryId(), input.areaId(), start, end, tags, proof, input.latitude(), input.longitude());
    }

    private static OffsetDateTime date(String value) {
        if (value == null) return null;
        try {
            var parsed = OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC);
            if (parsed.getYear() > 0 && parsed.getYear() <= 9999) {
                return parsed.truncatedTo(ChronoUnit.MICROS);
            }
        } catch (DateTimeParseException exception) {
            throw invalidTime();
        }
        throw invalidTime();
    }

    private static ApiFailure invalidTime() {
        return ApiFailure.validation("请填写带时区的有效遗失时间");
    }

    private static boolean catalogId(Integer id) {
        return id != null && id > 0 && id <= Short.MAX_VALUE;
    }

    private static String version(String expected) {
        if (expected == null || !expected.matches("[1-9][0-9]{0,18}")) {
            throw ApiFailure.validation("登记版本无效，请刷新后重试");
        }
        return expected;
    }

    private static void requireOpen(Report report, String version) {
        if (!report.version().equals(version)) {
            throw new ApiFailure(409, "VERSION_CONFLICT", "登记已更新，请刷新后重试", null,
                    Map.of("currentVersion", report.version()));
        }
        if (!report.status().equals("OPEN")) {
            throw new ApiFailure(409, "STATE_CONFLICT", "当前登记状态无法修改或关闭");
        }
    }
}
