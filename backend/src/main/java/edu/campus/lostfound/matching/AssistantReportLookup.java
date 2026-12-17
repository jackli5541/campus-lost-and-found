package edu.campus.lostfound.matching;

import java.util.UUID;
import org.springframework.stereotype.Service;

/** Owner-scoped reads, without private verification material. */
@Service
public class AssistantReportLookup {
    private final LostReportService reports;
    private final CandidateProjectionService candidates;
    private final LostNoticeService notices;

    AssistantReportLookup(LostReportService reports, CandidateProjectionService candidates, LostNoticeService notices) {
        this.reports = reports;
        this.candidates = candidates;
        this.notices = notices;
    }

    public Object reports(UUID actor) {
        return reports.list(actor, null, 12);
    }

    public Object candidates(UUID actor, UUID report) {
        return candidates.forReport(actor, report, "NEW", null, 12);
    }

    public Object searchNotices(String q, Integer category, Integer area) {
        return notices.list(q, category, area, null, 12);
    }

    public void requireReportOwner(UUID actor, UUID report) {
        notices.manage(actor, report);
    }
}
